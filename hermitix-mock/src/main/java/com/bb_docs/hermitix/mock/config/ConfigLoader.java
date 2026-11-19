package com.bb_docs.hermitix.mock.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 简单配置加载器。
 * 加载 application.yaml 及 profile 特定配置（application-{profile}.yaml），
 * 支持环境变量占位符 ${VAR:default} 替换。
 *
 * <p>优先级（低 → 高）：打包内 application.yaml → 打包内 application-{profile}.yaml
 * → 系统属性 -Dhermitix.* → **运行目录下的 application-{profile}.yaml**（外部覆盖）
 * → {@code ${VAR:default}} 占位符解析。
 *
 * <p>运行目录覆盖文件（与打包内同名、**同一套键**）让运维**不必改 jar 内配置**：放进运行目录即生效、优先级最高。
 */
public class ConfigLoader {

    private static final Logger log = LoggerFactory.getLogger(ConfigLoader.class);

    private static final String DEFAULT_CONFIG = "application.yaml";

    /**
     * 外部覆盖文件路径的系统属性名：设了就用它，否则用运行目录下的同名 profile 文件。
     *
     * <p>给运维一个把覆盖文件放到别处（如 {@code /etc/hermitix/}）的开关；
     * 测试也用它把文件指到临时目录，避免往仓库根目录写东西。
     */
    public static final String OVERLAY_PROPERTY = "hermitix.config.overlay";

    /** 已报过"加载外部配置覆盖"的路径：每路径只 INFO 一次，运行期重读改走 DEBUG（见 {@link #loadExternalOverlay}）。 */
    private static final java.util.Set<Path> REPORTED_OVERLAYS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 解析外部覆盖文件路径：系统属性优先，否则用运行目录下的 {@code defaultFileName}。 */
    public static Path overlayPath(String defaultFileName) {
        String override = System.getProperty(OVERLAY_PROPERTY);
        return Path.of(override != null && !override.isBlank() ? override : defaultFileName);
    }

    private final Map<String, Object> config = new ConcurrentHashMap<>();
    private final Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));

    public ConfigLoader(String profile) {
        // 1. 加载基础配置
        load(DEFAULT_CONFIG);
        // 2. 加载 profile 专用配置（覆盖基础）
        if (profile != null && !profile.isEmpty()) {
            load("application-" + profile + ".yaml");
        }
        // **只在两次 load 之后扁平化一次**：否则第 2 步的 mergeDeep 面对的是已扁平的表
        // （`target.get("hermitix")` 为 null），会走 else 把 profile 的整棵子树塞成顶层键——
        // 与 base 的扁平叶子并存，最终谁覆盖谁取决于哈希迭代顺序（profile 覆盖随机失效）。
        flatten(config, "");
        // 3. 系统属性覆盖（-Dhermitix.*）
        overrideFromEnv();
        // 4. 运行目录的同名覆盖文件（最高优先级）
        if (profile != null && !profile.isEmpty()) {
            loadExternalOverlay("application-" + profile + ".yaml");
        }
        // 5. 解析占位符
        resolvePlaceholders(config);
    }

    /**
     * 加载**运行目录**下的同名配置文件作为外部覆盖——优先级高于打包进 jar 的那份。
     *
     * <p>与打包内同名文件是**同一套键空间**——不存在第二份配置格式：直接写点分键即可覆盖。
     *
     * <p>按**扁平点分键**并入：外部文件先单独展开再 {@code putAll}，避免与已展开的配置
     * 混出「既有点分键又有嵌套 Map」的中间态。
     */
    private void loadExternalOverlay(String fileName) {
        Path path = overlayPath(fileName);
        if (!Files.exists(path)) {
            return;
        }
        try (InputStream is = Files.newInputStream(path)) {
            Map<String, Object> overlay = new LinkedHashMap<>();
            for (Object doc : yaml.loadAll(is)) {
                if (doc instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) raw;
                    flatten(m, "");
                    overlay.putAll(m);
                }
            }
            config.putAll(overlay);
            // 每个 overlay 路径只报一次：运行期重读（池参数热调整每 scanIntervalSeconds
            // 新建一份 ConfigLoader，见《平台公共/06》§2.1）会把同一行刷成日志噪声，
            // 而"我的覆盖配置到底生效没有"只在**第一次**看到时有价值。
            if (REPORTED_OVERLAYS.add(path.toAbsolutePath())) {
                log.info("加载外部配置覆盖: {}（{} 项）", path.toAbsolutePath(), overlay.size());
            } else {
                log.debug("加载外部配置覆盖: {}（{} 项）", path.toAbsolutePath(), overlay.size());
            }
        } catch (Exception e) {
            log.warn("加载外部配置失败 [{}]: {}", fileName, e.getMessage());
        }
    }

    private void load(String resource) {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(resource)) {
            if (is != null) {
                // 逐文档深合并（application.yaml 可能含 --- 分隔的多文档）
                for (Object doc : yaml.loadAll(is)) {
                    if (doc instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> loaded = (Map<String, Object>) doc;
                        mergeDeep(config, loaded);
                    }
                }
                // 运行期重读（池参数热调整每 scanIntervalSeconds 就新建一份 ConfigLoader，
                // 见《平台公共/06》§2.1）会把这三行刷成日志噪声，故降 DEBUG；
                // 启动期那份配置从哪来的仍由 Starter 的启动横幅与这里的 overlay 记录交代。
                log.debug("加载配置: {}", resource);
            }
        } catch (Exception e) {
            log.warn("加载配置失败 [{}]: {}", resource, e.getMessage());
        }
        // **不在这里扁平化**：base 与 profile 需先各自以**嵌套结构**参与 mergeDeep 深合并，
        // 全部加载完再由构造函数统一 flatten 一次——否则第二次 load 面对已扁平的表，深层覆盖
        // 会退化成「整棵子树塞成顶层键」与旧扁平叶子并存、谁覆盖谁取决于哈希序（profile 覆盖随机失效）。
    }

    /** 递归展开嵌套 Map 为点分键（hermitix.httpServer.port），子 Map 内容提升到当前层。 */
    @SuppressWarnings("unchecked")
    private static void flatten(Map<String, Object> map, String prefix) {
        Map<String, Object> expanded = new LinkedHashMap<>();
        // 按 raw 迭代：YAML 未加引号的数字/布尔键（如交易码 `10001:`）会被 SnakeYAML 解析成
        // Integer/Boolean，直接当 String 用会 ClassCastException（整份配置加载失败）。
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) map).entrySet()) {
            String key = prefix.isEmpty() ? String.valueOf(entry.getKey())
                : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> raw) {
                // 先把子 Map 内部展开为点分键，再将其条目提升到当前层
                flatten((Map<String, Object>) raw, key);
                expanded.putAll((Map<String, Object>) raw);
            } else if (value != null) {
                // **丢弃 null 值**：YAML 的空值键（`notes:` / `db:\n  password:`）产出 null，
                // 而 config 是 ConcurrentHashMap（禁 null）→ 否则 putAll 抛 NPE、进程起不来。
                expanded.put(key, value);
            }
        }
        map.clear();
        map.putAll(expanded);
    }

    /** 深合并：source 的嵌套 Map 递归并入 target，标量直接覆盖。 */
    @SuppressWarnings("unchecked")
    private static void mergeDeep(Map<String, Object> target, Map<String, Object> source) {
        for (Map.Entry<?, ?> e : ((Map<?, ?>) source).entrySet()) {
            String key = String.valueOf(e.getKey());
            Object sv = e.getValue();
            if (sv instanceof Map<?, ?> raw && target.get(key) instanceof Map<?, ?>) {
                Map<String, Object> tv = (Map<String, Object>) target.get(key);
                mergeDeep(tv, (Map<String, Object>) raw);
            } else if (sv != null) {
                target.put(key, sv);   // null 值丢弃（ConcurrentHashMap 禁 null）
            }
        }
    }

    private void overrideFromEnv() {
        Properties env = System.getProperties();
        for (String key : env.stringPropertyNames()) {
            if (key.startsWith("hermitix.")) {
                config.put(key, env.getProperty(key));
            }
        }
    }

    private void resolvePlaceholders(Map<String, Object> map) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            entry.setValue(resolveValue(entry.getValue()));
        }
    }

    /** 递归解析值里的占位符：String 直接解析；Map/List **深入展开**（此前只认 String/Map，
     *  列表元素里的 ${VAR:default} 会被当字面量原样传下去）。 */
    @SuppressWarnings("unchecked")
    private Object resolveValue(Object value) {
        if (value instanceof String str) {
            return resolveString(str);
        }
        if (value instanceof Map) {
            resolvePlaceholders((Map<String, Object>) value);
            return value;
        }
        if (value instanceof List<?> rawList) {
            List<Object> list = (List<Object>) rawList;
            for (int i = 0; i < list.size(); i++) {
                list.set(i, resolveValue(list.get(i)));
            }
            return value;
        }
        return value;
    }

    private String resolveString(String value) {
        // 简单的 ${VAR:default} 替换
        int guard = 0;
        while (value.contains("${")) {
            if (++guard > 100) {
                // 自引用占位符（如 env FOO="${FOO}"）会导致长度不变化的无限循环
                // 达到保护阈值后，按原样返回值以避免死循环
                break;
            }
            int start = value.indexOf("${");
            int end = value.indexOf("}", start);
            if (end < 0) break;
            String placeholder = value.substring(start + 2, end);
            String replacement;
            if (placeholder.contains(":")) {
                String[] parts = placeholder.split(":", 2);
                replacement = lookup(parts[0]);
                if (replacement == null) replacement = parts[1];
            } else {
                replacement = lookup(placeholder);
            }
            if (replacement == null) replacement = "";
            value = value.substring(0, start) + replacement + value.substring(end + 1);
        }
        return value;
    }

    /**
     * 占位符取值：**环境变量优先，其次系统属性**（C-3，《平台公共/01》§6）。
     *
     * <p>覆盖链（{@code -Dhermitix.*}）走系统属性、而占位符此前只认环境变量——两条通道混用时
     * 极易困惑（同一个键设了系统属性却不生效）。这里让占位符也认系统属性兜底，通道语义统一。
     */
    private static String lookup(String name) {
        String v = System.getenv(name);
        return v != null ? v : System.getProperty(name);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, T defaultValue) {
        Object value = config.get(key);
        return value != null ? (T) value : defaultValue;
    }

    /** switch 模式匹配（JDK 21）：类型分派一目了然，null 显式成 case（YAML 键缺失与显式 null 同义）。 */
    public int getInt(String key, int defaultValue) {
        return switch (config.get(key)) {
            case null -> defaultValue;
            case Number n -> n.intValue();
            case String s -> {
                try { yield Integer.parseInt(s); } catch (NumberFormatException ignored) { yield defaultValue; }
            }
            default -> defaultValue;
        };
    }

    public String getString(String key, String defaultValue) {
        Object value = config.get(key);
        return value != null ? value.toString() : defaultValue;
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        return switch (config.get(key)) {
            case null -> defaultValue;
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;   // YAML 的 1/0（Integer）也算真/假
            case String s -> parseBool(s, defaultValue);
            default -> defaultValue;
        };
    }

    /** 宽松布尔解析：true/1/yes/on 为真，false/0/no/off 为假（大小写无关、容忍空白），否则取默认值。 */
    public static boolean parseBool(String s, boolean defaultValue) {
        String t = s.trim();
        if (t.equalsIgnoreCase("true") || t.equals("1") || t.equalsIgnoreCase("yes") || t.equalsIgnoreCase("on")) {
            return true;
        }
        if (t.equalsIgnoreCase("false") || t.equals("0") || t.equalsIgnoreCase("no") || t.equalsIgnoreCase("off")) {
            return false;
        }
        return defaultValue;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getMap(String key) {
        // 配置已扁平化为点分键（见 flatten），不存在嵌套 Map 值——按前缀重建 key 下的**直接子项**：
        // <key>.<child> -> value（warServer.ports、tcpServer.route.config 等调用方期望此形状）。
        // 否则 getMap 永远返回空表，运维指定的端口/路由配置被静默忽略。
        Map<String, Object> children = new LinkedHashMap<>();
        String prefix = key + ".";
        for (Map.Entry<String, Object> e : config.entrySet()) {
            String k = e.getKey();
            if (k.startsWith(prefix) && k.length() > prefix.length()) {
                children.put(k.substring(prefix.length()), e.getValue());
            }
        }
        if (!children.isEmpty()) {
            return children;
        }
        Object value = config.get(key);
        return value instanceof Map ? (Map<String, Object>) value : children;
    }
}
