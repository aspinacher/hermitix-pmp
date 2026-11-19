package com.bb_docs.hermitix.mock.server.extensions;

import com.fasterxml.jackson.databind.JsonNode;
import com.bb_docs.hermitix.mock.server.base.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * {@link ExtensionApiDescriptor} 的行为守卫——wire 契约（《02》§1）的可执行口径。
 *
 * <p>客户端（Go / Rust / OpenResty）只读这份 JSON 做事，所以这里守的不只是
 * 「字段有没有」，而是**契约的稳定性细节**：重载编号怎么给、byte[] 怎么表示、
 * 同一个 jar 两次拉取是否字节级一致。
 */
class ExtensionApiDescriptorTest {

    // ---- 夹具：覆盖重载、static、byte[]、void、基本类型、字符串 ----

    public static final class Tools {
        public String ping() {
            return "pong";
        }

        public String ping(String who) {          // 重载
            return "hi " + who;
        }

        public String ping(int times) {          // 又一个重载
            return "x".repeat(Math.max(0, times));
        }

        public byte[] rawEcho(byte[] in) {
            return in;
        }

        public void noop() {
        }

        public static long nowMs() {
            return 0L;
        }

        public boolean flag(boolean b) {
            return b;
        }

        public String typed(String s, Integer n, java.math.BigDecimal d, Object o,
                            java.util.List<String> list, java.util.Map<String, Integer> map,
                            java.util.Optional<String> opt) {
            return s;
        }

        private String hidden() {
            return "no";
        }
    }

    private static Map<String, ExtensionScanner.ExtensionApi> scan(Class<?> type) throws IOException {
        Path dir = Files.createTempDirectory("apidesc");
        Path jar = dir.resolve(type.getSimpleName() + ".jar");
        String entry = type.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(type));
            out.closeEntry();
        }
        try (var zf = new java.util.zip.ZipFile(jar.toFile())) {
            var e = zf.entries().nextElement();
            try (var in = zf.getInputStream(e)) {
                ExtensionScanner.ExtensionApi api =
                    ExtensionScanner.scan(in.readAllBytes(), e.getName());
                assertNotNull(api);
                return Map.of(api.wireName(), api);
            }
        } finally {
            Files.deleteIfExists(jar);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    @DisplayName("单方法保持原名；重载按 _2/_3 编号（契约 §1.1）")
    void overloadNumbering() throws IOException {
        var doc = ExtensionApiDescriptor.describe(scan(Tools.class));
        var svc = doc.services().get(0);
        var names = svc.methods().stream().map(ExtensionApiDescriptor.Method::name).toList();

        assertTrue(names.contains("ping"), "第一个重载保持原名");
        assertTrue(names.contains("ping_2"), "第二个加 _2");
        assertTrue(names.contains("ping_3"), "第三个加 _3");
        assertFalse(names.contains("ping_1"), "不该出现 _1——原名单字符优先保留");
        assertEquals(0, names.stream().filter("hidden"::equals).count(), "private 不暴露");
    }

    /** 与 {@link #Tools} 同方法集、同签名，**只是书写顺序不同**（重构挪位置最常见的形态）。 */
    public static final class ToolsReordered {
        public String ping(int times) {          // 原来是第三个，现在第一个
            return "x".repeat(Math.max(0, times));
        }

        public String ping(String who) {         // 原来是第二个
            return "hi " + who;
        }

        public String ping() {                   // 原来是第一个
            return "pong";
        }
    }

    @Test
    @DisplayName("重载编号按描述符而非书写顺序——换顺序不改变 wire 名")
    void overloadNumberingSurvivesSourceReordering() throws IOException {
        var a = ExtensionApiDescriptor.describe(scan(Tools.class)).services().get(0);
        var b = ExtensionApiDescriptor.describe(scan(ToolsReordered.class)).services().get(0);

        // 三份签名 [(）String, (int)String, (String)String] 按描述符升序 ⇒
        // ()  < (I)  < (Ljava/lang/String;)  ⇒ 原名单给 () 那个，_2 给 (int)，_3 给 (String)
        var namesA = a.methods().stream()
            .filter(m -> m.name().startsWith("ping")).map(ExtensionApiDescriptor.Method::name).toList();
        var namesB = b.methods().stream()
            .filter(m -> m.name().startsWith("ping")).map(ExtensionApiDescriptor.Method::name).toList();

        assertEquals(namesA, namesB,
            "书写顺序不该影响编号——否则前端缓存的方法名在重构后全部错位");

        // **真正的断言**：编号绑定的必须是「按描述符排序后位置固定」的那个重载，
        // 而不是「class 里碰巧第几个」。名字集合恒等，光比集合咬不住。
        // Tools 里 ping() 写在第一位、ToolsReordered 里写在最后一位；
        // 按描述符升序 () < (I) < (Ljava/lang/String;)，两者都该是：
        //   ping    = 无参      → 无 argSchemas、返回 string
        //   ping_2  = (int)     → argSchemas==[integer]
        //   ping_3  = (String)  → argSchemas==[string]
        for (var svc : java.util.List.of(a, b)) {
            assertEquals(0, svc.methods().stream()
                    .filter(m -> m.name().equals("ping")).findFirst().orElseThrow()
                    .forms().get(0).argSchemas().size(),
                "原名单必须始终是那个无参重载");
            assertEquals(java.util.List.of("integer"), svc.methods().stream()
                    .filter(m -> m.name().equals("ping_2")).findFirst().orElseThrow()
                    .forms().get(0).argSchemas(),
                "_2 必须始终是 (int) 那个重载——不按描述符排序就会串");
            assertEquals(java.util.List.of("string"), svc.methods().stream()
                    .filter(m -> m.name().equals("ping_3")).findFirst().orElseThrow()
                    .forms().get(0).argSchemas(),
                "_3 必须始终是 (String) 那个重载——不按描述符排序就会串");
        }
    }

    @Test
    @DisplayName("同一 jar 两次拉取字节级一致（前端本地快照比对依赖这条）")
    void describeIsDeterministic() throws IOException {
        var a = ExtensionApiDescriptor.describeAsJson(scan(Tools.class));
        var b = ExtensionApiDescriptor.describeAsJson(scan(Tools.class));
        assertEquals(a, b);
    }

    @Test
    @DisplayName("byte[] 保留描述符写法 [B——base64 的依据")
    void byteArrayKeepsDescriptor() throws IOException {
        var svc = ExtensionApiDescriptor.describe(scan(Tools.class)).services().get(0);
        var raw = svc.methods().stream()
            .filter(m -> m.name().equals("rawEcho")).findFirst().orElseThrow();

        assertEquals("[B", raw.forms().get(0).argSchemas().get(0),
            "参数 byte[] ⇒ \"[B\"");
        assertEquals("[B", raw.forms().get(0).returnSchema(),
            "返回 byte[] ⇒ \"[B\"");
    }

    @Test
    @DisplayName("基本类型映射与 void 处理（§4 命名映射表）")
    void primitiveMapping() throws IOException {
        var svc = ExtensionApiDescriptor.describe(scan(Tools.class)).services().get(0);

        var noop = svc.methods().stream().filter(m -> m.name().equals("noop")).findFirst().orElseThrow();
        assertEquals("void", noop.forms().get(0).returnSchema());

        var flag = svc.methods().stream().filter(m -> m.name().equals("flag")).findFirst().orElseThrow();
        assertEquals("boolean", flag.forms().get(0).returnSchema());
        assertEquals("boolean", flag.forms().get(0).argSchemas().get(0));

        var now = svc.methods().stream().filter(m -> m.name().equals("nowMs")).findFirst().orElseThrow();
        assertEquals("long", now.forms().get(0).returnSchema());
    }

    @Test
    @DisplayName("常用 JDK 类型给短名；业务类型给点分类名（非 Java 客户端也要看得懂）")
    void objectTypeNaming() throws IOException {
        var svc = ExtensionApiDescriptor.describe(scan(Tools.class)).services().get(0);
        var typed = svc.methods().stream()
            .filter(m -> m.name().equals("typed")).findFirst().orElseThrow();
        var schemas = typed.forms().get(0).argSchemas();

        assertEquals("string", schemas.get(0), "String ⇒ string");
        assertEquals("integer", schemas.get(1), "Integer ⇒ integer");
        assertEquals("decimal", schemas.get(2), "BigDecimal ⇒ decimal");
        assertEquals("object", schemas.get(3), "Object ⇒ object");
        assertEquals("java.util.List", schemas.get(4), "泛型集合 ⇒ 点分类名");
        assertEquals("java.util.Map", schemas.get(5));
        assertEquals("java.util.Optional", schemas.get(6));
        // $ 不上 wire：内部类按契约用 . 分隔（本类在床罩里叫 ...Test$Tools）
        assertEquals("string", typed.forms().get(0).returnSchema());
    }

    @Test
    @DisplayName("JSON 形状符合契约：version + services[].methods[].forms[]")
    void jsonShapeMatchesContract() throws IOException {
        JsonNode root = Json.MAPPER.readTree(
            ExtensionApiDescriptor.describeAsJson(scan(Tools.class)));

        assertEquals("1", root.get("version").asText());
        assertTrue(root.get("services").isArray());

        JsonNode svc = root.get("services").get(0);
        assertNotNull(svc.get("name"), "服务名 = 点分类名");
        assertTrue(svc.get("name").asText().endsWith("Tools"));

        // 方法名按字典序输出，第一个不是 ping——按名字定位，别按下标想当然
        JsonNode ping = null;
        for (JsonNode m : svc.get("methods")) {
            if (m.get("name").asText().equals("ping")) {
                ping = m;
                break;
            }
        }
        assertNotNull(ping, "应能找到 ping");
        assertTrue(ping.get("forms").isArray(), "每个方法带 forms");
        JsonNode form = ping.get("forms").get(0);
        assertTrue(form.get("argSchemas").isArray());
        assertEquals("string", form.get("returnSchema").asText());

        // 顺序即契约：methods 数组顺序必须稳定（前端按索引缓存）
        String first = svc.get("methods").get(0).get("name").asText();
        String second = svc.get("methods").get(1).get("name").asText();
        assertTrue(first.compareTo(second) <= 0, "方法名按字典序输出");
    }

    @Test
    @DisplayName("类名排序：多服务时输出确定")
    void servicesAreSorted() throws IOException {
        var disc = scan(Tools.class);
        // 手工再加一个「字典序更大」的假服务，验证排序真的发生
        var bigger = new ExtensionScanner.ExtensionApi("zzz.Fake", "zzz/Fake",
            java.util.List.of(new ExtensionScanner.MethodInfo("m", "()V", false)));
        var doc = ExtensionApiDescriptor.describe(
            java.util.Map.of("zzz.Fake", bigger, "aaa.Real", disc.values().iterator().next()));

        assertEquals("aaa.Real", doc.services().get(0).name(), "靠前的类先出");
        assertEquals("zzz.Fake", doc.services().get(1).name());
    }
}