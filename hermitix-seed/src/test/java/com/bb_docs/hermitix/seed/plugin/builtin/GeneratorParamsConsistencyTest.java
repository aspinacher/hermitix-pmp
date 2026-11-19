package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成器参数自描述必须与**代码实读**的参数对齐（见 docs/26 §15）。
 *
 * <p>{@code params()} 是 Web 字段表单的唯一数据源（
 * {@code WebServer} 的 /api/generators）。
 * 两者不一致就是**静默丢功能**：声明了不读 = 表单上画个没用的输入框；
 * 读了不声明 = 用户根本没地方配（而 {@code GeneratorCatalog} 的说明里还写着「可配」）。
 *
 * <p>本类是**手工核对的期望表**，不是从源码解析出来的——解析源码的测试
 * 容易在自己的正则上和实现一起烂掉。表要人工维护，但错了立刻红。
 */
class GeneratorParamsConsistencyTest {

    /**
     * 每个内置生成器「代码实读的参数键」——{@code Options.xxx(ctx, "key", ...)} 里那些。
     *
     * <p>维护方式：改动 generate() 的读取键时同步改这里，测试会盯着。
     */
    private static final Map<String, Set<String>> ACTUALLY_READ = Map.ofEntries(
            Map.entry("seq", Set.of("prefix", "width", "start", "step")),
            Map.entry("const", Set.of("value")),
            Map.entry("enum", Set.of("values")),
            Map.entry("dict", Set.of("dict", "pick")),
            Map.entry("int", Set.of("min", "max")),
            Map.entry("decimal", Set.of("min", "max", "scale")),
            Map.entry("date", Set.of("from", "to", "format")),
            Map.entry("str", Set.of("minLen", "maxLen")),
            Map.entry("ref", Set.of("from", "field", "by")),
            Map.entry("idcard", Set.of("region", "from", "to", "gender")),
            Map.entry("phone", Set.of("prefix")),
            Map.entry("email", Set.of("domain")),
            Map.entry("name", Set.of("rare", "minority")),
            Map.entry("address", Set.of()),
            Map.entry("bankcard", Set.of("bin", "length")),
            Map.entry("uscc", Set.of()),
            Map.entry("custom", Set.of()));

    private static Set<String> declaredKeys(String type) {
        Set<String> keys = new java.util.HashSet<>();
        for (ParamSpec spec : declared(type)) {
            keys.add(spec.key());
        }
        return keys;
    }

    /** 声明 ⊆ 实读：不允许有幽灵表单字段（画了却没用）。 */
    @Test
    void noDeclaredParamIsIgnoredByCode() {
        for (Map.Entry<String, Set<String>> e : ACTUALLY_READ.entrySet()) {
            String type = e.getKey();
            Set<String> ghosts = new java.util.HashSet<>(declaredKeys(type));
            ghosts.removeAll(e.getValue());
            assertTrue(ghosts.isEmpty(),
                    "生成器 " + type + " 声明了代码从不读取的参数（幽灵表单字段）：" + ghosts);
        }
    }

    /** 实读 ⊆ 声明 + 默认值：不允许有用户配不到的功能。 */
    @Test
    void everyReadParamIsConfigurableByUser() {
        for (Map.Entry<String, Set<String>> e : ACTUALLY_READ.entrySet()) {
            String type = e.getKey();
            Set<String> hidden = new java.util.HashSet<>(e.getValue());
            hidden.removeAll(declaredKeys(type));
            assertTrue(hidden.isEmpty(),
                    "生成器 " + type + " 读取了却未声明的参数（用户在表单上配不到）：" + hidden);
        }
    }

    /**
     * 逐个点名那几个「此前彻底没有表单」的生成器——上面的循环若被误改成空表，
     * 这条还会红。
     */
    @Test
    void previouslyUnconfigurableGeneratorsNowExposeParams() {
        assertEquals(Set.of("prefix", "width", "start", "step"), declaredKeys("seq"));
        assertEquals(Set.of("min", "max", "scale"), declaredKeys("decimal"));
        assertEquals(Set.of("min", "max"), declaredKeys("int"));
        assertEquals(Set.of("from", "to", "format"), declaredKeys("date"));
        assertEquals(Set.of("values"), declaredKeys("enum"));
        assertEquals(Set.of("dict", "pick"), declaredKeys("dict"));
        assertEquals(Set.of("from", "field", "by"), declaredKeys("ref"));
        assertEquals(Set.of("value"), declaredKeys("const"));
    }

    /** 「一个参数都没有」的生成器，必须真的是空声明而不是漏测（name 已于 MDU-10 声明 rare）。 */
    @Test
    void generatorsWithoutParamsDeclareNothing() {
        for (String type : List.of("address", "uscc")) {
            assertTrue(declaredKeys(type).isEmpty(),
                    type + " 应当无可配置参数（其 region/city/givenLength 是幽灵声明，已删）");
        }
    }

    private static List<ParamSpec> declared(String type) {
        var generator = com.bb_docs.hermitix.seed.service.DefaultPlugins.generators()
                .generator(type);
        assertTrue(generator != null, "内置生成器应存在：" + type);
        return generator.params();
    }

    /** 表单能拿到 pick 是枚举——GUI 据此画下拉而非文本框。 */
    @Test
    void dictPickIsEnumControl() {
        ParamSpec pick = declared("dict").stream()
                .filter(s -> s.key().equals("pick")).findFirst().orElseThrow();
        assertEquals(ParamSpec.Kind.ENUM, pick.kind());
        assertTrue(pick.options() != null && pick.options().contains("cycle")
                && pick.options().contains("random"), String.valueOf(pick.options()));
    }

    /**
     * 上面那张期望表是**手工维护**的——所以它自己需要一道防呆。
     *
     * <p>这道断言用**抛源码**的办法独立算一遍「实读键」，与手工表对照：
     * 哪天有人改了 {@code Options.xxx(ctx, "key")} 的键名而没同步表，
     * 或者有人在 Javadoc 里写下 {@code Options.integer(ctx, "givenLength", 0)}
     * 这种"设想中的代码"（{@code NameGenerator} 的注释里就有一段），
     * 两种都会被这里抓到——后者正是我维护表时误判过一次的情形。
     *
     * <p>必须**剥掉注释与字符串字面量**再匹配：否则 Javadoc 与错误信息里的
     * 示例代码会被当成真实读取，报出根本不存在的漂移（实测踩过）。
     */
    @Test
    void handMaintainedTableMatchesSourceScan() throws Exception {
        java.nio.file.Path dir = java.nio.file.Paths.get("src", "main", "java",
                "com", "bb_docs", "hermitix", "seed", "plugin", "builtin");

        java.util.regex.Pattern declared =
                java.util.regex.Pattern.compile("ParamSpec\\.\\w+\\(\\s*\"([a-zA-Z]+)\"");
        java.util.regex.Pattern read =
                java.util.regex.Pattern.compile("Options\\.\\w+\\(\\s*ctx\\s*,\\s*\"([a-zA-Z]+)\"");

        try (var files = java.nio.file.Files.list(dir)) {
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (!name.endsWith("Generator.java")) {
                    continue;
                }
                String code = strip(java.nio.file.Files.readString(f));
                String type = typeOf(code, name);
                java.util.Set<String> scanned = new java.util.TreeSet<>();
                for (var m : declared.matcher(code).results().map(mm -> mm.group(1)).toList()) {
                    scanned.add(m);
                }
                for (var m : read.matcher(code).results().map(mm -> mm.group(1)).toList()) {
                    scanned.add(m);
                }
                java.util.Set<String> expected = new java.util.TreeSet<>(ACTUALLY_READ.get(type));
                assertEquals(expected, scanned, name + " 的实读/声明键与测试的期望表不一致"
                        + "（扫描得 " + scanned + "，表里是 " + expected
                        + "）。若你刚改了参数名，请同步这张表；"
                        + "若改动只在注释里，那不该出现在差异中——检查 strip() 是否失效");
            }
        }
    }

    /** 从源码里取 {@code return "类型";}。 */
    private static String typeOf(String code, String fileName) {
        var m = java.util.regex.Pattern.compile("return\\s+\"([a-zA-Z-]+)\";")
                .matcher(code);
        if (m.find()) {
            return m.group(1);
        }
        return fileName.replace("Generator.java", "");
    }

    /**
     * 剥掉**块注释与行注释**，字符串字面量**保留**。
     *
     * <p>实测踩过两个坑，都记在这里：
     * <ol>
     *   <li>**只剥注释就够**。Javadoc 里的示例代码
     *       （{@code NameGenerator} 注释中有一段
     *       {@code Options.integer(ctx, "givenLength", 0)}）会被源码扫描当成真实读取，
     *       据此报出"读了却没声明"的假漂移——剥掉注释即可消除；</li>
     *   <li>**不能顺手把字符串也剥掉**。我第一版连字符串一起清成空，
     *       于是 {@code return "seq";} 变成 {@code return ;}，
     *       类型号全丢、查表得 null、直接 NPE。字符串是代码不是注释，
     *       没有理由为它们撒谎。</li>
     * </ol>
     */
    private static String strip(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    i++;
                }
                i = Math.min(i + 2, n);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
