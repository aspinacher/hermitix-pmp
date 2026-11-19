package com.bb_docs.hermitix.load.script;

import com.bb_docs.hermitix.load.api.Script;

import groovy.lang.Binding;
import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovyShell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Groovy 脚本形态的加载器：源码在引擎启动时解释执行。
 *
 * <p>与 jar 形态的关系（docs/21 §4.3）：两者最终都是"Java 类 + api.Api"，
 * 差别只在<b>编译时机</b>——jar 是用户本地 javac 的二进制产物，
 * Groovy 是引擎启动时 {@code GroovyShell.evaluate} 的源码。
 * 共享 {@link Script} 接口、三段生命周期语义与指标口径。
 *
 * <p><b>两种输入</b>（docs/21 §4.1）：
 * <ul>
 *   <li>单个 {@code .groovy} 文件；</li>
 *   <li>{@code .zip} 压缩包，内含 {@code Script.groovy}（入口）与同目录
 *       的 {@code helpers.groovy} 等共享文件——展开后入口能引用它们。</li>
 * </ul>
 *
 * <p><b>为什么在 load 时就 evaluate（而不是第一轮迭代才编）</b>：
 * GroovyShell 首次执行要把源码编成 class，那笔开销若落在第一轮迭代上，
 * 第一秒的 TPS 会低一截，而现象会被误读成"SUT 慢"（docs/21 §4.3 的原话）。
 * 所以编译必须在启动期完成。
 *
 * <p><b>入口约定</b>：evaluate 的结果若是 {@link Script} 实例就直接用；
 * 否则按入口文件名去找同名类（{@code Script.groovy} → 类 {@code Script}），
 * 实例化后使用。两种写法都能落地，避免只认一种而让用户困惑。
 *
 * <p><b>已知边界</b>：沙箱未做（docs/21 §6 列为未完成项，Java 侧逃逸面
 * 比 Lua 大：反射可达 setAccessible），当前 Groovy 脚本可触达 JVM 全部能力。
 */
public final class GroovyLoader implements AutoCloseable {

    /** 压缩包内的入口文件名（docs/21 §4.1 约定）。 */
    private static final String ENTRY_NAME = "Script.groovy";

    private final Path source;
    /** 压缩包展开目录；单文件形态为 null。 */
    private Path expandedDir;

    public GroovyLoader(Path source) {
        this.source = source;
    }

    /**
     * 加载并预热脚本。
     *
     * @param className 入口类名；为空时按约定自动发现
     * @return 脚本实例；加载失败抛异常而不是返回 null——静默返回 null
     *         会让"脚本没跑"看起来像"脚本跑了但没数据"
     */
    public Script load(String className) {
        try {
            return doLoad(className);
        } catch (RuntimeException e) {
            // 失败也要收口:展开目录是 load 里建的,报错路径上不清理
            // 就会越攒越多(实测残留过 3 个,来源正是失败的加载)。
            close();
            throw e;
        }
    }

    private Script doLoad(String className) {
        Path entry = resolveEntry();
        Path baseDir = entry.getParent();

        // 展开目录与脚本所在目录都要进 classpath：入口要能 import
        // 同目录的 helpers.groovy（Groovy 按源码路径找类）。
        List<Path> cp = new ArrayList<>();
        if (baseDir != null) {
            cp.add(baseDir);
        }
        if (expandedDir != null) {
            cp.add(expandedDir);
        }

        GroovyClassLoader gcl = new GroovyClassLoader(
                GroovyLoader.class.getClassLoader());
        for (Path p : cp) {
            gcl.addClasspath(p.toAbsolutePath().toString());
        }

        try {
            GroovyShell shell = new GroovyShell(gcl, new Binding());
            // 这里是"预热"发生的地方：evaluate 内部完成 Groovy→class 的编译。
            Object result = shell.evaluate(entry.toFile());
            Script instance = coerce(result, entry, gcl, className);
            if (instance == null) {
                throw new IllegalStateException(
                        "Groovy 脚本没有产出 com.bb_docs.hermitix.load.api.Script 实例: " + entry
                                + "（入口文件应以返回 new Xxx() 结尾，或定义与文件同名的类）");
            }
            return instance;
        } catch (IOException e) {
            throw new IllegalStateException("读取 Groovy 脚本失败: " + entry, e);
        } catch (RuntimeException e) {
            throw new IllegalStateException(explain(entry, e), e);
        }
    }

    /**
     * 把 Groovy 的编译错误翻译成人话。
     *
     * <p>最常见也最难看懂的一条是<b>类名与文件名撞名</b>：Groovy 会为
     * 脚本文件本身生成一个同名类，所以 {@code Script.groovy} 里再写
     * {@code class Script} 就得到 "Invalid duplicate class definition
     * of class Script"——这条报错完全指不到"改名就好"。
     */
    private static String explain(Path entry, RuntimeException e) {
        String msg = String.valueOf(e.getMessage());
        if (msg.contains("duplicate class definition")
                || msg.contains("already declared")) {
            String base = baseName(entry.getFileName().toString());
            return "Groovy 脚本编译失败: 入口文件里的类名与文件名同名(" + base
                    + ")。Groovy 会为脚本文件生成同名类,撞名即重复定义——"
                    + "把类改成别的名字(如 class Demo)即可。原始错误: " + firstLine(msg);
        }
        return "Groovy 脚本编译/执行失败(" + entry + "): " + firstLine(msg);
    }

    /**
     * 把 evaluate 的结果收敛成 {@link Script}。
     *
     * <p>三条路，按可靠性排序：结果本身就是实例（最常见）→ 结果是 Class
     * → 按入口文件名找同名类（{@code Script.groovy} → {@code Script}）。
     */
    private Script coerce(Object result, Path entry, GroovyClassLoader gcl,
                          String className) {
        if (result instanceof Script s) {
            return s;
        }
        if (result instanceof Class<?> c) {
            Script s = instantiate(c);
            if (s != null) {
                return s;
            }
        }
        // 按类名找：显式给的优先，否则用入口文件名（去掉扩展名）。
        String want = (className != null && !className.isEmpty())
                ? className : baseName(entry.getFileName().toString());
        try {
            Class<?> c = gcl.loadClass(want);
            return instantiate(c);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private Script instantiate(Class<?> c) {
        if (!Script.class.isAssignableFrom(c)) {
            return null;
        }
        try {
            return (Script) c.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Groovy 脚本类无法实例化（需要无参构造）: " + c.getName(), e);
        }
    }

    /**
     * 找到入口源文件。
     *
     * <p>压缩包：展开后取根部的 {@code Script.groovy}；找不到则取唯一的
     * {@code .groovy}（只有一个源文件时不必强制改名）。
     * 单文件：就是它本身。
     */
    private Path resolveEntry() {
        String lower = source.getFileName().toString().toLowerCase();
        if (lower.endsWith(".zip")) {
            expandZip();
            Path entry = expandedDir.resolve(ENTRY_NAME);
            if (Files.exists(entry)) {
                return entry;
            }
            List<Path> groovies = listGroovy(expandedDir);
            if (groovies.size() == 1) {
                return groovies.get(0);
            }
            throw new IllegalStateException("压缩包 " + source
                    + " 里应有 " + ENTRY_NAME + "，或恰好一个 .groovy 源文件（实得 "
                    + groovies.size() + " 个）");
        }
        if (!Files.exists(source)) {
            throw new IllegalStateException("Groovy 脚本不存在: " + source);
        }
        return source;
    }

    /**
     * 展开压缩包到临时目录。
     *
     * <p><b>必须防 zip-slip</b>：条目名里的 {@code ../} 能把文件写到
     * 展开目录之外（覆盖系统文件）。每个条目的规范化路径都要确认仍在
     * 展开目录之内——这是解压代码的必修课，不是可选项。
     */
    private void expandZip() {
        try {
            expandedDir = Files.createTempDirectory("hermitix-load-groovy-");
            try (ZipInputStream zin = new ZipInputStream(
                    Files.newInputStream(source), StandardCharsets.UTF_8)) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    if (e.isDirectory()) {
                        continue;
                    }
                    Path target = expandedDir.resolve(e.getName()).normalize();
                    if (!target.startsWith(expandedDir)) {
                        throw new IllegalStateException(
                                "压缩包条目越出展开目录（zip-slip）: " + e.getName());
                    }
                    Files.createDirectories(target.getParent());
                    // 注意:不能写 try (InputStream in = zin) —— 那会在第一个
                    // 条目之后就把 ZipInputStream 关掉,后续条目全部读失败
                    // (症状是"展开压缩包失败"而看不出是这个原因)。
                    Files.copy(zin, target);
                    zin.closeEntry();
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("展开 Groovy 压缩包失败: " + source, e);
        }
    }

    private List<Path> listGroovy(Path dir) {
        List<Path> out = new ArrayList<>();
        try (var s = Files.walk(dir)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".groovy"))
                    .forEach(out::add);
        } catch (IOException e) {
            throw new IllegalStateException("扫描展开目录失败: " + dir, e);
        }
        out.sort(java.util.Comparator.comparing(Path::toString));
        return out;
    }

    /** 取错误信息首行(多行栈里首行才是有用的那句)。 */
    private static String firstLine(String s) {
        int nl = s.indexOf((char) 10);
        return nl > 0 ? s.substring(0, nl) : s;
    }

    private static String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    /** 清理展开目录（压缩包形态）。 */
    @Override
    public void close() {
        if (expandedDir == null) {
            return;
        }
        Path dir = expandedDir;
        expandedDir = null;
        // 与 Go 的 internal/scriptbuild 同一条纪律:临时目录必须收口,
        // 不收的后果是越攒越多。
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 清理失败不该让压测失败
                }
            });
        } catch (IOException ignored) {
        }
    }

    /** 便于诊断：入口源文件的规范化路径。 */
    public String entryPath() {
        return Paths.get(source.toString()).toAbsolutePath().toString();
    }
}