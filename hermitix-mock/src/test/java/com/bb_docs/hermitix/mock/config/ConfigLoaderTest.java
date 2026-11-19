package com.bb_docs.hermitix.mock.server.config;

import com.bb_docs.hermitix.PlatformVersion;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ConfigLoader} 单测（C-5，《平台公共/01》§6「无测试覆盖」）。
 *
 * <p>覆盖四条**配置地基**路径（改错会让整个进程行为漂移，却一直没有专项测）：
 * <ol>
 *   <li>打包内 base（{@code application.yaml}）+ profile（{@code application-httpServer.yaml}）**合并**且占位符已解析；</li>
 *   <li>系统属性 {@code -Dhermitix.*} **覆盖**打包内；</li>
 *   <li>运行目录同名文件（此处用 {@link ConfigLoader#OVERLAY_PROPERTY} 指到临时目录，**不往仓库根写**）
 *       高于系统属性，且**扁平化**为点分键；</li>
 *   <li>占位符 {@code ${VAR:default}}：有默认用默认；无默认且变量不存在 ⇒ 空串（C-2 行为）。</li>
 * </ol>
 */
class ConfigLoaderTest {

    @TempDir
    Path tmp;

    @AfterEach
    void cleanup() {
        // 系统属性在整个 JVM 内生效（surefire 同 fork 复用），必须清理，别污染别的用例
        System.clearProperty(ConfigLoader.OVERLAY_PROPERTY);
        System.clearProperty("hermitix.httpServer.port");
        System.clearProperty("HERMITIX_TEST_PROP_XYZ");
    }

    @Test
    @DisplayName("占位符：亦认系统属性兜底（C-3；环境变量仍优先）")
    void placeholderFallsBackToSystemProperty() throws Exception {
        System.setProperty("HERMITIX_TEST_PROP_XYZ", "fromProp");
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                test:
                  fromProp: '${HERMITIX_TEST_PROP_XYZ}'
                  withDefault: '${HERMITIX_TEST_PROP_XYZ:fallback}'
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals("fromProp", c.getString("hermitix.httpServer.test.fromProp", "?"),
            "无默认值时也应从系统属性取值（C-3；此前只认环境变量）");
        assertEquals("fromProp", c.getString("hermitix.httpServer.test.withDefault", "?"),
            "系统属性应优先于默认值");
    }

    @Test
    @DisplayName("打包内 base + profile 合并，且占位符已解析")
    void packagedBaseAndProfileMerged() {
        ConfigLoader c = new ConfigLoader("httpServer");
        // 只存在于 application-httpServer.yaml（profile 文件）——证明 profile 被加载
        assertEquals("16", c.getString("hermitix.httpServer.scriptThreads", "?"),
            "profile 专用键应可读");
        // 只存在于 application.yaml（base）——证明 base 也被加载
        assertEquals(PlatformVersion.VALUE, c.getString("hermitix.common.version", "?"),
            "base 里的键应可读");
        // 占位符已解析（无论环境是否设了 HERMITIX_HTTP_PORT，都不应残留 ${...}）
        String port = c.getString("hermitix.httpServer.port", "?");
        assertFalse(port.contains("${"), "占位符应已解析: " + port);
        assertFalse(port.isBlank(), "占位符应解析出非空值: " + port);
    }

    @Test
    @DisplayName("系统属性 -Dhermitix.* 覆盖打包内值")
    void systemPropertyOverridesPackaged() {
        System.setProperty("hermitix.httpServer.port", "9999");
        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(9999, c.getInt("hermitix.httpServer.port", -1),
            "系统属性应覆盖打包内的 11000");
    }

    @Test
    @DisplayName("运行目录外部覆盖文件：优先于系统属性，且嵌套被扁平化")
    void externalOverlayWinsAndFlattens() throws Exception {
        System.setProperty("hermitix.httpServer.port", "9999");       // 系统属性（较低）
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                port: 7777
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(7777, c.getInt("hermitix.httpServer.port", -1),
            "外部覆盖文件应高于系统属性，且嵌套已扁平化为点分键");
    }

    @Test
    @DisplayName("占位符：有默认值用默认；无默认且变量不存在 ⇒ 空串（不炸）")
    void placeholderDefaults() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                test:
                  withDefault: '${HERMITIX_TEST_MISSING_XYZ:fallback}'
                  noDefault: '${HERMITIX_TEST_MISSING_XYZ}'
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals("fallback", c.getString("hermitix.httpServer.test.withDefault", "?"),
            "缺省值应生效");
        assertEquals("", c.getString("hermitix.httpServer.test.noDefault", "?"),
            "无默认值且变量不存在 ⇒ 空串（C-2）");
    }

    @Test
    @DisplayName("getMap：按前缀重建子项（此前 flatten 后 getMap 恒返回空，配端口被静默忽略）")
    void getMapReturnsChildren() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              warServer:
                ports:
                  pay: 18101
                  settle: 18102
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        var ports = c.getMap("hermitix.warServer.ports");
        assertEquals(2, ports.size(), "应重建出两个子项，而非空表");
        assertEquals(18101, ((Number) ports.get("pay")).intValue());
        assertEquals(18102, ((Number) ports.get("settle")).intValue());
    }

    @Test
    @DisplayName("占位符自引用不死循环（env/属性值含自身的 ${..}）")
    void placeholderSelfReferenceDoesNotHang() throws Exception {
        System.setProperty("HERMITIX_TEST_SELF", "${HERMITIX_TEST_SELF}");
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                test:
                  self: '${HERMITIX_TEST_SELF}'
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(3), () -> {
            ConfigLoader c = new ConfigLoader("httpServer");
            String v = c.getString("hermitix.httpServer.test.self", "?");
            assertNotNull(v, "自引用占位符应放行而非卡死");
        }, "自引用占位符不应死循环挂起");
        System.clearProperty("HERMITIX_TEST_SELF");
    }

    @Test
    @DisplayName("取值容错：getInt 认字符串数字、非法串取默认；getString/get 行为")
    void gettersTolerance() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                test:
                  numStr: '42'
                  numInt: 7
                  badStr: 'abc'
                  flag: true
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(42, c.getInt("hermitix.httpServer.test.numStr", -1), "字符串数字应可解析");
        assertEquals(7, c.getInt("hermitix.httpServer.test.numInt", -1));
        assertEquals(-1, c.getInt("hermitix.httpServer.test.badStr", -1), "非法串取默认");
        assertEquals(-1, c.getInt("hermitix.httpServer.test.missing", -1), "缺失取默认");
        assertTrue(c.getBoolean("hermitix.httpServer.test.flag", false));
        assertEquals("42", c.getString("hermitix.httpServer.test.numStr", "?"), "非字符串转字符串");
        assertEquals("?", c.getString("hermitix.httpServer.test.missing", "?"));
        assertNull(c.get("hermitix.httpServer.test.missing", null));
        assertEquals("42", c.get("hermitix.httpServer.test.numStr", "?"));
    }

    @Test
    @DisplayName("外部覆盖多文档（---）：逐个并入")
    void overlayMultiDoc() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                a: 1
            ---
            hermitix:
              httpServer:
                b: 2
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(1, c.getInt("hermitix.httpServer.a", -1), "第一份文档应并入");
        assertEquals(2, c.getInt("hermitix.httpServer.b", -1), "第二份文档应并入");
    }

    @Test
    @DisplayName("空值键（YAML 无值）不导致崩溃，且同文件其它键仍生效")
    void nullValueKeyDoesNotCrash() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                notes:
                ok: 1
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");   // 不应抛 NPE
        assertEquals(1, c.getInt("hermitix.httpServer.ok", -1),
            "含空值键的文件仍应被正常加载（此前 flatten 遇 null 抛 NPE、整份覆盖被丢弃）");
        assertNull(c.get("hermitix.httpServer.notes", null), "空值键视为缺失");
    }

    @Test
    @DisplayName("占位符在列表元素中也被解析")
    void placeholderInsideList() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                hosts:
                  - '${HERMITIX_TEST_MISSING_XYZ:defHost}'
                  - 'static'
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        Object v = c.get("hermitix.httpServer.hosts", null);
        assertTrue(v instanceof java.util.List, "应为列表: " + v);
        java.util.List<?> list = (java.util.List<?>) v;
        assertEquals("defHost", list.get(0), "列表元素的占位符应被解析");
        assertEquals("static", list.get(1));
    }

    @Test
    @DisplayName("profile 覆盖 base 的嵌套键（确定性；此前按哈希序可能被 base 反覆盖）")
    void profileOverridesBaseNestedDeterministic() {
        // application.yaml 与 application-httpServer.yaml 都含 spring.config.activate.on-profile
        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals("httpServer", c.getString("spring.config.activate.on-profile", "?"),
            "profile 的嵌套键应确定性地覆盖 base");
    }

    @Test
    @DisplayName("非字符串 YAML 键（数字）不导致加载失败")
    void numericYamlKey() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                codes:
                  10001:
                    handler: h
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals("h", c.getString("hermitix.httpServer.codes.10001.handler", "?"),
            "数字键应被字符串化后保留（此前 CCE 使整份覆盖被丢弃）");
    }

    @Test
    @DisplayName("getBoolean 认 YAML 整数 1/0")
    void booleanFromInteger() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                switchOn: 1
                switchOff: 0
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertTrue(c.getBoolean("hermitix.httpServer.switchOn", false), "整数 1 应为真");
        assertFalse(c.getBoolean("hermitix.httpServer.switchOff", true), "整数 0 应为假");
    }

    @Test
    @DisplayName("取值类型矩阵：getInt/getString/getBoolean/getMap/get(List) 各类型")
    void getterTypeMatrix() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                intVal: 7
                strNum: '42'
                dbl: 3.5
                boolTrue: true
                boolOne: 1
                badStr: 'abc'
                list:
                  - a
                  - b
                map:
                  x: 1
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());
        ConfigLoader c = new ConfigLoader("httpServer");

        assertEquals(7, c.getInt("hermitix.httpServer.intVal", -1));
        assertEquals(42, c.getInt("hermitix.httpServer.strNum", -1), "字符串数字");
        assertEquals(3, c.getInt("hermitix.httpServer.dbl", -1), "浮点取整");
        assertEquals(-1, c.getInt("hermitix.httpServer.badStr", -1), "非数字取默认");

        assertEquals("7", c.getString("hermitix.httpServer.intVal", "?"), "非字符串转字符串");
        assertTrue(c.getBoolean("hermitix.httpServer.boolTrue", false));
        assertTrue(c.getBoolean("hermitix.httpServer.boolOne", false), "整数 1 为真");
        assertFalse(c.getBoolean("hermitix.httpServer.badStr", false), "非布尔串取默认");

        Object list = c.get("hermitix.httpServer.list", null);
        assertTrue(list instanceof java.util.List, "列表值应原样取出: " + list);
        assertEquals(1, ((Number) c.getMap("hermitix.httpServer.map").get("x")).intValue(), "getMap 子项");
    }

    @Test
    @DisplayName("深层嵌套扁平化：点分键可读，getMap 重建子项")
    void deepNestedFlatten() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              a:
                b:
                  c: 1
                  d: two
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(1, c.getInt("hermitix.a.b.c", -1));
        assertEquals("two", c.getString("hermitix.a.b.d", "?"));
        var m = c.getMap("hermitix.a.b");
        assertEquals(2, m.size(), "getMap 应重建两层嵌套下的子项: " + m);
        assertEquals(1, ((Number) m.get("c")).intValue());
    }

    @Test
    @DisplayName("宽松布尔解析：1/yes/on 为真，0/no/off 为假，容忍空白，未知取默认")
    void parseBoolForgiving() {
        assertTrue(ConfigLoader.parseBool("1", false));
        assertTrue(ConfigLoader.parseBool("yes", false));
        assertTrue(ConfigLoader.parseBool("ON", false));
        assertTrue(ConfigLoader.parseBool("  true ", false));
        assertFalse(ConfigLoader.parseBool("0", true));
        assertFalse(ConfigLoader.parseBool("no", true));
        assertFalse(ConfigLoader.parseBool("off", true));
        assertEquals(true, ConfigLoader.parseBool("maybe", true), "未知串取默认值");
        assertEquals(false, ConfigLoader.parseBool("maybe", false));
    }

    @Test
    @DisplayName("profile 为空/null：只加载 base，不 NPE")
    void nullProfileSkipsProfileLoad() {
        assertEquals(PlatformVersion.VALUE, new ConfigLoader(null).getString("hermitix.common.version", "?"),
            "profile 为 null 仍应加载 base");
        assertNotNull(new ConfigLoader(""), "空 profile 不应 NPE");
    }

    @Test
    @DisplayName("overlayPath：未设/空白系统属性 ⇒ 回退默认文件名")
    void overlayPathDefault() {
        assertEquals(Path.of("application-x.yaml"), ConfigLoader.overlayPath("application-x.yaml"),
            "未设属性用默认文件名");
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, "   ");
        assertEquals(Path.of("application-y.yaml"), ConfigLoader.overlayPath("application-y.yaml"),
            "空白属性也应回退默认文件名");
    }

    @Test
    @DisplayName("未闭合的占位符 ${ 不炸，原样保留")
    void unclosedPlaceholder() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, "hermitix:\n  httpServer:\n    broken: '${UNCLOSED'\n");
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals("${UNCLOSED", c.getString("hermitix.httpServer.broken", "?"),
            "无闭合 } 的占位符应原样保留（不死循环、不吞值）");
    }

    @Test
    @DisplayName("外部覆盖文件非法 YAML ⇒ 告警跳过，不拖垮进程（base 仍可读）")
    void malformedOverlaySkipped() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, "hermitix: [unclosed\n");   // 非法 YAML
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");   // 不应抛
        assertEquals(PlatformVersion.VALUE, c.getString("hermitix.common.version", "?"),
            "坏覆盖文件应被跳过，打包内 base 仍可读");
    }

    @Test
    @DisplayName("外部覆盖：非 Map 文档（如列表）被跳过，后续 Map 文档仍并入")
    void overlaySkipsNonMapDoc() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            - not
            - a
            - map
            ---
            hermitix:
              httpServer:
                fromMapDoc: 7
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertEquals(7, c.getInt("hermitix.httpServer.fromMapDoc", -1),
            "列表文档应被跳过、其后的 Map 文档仍并入");
    }

    @Test
    @DisplayName("占位符：列表内嵌套 Map 的值也被解析")
    void placeholderInMapInsideList() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                hosts:
                  - host: '${HERMITIX_TEST_MISSING_XYZ:defHost}'
                    port: 8080
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        Object v = c.get("hermitix.httpServer.hosts", null);
        assertTrue(v instanceof java.util.List, "应为列表: " + v);
        Object first = ((java.util.List<?>) v).get(0);
        assertTrue(first instanceof java.util.Map, "元素应为 Map: " + first);
        assertEquals("defHost", ((java.util.Map<?, ?>) first).get("host"), "Map 内占位符应被解析");
    }

    @Test
    @DisplayName("getBoolean 认带引号的字符串布尔（String 分支）")
    void booleanFromQuotedString() throws Exception {
        Path overlay = tmp.resolve("application-httpServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              httpServer:
                qTrue: "true"
                qOff: "off"
                qBad: "maybe"
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        ConfigLoader c = new ConfigLoader("httpServer");
        assertTrue(c.getBoolean("hermitix.httpServer.qTrue", false), "带引号 true 应为真");
        assertFalse(c.getBoolean("hermitix.httpServer.qOff", true), "带引号 off 应为假");
        assertEquals(true, c.getBoolean("hermitix.httpServer.qBad", true), "未知串取默认");
    }
}