package com.bb_docs.hermitix.load.script;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Script;
import com.bb_docs.hermitix.load.scriptrun.ScriptFuncs;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * jar 包形态脚本的加载器。
 *
 * <b>为什么用命名 URLClassLoader 而不是系统类加载器</b>：脚本的依赖
 * （httpclient、json 之类）可能与引擎的同名不同版。用系统加载器时
 * 两者会互相覆盖，症状是"脚本在自己机器上跑得好，压测机上行为不同"——
 * 那类问题几乎无法定位。命名加载器先查自己的 URL 再委托父加载器，
 * 至少给了"脚本优先"这条可控路径。
 *
 * <b>每个虚拟用户一个实例</b>：加载器只负责"找类、造实例"，
 * 生命周期由调用方管理（见 {@link ScriptFuncs} 的用法）。
 */
public final class JarLoader {

    private final Path jarPath;

    public JarLoader(Path jarPath) {
        this.jarPath = jarPath;
    }

    /**
     * 从 jar 里加载脚本实例。
     *
     * @param entryClass 入口类全名；传 null 则按 manifest 约定自动发现
     *                   （docs/21 §3.2：Main-Class，其次
     *                   hermitix.script，最后"唯一实现类"）
     */
    public Script load(String entryClass) throws IOException, ReflectiveOperationException {
        if (entryClass == null || entryClass.isBlank()) {
            entryClass = discoverEntryClass();
        }

        URL[] urls = {jarPath.toUri().toURL()};
        // 命名加载器 + try-with-resources：脚本类加载完就关，
        // 否则长跑的 Controller 会累积一堆打开的 jar。
        try (var cl = new ScriptClassLoader(urls, JarLoader.class.getClassLoader())) {
            Class<?> c = cl.loadClass(entryClass);
            if (!Script.class.isAssignableFrom(c)) {
                throw new IllegalStateException(String.format(
                    "入口类 %s 未实现 %s", entryClass, Script.class.getName()));
            }
            return (Script) c.getDeclaredConstructor().newInstance();
        }
    }

    /**
     * 脚本类加载器：<b>先查 jar 自己的类，再委托父加载器</b>。
     *
     * <p><b>为什么必须自己重写</b>：JDK 的 {@code URLClassLoader} 是
     * <b>父优先</b>的（Java 9+ 起明确如此）。原先这里直接用
     * URLClassLoader 并在注释里写"先查自己的 URL 再委托父加载器"——
     * 那句话是错的，隔离从未生效。实测症状：脚本 jar 里有个
     * {@code com.bb_docs.hermitix.load.example.DemoScript}，而引擎 classpath 上恰好也有
     * 一份同名类（构建脚本把它编进了 build 目录），于是加载到的是
     * 引擎 classpath 的那份，脚本自己的实现根本没跑——而现象只是
     * "脚本行为不对"，完全指不到类加载器。
     *
     * <p><b>哪些必须走父加载器</b>：契约类（{@code com.bb_docs.hermitix.load.api.*}）。
     * 如果 {@code com.bb_docs.hermitix.load.api.Script} 也由子加载器各加载一份，
     * 两边就是不同的 Class，{@code isAssignableFrom} 直接不成立——
     * 这是插件类加载器的头号陷阱。JDK 自身包同理。
     */
    private static final class ScriptClassLoader extends URLClassLoader {

        /** 必须由父加载器提供的包前缀（契约 + JDK + 脚本运行时本身）。 */
        private static final String[] PARENT_FIRST = {
                "java.", "javax.", "jdk.", "sun.", "com.sun.",
                "groovy.", "org.codehaus.groovy.",
                // 引擎契约与脚本运行时:脚本拿到的 Api/Context 必须与引擎
                // 是同一份 Class
                "com.bb_docs.hermitix.load.api.", "com.bb_docs.hermitix.load.scriptrt.", "com.bb_docs.hermitix.load.scriptrun.",
                "com.bb_docs.hermitix.load.metrics.", "com.bb_docs.hermitix.load.script.",
        };

        ScriptClassLoader(URL[] urls, ClassLoader parent) {
            super("hermitix-load-script", urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if (c == null) {
                    if (parentFirst(name)) {
                        c = super.loadClass(name, false);
                    } else {
                        try {
                            c = findClass(name);
                        } catch (ClassNotFoundException notInJar) {
                            // jar 里没有 → 再问父加载器（脚本依赖引擎已有的库）
                            c = super.loadClass(name, false);
                        }
                    }
                }
                if (resolve) {
                    resolveClass(c);
                }
                return c;
            }
        }

        private static boolean parentFirst(String name) {
            for (String p : PARENT_FIRST) {
                if (name.startsWith(p)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * 按 manifest 约定找入口类。
     *
     * 优先级：{@code hermitix-load-script}（显式）> {@code Main-Class}
     * （jar 工具默认会写）> 唯一实现类。
     *
     * 之所以 {@code hermitix-load-script} 优先：可执行 jar 的 Main-Class
     * 可能指向一个带 main 方法的启动类，而不是脚本入口。
     *
     * <b>键名为什么用连字符而不是点</b>：JDK 的
     * {@code java.util.jar.Attributes.Name} 只允许字母/数字/连字符，
     * 含点的键名（如 hermitix.script）会让 getValue 直接抛
     * IllegalArgumentException。这是实测踩到的——
     * 写盘后再读 manifest 才发现，编译期毫无提示。
     */
    public String discoverEntryClass() throws IOException {
        try (var jar = new JarFile(jarPath.toFile())) {
            Manifest mf = jar.getManifest();
            if (mf != null) {
                // 入口键：新键 hermitix-load-script，回落旧键 hermitron-script
            // （项目 2026-11-15 改名——用户手里已有 jar 脚本的 manifest 是
            // 旧键，不回落等于集体失效；新旧的兼容窗口至少留一个版本）。
            String explicit = attr(mf, "hermitix-script");
            if (explicit == null || explicit.isBlank()) {
                explicit = attr(mf, "hermitron-script");
            }
                if (explicit != null && !explicit.isBlank()) {
                    return explicit.trim();
                }
                String main = attr(mf, "Main-Class");
                if (main != null && !main.isBlank()) {
                    return main.trim();
                }
            }
        }

        // 兜底：扫 jar 里的类，找唯一一个实现了 Script 的。
        List<String> candidates = new ArrayList<>();
        try (var cl = new ScriptClassLoader(
                new URL[]{jarPath.toUri().toURL()}, JarLoader.class.getClassLoader());
             var jar = new JarFile(jarPath.toFile())) {
            var e = jar.entries();
            while (e.hasMoreElements()) {
                String n = e.nextElement().getName();
                if (!n.endsWith(".class")) {
                    continue;
                }
                String cn = n.substring(0, n.length() - ".class".length())
                        .replace('/', '.');
                if (implementsScript(cl, cn)) {
                    candidates.add(cn);
                }
            }
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        if (candidates.isEmpty()) {
            throw new IllegalStateException(String.format(
                "jar %s 里没有实现 %s 的类", jarPath.getFileName(), Script.class.getName()));
        }
        throw new IllegalStateException(String.format(
            "jar %s 里有 %d 个候选入口类，且 manifest 未指定 hermitix.script: %s",
            jarPath.getFileName(), candidates.size(), candidates));
    }

    /**
     * 读一个 manifest 属性，键名不合法时返回 null 而不是抛。
     *
     * JDK 的 Attributes.getValue 对含点/空格的键名会抛
     * IllegalArgumentException。加载器不该因为用户 jar 里有个怪键
     * 就整个失败——那会让"脚本有个无关紧要的坏键"变成"引擎起不来"。
     */
    private static String attr(Manifest mf, String key) {
        try {
            return mf.getMainAttributes().getValue(key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 判断一个类名是否实现了 Script。
     *
     * 用"加载后判定"而不是"读字节码"——后者要引 ASM 之类的库，
     * 而 docs/12 的选型原则是标准库优先。
     */
    private boolean implementsScript(ClassLoader cl, String className) {
        try {
            // 必须用 jar 自己的加载器:用父加载器会把"引擎 classpath 上的
            // 同名类"当成候选,选出来的入口根本不是 jar 里的那个。
            Class<?> c = Class.forName(className, false, cl);
            return Script.class.isAssignableFrom(c) && !c.isInterface()
                    && !java.lang.reflect.Modifier.isAbstract(c.getModifiers());
        } catch (Throwable ignored) {
            // 类加载失败（缺依赖、非本 jar 的引用类）——它就不是候选。
            return false;
        }
    }

    /** jar 文件是否存在且可读。 */
    public boolean exists() {
        return jarPath.toFile().isFile();
    }
}
