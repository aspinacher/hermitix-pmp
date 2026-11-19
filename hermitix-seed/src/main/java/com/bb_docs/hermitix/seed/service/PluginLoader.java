package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Sink;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 插件加载器（见 docs/06 §3/§4）：扫描插件目录里的 JAR，读 {@code META-INF/hermitix/plugin.json}，
 * 校验 API 兼容性后用独立 ClassLoader 加载入口类，并注册到生成器/输出端注册表。
 *
 * <p>单个插件加载失败只记入 {@code skipped}，不影响内核与其它插件。
 * 加载器**不关闭**（类加载器需在整个运行期存活），随进程结束释放。
 */
public final class PluginLoader {

    private static final String DESCRIPTOR = "META-INF/hermitix/plugin.json";

    /** 内置插件清单：随内核分发，走与外部插件**相同**的注册路径（见 docs/06 §7）。 */
    private static final String BUILTIN_DESCRIPTOR = "META-INF/hermitix/builtin.json";

    /** 内核 SPI 版本；插件声明 {@code hermitix-seedApi: "1.x"} 表示兼容。 */
    private static final String SUPPORTED_API = "1";

    public record Loaded(String id, String name, String version, String api, String sha256,
                         List<String> entrypoints, int registered) {
        public Loaded {
            entrypoints = List.copyOf(entrypoints);
        }
    }

    public record Report(List<Loaded> loaded, List<String> skipped) {
        public Report {
            loaded = List.copyOf(loaded);
            skipped = List.copyOf(skipped);
        }
    }

    public Report load(List<Path> pluginDirs, GeneratorRegistry generators, SinkRegistry sinks) {
        return load(pluginDirs, generators, sinks, PluginPolicy.allowAll());
    }

    /** 按准入策略加载；不在白名单（且已启用白名单）的插件会被跳过并给出原因。 */
    public Report load(List<Path> pluginDirs, GeneratorRegistry generators, SinkRegistry sinks,
                       PluginPolicy policy) {
        List<Loaded> loaded = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Path dir : pluginDirs) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> jars = Files.newDirectoryStream(dir, "*.jar")) {
                for (Path jar : jars) {
                    try {
                        loaded.add(loadJar(jar, generators, sinks, policy));
                    } catch (Exception e) {
                        skipped.add(jar.getFileName() + "：" + e.getMessage());
                    }
                }
            } catch (IOException e) {
                skipped.add(dir + "：" + e.getMessage());
            }
        }
        return new Report(loaded, skipped);
    }

    /**
     * 加载**内置插件**（随内核分发的能力）：读 classpath 上的内置清单，
     * 用**同一段注册逻辑**装入注册表。
     *
     * <p>这样「内置」与「外部」插件走的是同一条装配路径——架构上就是插件式的，
     * 内置不是内核里的硬编码分支。
     */
    public Report loadBuiltin(GeneratorRegistry generators, SinkRegistry sinks) {
        byte[] bytes;
        try (InputStream in = PluginLoader.class.getClassLoader()
                .getResourceAsStream(BUILTIN_DESCRIPTOR)) {
            if (in == null) {
                return new Report(List.of(), List.of());
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            return new Report(List.of(), List.of("内置插件清单读取失败：" + e.getMessage()));
        }
        try {
            Map<String, Object> descriptor = parseDescriptor(bytes);
            String api = text(descriptor.get("hermitix-seedApi"));
            if (!apiSupported(api)) {
                return new Report(List.of(), List.of("内置插件 API 版本不兼容：" + api));
            }
            List<String> entrypoints = stringList(descriptor.get("entrypoints"));
            // 内置清单是自己发布的，入口类本就住在内核包内 → trusted
            int registered = register(entrypoints, PluginLoader.class.getClassLoader(), true,
                    generators, sinks);
            return new Report(List.of(new Loaded(text(descriptor.get("id")),
                    text(descriptor.get("name")), text(descriptor.get("version")), api,
                    "(内置)", entrypoints, registered)), List.of());
        } catch (Exception e) {
            return new Report(List.of(), List.of("内置插件加载失败：" + e.getMessage()));
        }
    }

    /**
     * 把入口类注册到两类注册表（内置与外部共用）。
     *
     * <p>{@code trusted} 表示这批入口类是否「我们自己发布的」（内置清单）。
     * **只有外部插件**才需要 {@link #requireNotKernelPackage}——内置能力本来就住在内核包里，
     * 一刀切地禁内核前缀会把内置能力全部挡死在门外（实测 6 项测试因此挂掉）。
     *
     * @return 注册的能力数量
     */
    private static int register(List<String> entrypoints, ClassLoader loader, boolean trusted,
                                GeneratorRegistry generators, SinkRegistry sinks) throws Exception {
        int registered = 0;
        for (String name : entrypoints) {
            if (!trusted) {
                requireNotKernelPackage(name);
            }
            Object instance = Class.forName(name, true, loader).getDeclaredConstructor().newInstance();
            if (instance instanceof Generator generator) {
                generators.register(generator);
                registered++;
            } else if (instance instanceof Sink sink) {
                sinks.register(sink.type(), () -> newInstance(loader, name, Sink.class));
                registered++;
            } else {
                throw new IllegalArgumentException("入口类未实现已知 SPI：" + name);
            }
        }
        return registered;
    }

    /** 内核自有前缀：插件入口类落在这些包里一律拒绝。 */
    private static final String KERNEL_PREFIX = "com.bb_docs.hermitix.";

    /**
     * 入口类不得声明在内核自己的包（{@value #KERNEL_PREFIX}{@code *}）内。
     *
     * <p>{@link PluginClassLoader} 的父加载器就是内核加载器，而 {@code defineClass}
     * 不校验包归属——于是一个 JAR 只要放个 {@code com/bb_docs/hermitix-seed/spi/Generator.class}
     * 进去，{@code Class.forName(name, true, loader)} 就会在**插件加载器**里定义出这个类，
     * 与内核的同名类型形成两个互不相干的 {@code Class} 对象。往小了说是类型错乱，
     * 往大了说插件可以用同名类骗过 instanceof 之外的每一处判断。
     *
     * <p>注意：这道校验**不是性能优化而是安全边界**，且必须在 {@code Class.forName}
     * **之前**做——真去加载了才拦，类已经定义完、副作用已发生。
     */
    private static void requireNotKernelPackage(String className) {
        if (className.startsWith(KERNEL_PREFIX)) {
            throw new IllegalArgumentException("入口类不得位于内核包 " + KERNEL_PREFIX + "* 内："
                    + className + "（插件应使用自己的包名，如 com.example.myplugin）");
        }
    }

    /**
     * 解析插件描述（JSON 是 YAML 子集）。
     *
     * <p>descriptor 是**第三方作者**写的文件，其编码不由我们控制——不能假定 UTF-8。
     * 实测 GBK 写的 {@code plugin.json}（含中文 name）按 UTF-8 读时插件**照常加载成功**，
     * 但 name/description 永久变成 U+FFFD：每一处插件清单里都是乱码，且不报错
     * （{@code new String(bytes, UTF_8)} 默认 REPLACE）。故与字典/配置/脚本同一套处理。
     */
    private static Map<String, Object> parseDescriptor(byte[] bytes) {
        String text = com.bb_docs.hermitix.seed.infer.TextReader.readRaw(bytes).text();
        Object parsed = new Yaml().load(text);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("插件描述格式不正确");
        }
        Map<String, Object> descriptor = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            // **值必须原样保留类型**：entrypoints 是 List，String.valueOf 会把它压成
            // 一个字符串，下游 stringList() 就拿不到项了（实测注册数 22→0、1→0）。
            // 改成只为键做 string 化，值原样透传。
            descriptor.put(String.valueOf(e.getKey()), e.getValue());
        }
        return descriptor;
    }

    private Loaded loadJar(Path jar, GeneratorRegistry generators, SinkRegistry sinks,
                           PluginPolicy policy) throws Exception {
        // 先把 JAR 全部读进内存，随后文件句柄即释放——否则 Windows 上无法替换/删除插件 JAR
        Map<String, byte[]> entries = readEntries(jar);
        byte[] descriptorBytes = entries.get(DESCRIPTOR);
        if (descriptorBytes == null) {
            throw new IllegalArgumentException("缺少 " + DESCRIPTOR);
        }
        Map<String, Object> descriptor = parseDescriptor(descriptorBytes);

        String api = text(descriptor.get("hermitix-seedApi"));
        if (!apiSupported(api)) {
            throw new IllegalArgumentException("插件 API 版本不兼容：" + api
                    + "（内核 spi 版本 " + SUPPORTED_API + ".x）");
        }

        String id = text(descriptor.get("id"));
        if (!policy.allows(id)) {
            throw new IllegalArgumentException("不在白名单（hermitix-seed.yaml 的 plugins.whitelist）：" + id);
        }
        String sha256 = sha256(jar);

        List<String> entrypoints = stringList(descriptor.get("entrypoints"));
        PluginClassLoader loader = new PluginClassLoader(PluginLoader.class.getClassLoader(), entries);
        int registered = register(entrypoints, loader, false, generators, sinks);

        return new Loaded(id, text(descriptor.get("name")), text(descriptor.get("version")),
                api, sha256, entrypoints, registered);
    }

    /** 把 JAR 的全部条目读进内存（跳过目录项）。 */
    private static Map<String, byte[]> readEntries(Path jar) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (JarFile file = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> items = file.entries();
            while (items.hasMoreElements()) {
                JarEntry entry = items.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                try (InputStream in = file.getInputStream(entry)) {
                    entries.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        return entries;
    }

    /** 插件 JAR 的 SHA-256，用于来源可追溯（见 docs/06 §9）。 */
    private static String sha256(Path jar) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(jar)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }

    private static boolean apiSupported(String api) {
        return api != null && (api.equals(SUPPORTED_API) || api.startsWith(SUPPORTED_API + "."));
    }

    private static <T> T newInstance(ClassLoader loader, String className, Class<T> type) {
        try {
            return type.cast(Class.forName(className, true, loader).getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法实例化插件入口类：" + className, e);
        }
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static List<String> stringList(Object v) {
        if (!(v instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(String.valueOf(item));
        }
        return out;
    }
}
