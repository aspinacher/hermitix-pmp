package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * {@link ExtensionDispatcher} 的行为守卫——wire 契约（《02》§1.1）的可执行口径。
 *
 * <p>这一层不碰网络，所以每条都能直接构造 discovery 来验；Netty 那层
 * （状态码/写回）由 {@code ExtensionHttpHandlerTest} 另行覆盖。
 */
class ExtensionDispatcherTest {

    public static final class Tools {
        public String ping() {
            return "pong";
        }

        public String ping(String who) {
            return "hi " + who;
        }

        public double balance(String accountNo) {
            return 1.0;
        }

        public byte[] rawEcho(byte[] in) {
            return in;
        }

        private String hidden() {
            return "no";
        }
    }

    private static Map<String, ExtensionScanner.ExtensionApi> discovery() throws IOException {
        Path dir = Files.createTempDirectory("disp");
        Path jar = dir.resolve("t.jar");
        String entry = Tools.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(Tools.class));
            out.closeEntry();
        }
        try (var zf = new java.util.zip.ZipFile(jar.toFile())) {
            var e = zf.entries().nextElement();
            try (var in = zf.getInputStream(e)) {
                var api = ExtensionScanner.scan(in.readAllBytes(), e.getName());
                assertNotNull(api);
                return Map.of(api.wireName(), api);
            }
        } finally {
            Files.deleteIfExists(jar);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    @DisplayName("正常分发：服务 + 方法 + args 全部命中")
    void dispatchesHappyPath() throws IOException {
        var d = discovery();
        String svc = Tools.class.getName();

        var plan = ExtensionDispatcher.dispatch(d, svc, "ping",
            "{\"args\":[]}");
        assertEquals("ping", plan.method());
        assertTrue(plan.args().isEmpty(), "无参方法：args 空");
    }

    @Test
    @DisplayName("args 按位置绑定，个数不符即拒绝（上层映射 400）")
    void bindsPositionalArgs() throws IOException {
        var d = discovery();
        String svc = Tools.class.getName();

        var ok = ExtensionDispatcher.dispatch(d, svc, "balance",
            "{\"args\":[\"622200001\"]}");
        assertEquals(List.of("622200001"), ok.args(), "位置绑定：第一个位置参数");

        var e = assertThrows(IllegalArgumentException.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "balance", "{\"args\":[]}"));
        assertTrue(e.getMessage().contains("参数个数"), "个数不符要说清期望几个");
    }

    @Test
    @DisplayName("重载按 wire 名寻址：ping 无参 / ping_2 收一个 String")
    void resolvesOverloadsByWireName() throws IOException {
        var d = discovery();
        String svc = Tools.class.getName();

        var first = ExtensionDispatcher.dispatch(d, svc, "ping", "{\"args\":[]}");
        assertEquals(0, first.args().size());

        var second = ExtensionDispatcher.dispatch(d, svc, "ping_2", "{\"args\":[\"bob\"]}");
        assertEquals(List.of("bob"), second.args());

        assertThrows(ExtensionDispatcher.UnknownMethod.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "ping_3", "{\"args\":[]}"),
            "只有两个重载，_3 不存在");
    }

    @Test
    @DisplayName("未知服务/未知方法分别抛可辨别的异常（上层映射 404）")
    void unknownServiceAndMethodAreDistinct() throws IOException {
        var d = discovery();

        var svcErr = assertThrows(ExtensionDispatcher.UnknownService.class,
            () -> ExtensionDispatcher.dispatch(d, "com.nope.Nothing", "ping", "{\"args\":[]}"));
        assertTrue(svcErr.getMessage().contains("未知服务"));

        var mErr = assertThrows(ExtensionDispatcher.UnknownMethod.class,
            () -> ExtensionDispatcher.dispatch(d, Tools.class.getName(), "nope", "{\"args\":[]}"));
        assertTrue(mErr.getMessage().contains("没有方法"));
    }

    @Test
    @DisplayName("坏 JSON / args 不是数组 / 缺 body 都归为 IllegalArgumentException")
    void malformedBodyRejected() throws IOException {
        var d = discovery();
        String svc = Tools.class.getName();

        assertThrows(IllegalArgumentException.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "ping", "not-json"), "坏 JSON");
        assertThrows(IllegalArgumentException.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "ping", "{\"args\":{}}"), "args 必须是数组");
        assertThrows(IllegalArgumentException.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "balance", null), "有参方法不能缺 body");
        assertThrows(IllegalArgumentException.class,
            () -> ExtensionDispatcher.dispatch(d, svc, "balance", "  "), "空白 body 同理");
    }

    @Test
    @DisplayName("byte[] 方法的实参原样透传——base64 解码由调用方按 [B 契约做")
    void byteArrayArgsPassThrough() throws IOException {
        var d = discovery();
        String svc = Tools.class.getName();

        var plan = ExtensionDispatcher.dispatch(d, svc, "rawEcho", "{\"args\":[\"aGk=\"]}");
        assertEquals(List.of("aGk="), plan.args(),
            "分发层不认识 [B——base64 => byte[] 是调用方（反射适配）的职责");
    }

    @Test
    @DisplayName("错误结构符合契约：type + message，且不夹带堆栈")
    void errorJsonShape() throws Exception {
        String json = ExtensionDispatcher.errorJson("java.lang.IllegalArgument", "账号不能为空");
        var node = Json.MAPPER.readTree(json);

        assertEquals("java.lang.IllegalArgument", node.get("error").get("type").asText());
        assertEquals("账号不能为空", node.get("error").get("message").asText());
        assertFalse(json.contains("at com."), "不得外泄堆栈");
        assertNull(Json.MAPPER.readTree(json).get("error").get("stackTrace"));
    }

    @Test
    @DisplayName("errorJson 的 null message 归为空串（不出现 JSON null 歧义）")
    void errorJsonToleratesNullMessage() throws Exception {
        var node = Json.MAPPER.readTree(ExtensionDispatcher.errorJson("T", null));
        assertEquals("", node.get("error").get("message").asText());
    }

    @Test
    @DisplayName("/__api 响应体与 ExtensionApiDescriptor 一致（同一条分发路径的产物）")
    void apiDocMatchesDescriptor() throws Exception {
        var d = discovery();
        assertEquals(ExtensionApiDescriptor.describeAsJson(d),
            ExtensionDispatcher.apiDocJson(d), "两处必须同源，不能各写一份");
    }
}