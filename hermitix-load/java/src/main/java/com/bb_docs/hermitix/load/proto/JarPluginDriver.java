package com.bb_docs.hermitix.load.proto;

import com.bb_docs.hermitix.load.proto.spi.DriverSpi;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * jar 协议插件的加载与调用（ServiceLoader + 隔离类加载器）。
 *
 * <p>jar 识别（缺一即拒，注册表记账）：清单含 {@code hermitix-plugin: true}；
 * SPI 实现的 abiVersion == DriverSpi.ABI_VERSION；驱动名非空。
 *
 * <p><b>隔离规则</b>（见 {@link Loader}）：com.bb_docs.hermitix.load.* 里只有
 * 白名单前缀（proto.spi / api 契约 / json 及其依赖）对插件可见；其余引擎
 * 内部类默认拒绝——但插件 jar 里<b>自带的同名前缀副本</b>放行（那是插件
 * 私有依赖，从本 jar 直接定义、不经父加载器），jar 里没有的才真拒绝。
 *
 * <p>一个 jar 可含多个 DriverSpi 实现，逐个注册；驱动名冲突由注册表按
 * "先加载者为准"记账（与 DLL 分支同一条规则）。
 */
public final class JarPluginDriver implements DriverHandle {

    /** 引擎白名单：插件可见的引擎类前缀（其余 com.bb_docs.hermitix.load.* 一律拒绝）。 */
    static final List<String> VISIBLE_ENGINE_PREFIXES = List.of(
            "com.bb_docs.hermitix.load.proto.spi.",
            "com.bb_docs.hermitix.load.api.",
            "com.bb_docs.hermitix.load.json.",
            "com.bb_docs.hermitix.load.sink.BucketJsonEscape"); // json.Json 的依赖

    private final Path jarPath;
    private final DriverSpi spi;

    private JarPluginDriver(Path jarPath, DriverSpi spi) {
        this.jarPath = jarPath;
        this.spi = spi;
    }

    /** 加载一个插件 jar 里的全部 SPI 实现（marker/版本/名字任一不符即抛 IllegalStateException）。 */
    public static List<JarPluginDriver> loadAll(Path jarPath) {
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            Manifest mf = jf.getManifest();
            String marker = mf == null ? null : mf.getMainAttributes().getValue("hermitix-plugin");
            if (marker == null || !"true".equalsIgnoreCase(marker.trim())) {
                throw new IllegalStateException("缺清单键 hermitix-plugin: true（不是 hermitix 插件 jar？）");
            }
        } catch (IOException e) {
            throw new IllegalStateException("读 jar 清单失败: " + e.getMessage(), e);
        }
        Loader loader = new Loader(new URL[]{ toUrl(jarPath) }, JarPluginDriver.class.getClassLoader());
        List<JarPluginDriver> out = new ArrayList<>();
        Iterator<DriverSpi> it = ServiceLoader.load(DriverSpi.class, loader).iterator();
        while (true) {
            DriverSpi spi;
            try {
                if (!it.hasNext()) {
                    break;
                }
                spi = it.next();
            } catch (ServiceConfigurationError e) {
                // ServiceLoader 的装载失败是 Error:转成 IllegalStateException 让注册表照常记账。
                throw new IllegalStateException("SPI 装载失败: " + e.getMessage(), e);
            }
            if (spi.abiVersion() != DriverSpi.ABI_VERSION) {
                throw new IllegalStateException(String.format(
                        "SPI 版本 %d 与宿主 %d 不兼容（请升级插件）",
                        spi.abiVersion(), DriverSpi.ABI_VERSION));
            }
            String name = spi.name() == null ? "" : spi.name().trim();
            if (name.isEmpty()) {
                throw new IllegalStateException("SPI 实现返回空驱动名");
            }
            out.add(new JarPluginDriver(jarPath, spi));
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("jar 内没有 " + DriverSpi.class.getName() + " 实现");
        }
        return out;
    }

    private static URL toUrl(Path jarPath) {
        try {
            return jarPath.toUri().toURL();
        } catch (IOException e) {
            throw new IllegalStateException("jar 路径转 URL 失败: " + jarPath, e);
        }
    }

    // ---- DriverHandle：C ABI 的 long 句柄语义映射到插件会话对象 ----

    private final AtomicLong seq = new AtomicLong();
    private final Map<Long, Object> sessions = new ConcurrentHashMap<>();

    @Override
    public String name() {
        return spi.name();
    }

    @Override
    public String source() {
        return "jar " + jarPath.getFileName();
    }

    @Override
    public int abiVersion() {
        return spi.abiVersion();
    }

    @Override
    public long open(PluginDriver.SessionConfig cfg) {
        DriverSpi.SpiConfig c = new DriverSpi.SpiConfig();
        c.endpoint = cfg.endpoint;
        if (cfg.headers != null) {
            c.headers.putAll(cfg.headers);
        }
        c.timeoutMs = cfg.timeoutMs;
        if (cfg.options != null) {
            c.options.putAll(cfg.options);
        }
        if (cfg.deps != null) {
            c.deps.putAll(cfg.deps); // jar 无 C 边界，deps 不做下划线过滤
        }
        Object s;
        try {
            s = spi.open(c);
        } catch (Exception e) {
            throw new IllegalStateException("插件 " + name() + " 建立会话失败: " + e.getMessage(), e);
        }
        if (s == null) {
            throw new IllegalStateException("插件 " + name() + " 建立会话失败（open 返回 null）");
        }
        long id = seq.incrementAndGet();
        sessions.put(id, s);
        return id;
    }

    @Override
    public String doOnce(long handle, String step, Object req) {
        Object s = sessions.get(handle);
        if (s == null) {
            throw new IllegalStateException("插件 " + name() + " 的会话未建立（句柄 " + handle + "）");
        }
        try {
            return spi.doOnce(s, step, req);
        } catch (Exception e) {
            throw new IllegalStateException("插件 " + name() + " 调用失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void closeSession(long handle) {
        Object s = sessions.remove(handle);
        if (s == null) {
            return; // 幂等：重复关闭/未知句柄都安全收尾
        }
        try {
            spi.close(s);
        } catch (Exception e) {
            throw new IllegalStateException("插件 " + name() + " 关闭会话失败: " + e.getMessage(), e);
        }
    }

    /**
     * 隔离加载器：引擎内部类（白名单外）默认拒绝——无论来自父加载器还是
     * 本 jar；但 jar 自带副本放行（从本 jar 直接定义，不经父加载器）。
     *
     * <p>必须覆写 loadClass 而不是只换 parent——parent-first 失败后会回落到
     * 自带查找，只换 parent 挡不住插件 jar 里偷带的同名引擎类；而"自带副本
     * 放行"又要求在这里区分"偷带"（jar 里没有，只能来自父）与"私有副本"
     */
    static final class Loader extends URLClassLoader {
        Loader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("com.bb_docs.hermitix.load.")
                    && VISIBLE_ENGINE_PREFIXES.stream().noneMatch(name::startsWith)) {
                // 引擎前缀默认不可见；jar 自带副本是插件私有依赖,放行
                try {
                    Class<?> own = findClass(name);
                    if (resolve) {
                        resolveClass(own);
                    }
                    return own;
                } catch (ClassNotFoundException e) {
                    throw new ClassNotFoundException(
                            "插件不可见引擎内部类(且 jar 未自带副本): " + name);
                }
            }
            return super.loadClass(name, resolve);
        }

        /** 测试与诊断用：绕过父委派直接从本 jar 查找（findClass 是 protected，同包子类外不可直接调）。 */
        Class<?> findInJar(String name) throws ClassNotFoundException {
            return findClass(name);
        }
    }
}
