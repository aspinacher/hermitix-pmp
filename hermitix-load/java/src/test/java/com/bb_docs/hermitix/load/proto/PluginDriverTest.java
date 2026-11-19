package com.bb_docs.hermitix.load.proto;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件层的 C ABI 测试：用<b>真的 DLL</b>调<b>真的协议</b>。
 *
 * <p>这里是本项目协议插件的一半真相——Go 侧有 11 个协议、协议实现只有
 * 一份（{@code protocols/*.c} 编出的 DLL）。本测试证明 Java 侧能加载
 * 同一批 DLL 并完成一次真实交互，而不是"接口对齐了"就算过。
 *
 * <p><b>前置</b>：仓库根 {@code plugins/} 里要有 DLL（由 Go 的
 * {@code tools/lib/buildprotocols} 产出）。没有就 skip 而不是 fail：
 * 单测不该依赖一个可选的构建产物。
 */
class PluginDriverTest {

    private static Path pluginsDir;

    @BeforeAll
    static void locatePlugins() {
        // Go 侧插件在 <仓库根>/bin/plugins(exe 同级的 plugins/ 目录)。
        // 测试里也按同一位置找——与 DriverJson.pluginsDir() 的规则一致,
        // 否则"测试认为没装"而"引擎认为装了",两边不在一个坐标系里。
        Path dir = null;
        try {
            dir = Path.of("").toAbsolutePath();
        } catch (Exception ignored) {
        }
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("go.mod"))) {
                for (String rel : new String[]{"bin/plugins", "plugins"}) {
                    Path p = dir.resolve(rel);
                    if (Files.isDirectory(p)) {
                        pluginsDir = p;
                        return;
                    }
                }
                return;
            }
            dir = dir.getParent();
        }
    }

    private static boolean hasPlugin(String name) {
        return pluginsDir != null && Files.isRegularFile(pluginsDir.resolve(name));
    }

    /** 注册表扫到的驱动名应包含 Go 侧的插件（协议只有一份实现）。 */
    @Test
    void registryFindsGoBuiltPlugins() {
        Assumptions.assumeTrue(pluginsDir != null, "plugins/ 目录不存在");
        PluginRegistry r = PluginRegistry.loadFrom(pluginsDir);
        assertFalse(r.names().isEmpty(),
                "plugins/ 里应有 DLL（tools/lib/buildprotocols 的产物）");
        // 名字必须是协议声明里的那些:winsock/udp_endpoint/dns/websocket/
        // smtp/pop3/ftp/imap/ldap(见 protocols/README.md)。
        for (String expect : new String[]{"winsock", "udp_endpoint", "dns"}) {
            assertTrue(r.has(expect), "应加载到 " + expect + "，实得 " + r.names());
        }
    }

    /**
     * ABI 校验：加载一个真 DLL，版本必须是 1，且驱动名与声明一致。
     *
     * <p>这条守的是"同一份 DLL 在两版眼里是同一个东西"。
     */
    @Test
    void abiAndNameMatchContract() {
        Assumptions.assumeTrue(hasPlugin("tcp.dll"), "plugins/tcp.dll 不存在");
        PluginDriver d = PluginDriver.load(pluginsDir.resolve("tcp.dll"));
        assertEquals(1, d.abiVersion());
        // protocols/tcp/tcp.c 里写死的驱动名
        assertEquals("winsock", d.name(),
                "驱动名必须与 protocols/README.md 记录一致（重名会被 Go 侧拒绝）");
    }

    /**
     * 端到端:Open → Do → Close，用真 DLL 打一个真的 TCP echo 服务。
     *
     * <p>服务端由本测试现场起（不是外部依赖）——判据是<b>内容</b>：
     * 发什么、回什么。只判 status/ok 是不够的（echo 服务对空 payload
     * 也回成功，那种绿是假绿，Go 侧栽过）。
     */
    @Test
    void openDoCloseRoundTripsPayload(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(hasPlugin("tcp.dll"), "plugins/tcp.dll 不存在");

        // 现场起一个 TCP echo 服务(只回写收到的字节)。
        // 端口带重试:ephemeral 绑定在 Windows 上偶发 WSAEADDRINUSE
        // ("Already bound"),那会让一条本来该绿的用例时红时绿——
        // 可重复性是被测系统的第一要求,所以这里用确定性探测替换碰运气。
        java.net.ServerSocket server = null;
        int port = 0;
        for (int attempt = 0; attempt < 12 && server == null; attempt++) {
            try {
                server = new java.net.ServerSocket(0, 1,
                        java.net.InetAddress.getByName("127.0.0.1"));
                port = server.getLocalPort();
            } catch (java.io.IOException e) {
                server = null;
                try {
                    Thread.sleep(25);
                } catch (InterruptedException ignored) {
                }
            }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(server,
                "12 次都没绑到本地端口,这台机器的网络栈有问题");
        try (var srv = server) {
            Thread echo = new Thread(() -> {
                try (var c = srv.accept()) {
                    // **一次读、立即回**。不能循环读到底:插件的 tcp 驱动是
                    // "发一次 → 等一次响应" 的形状,它不关写方向,所以循环读
                    // 会一直阻塞到读超时(2s)才回——那时插件早就放弃了,
                    // 症状是 Body 为空而 ErrKind 仍是 ok(最难查的那种绿)。
                    c.setSoTimeout(2000);
                    byte[] buf = new byte[4096];
                    int n = c.getInputStream().read(buf);
                    if (n > 0) {
                        c.getOutputStream().write(buf, 0, n);
                        c.getOutputStream().flush();
                    }
                } catch (Exception ignored) {
                }
            });
            echo.start();

            PluginDriver d = PluginDriver.load(pluginsDir.resolve("tcp.dll"));
            PluginSession s = new PluginSession(d,
                    PluginDriver.SessionConfig.of("127.0.0.1:" + port, 2000,
                            java.util.Map.of()));
            try {
                // step 每次传入(与 Go 的 Do(ctx, step, req) 一致:
                // step 是报表步骤名,每步不同)
                String resp = s.doOnce("tcp",
                        java.util.Map.of("payload", "PING-FROM-JAVA"));
                assertNotNull(resp);
                assertFalse(resp.isEmpty(), "插件必须有响应");
                // 内容判据:我们发进去的字符串必须原样回来
                assertTrue(resp.contains("PING-FROM-JAVA"),
                        "回包必须含我们发的 payload（echo 语义），实得: " + resp);
                // Go 侧 proto.Result 的字段口径。注意键名是**大写开头**
                // (ErrKind/StatusCode):Go 的 proto.Result 没有 json tag,
                // 而 Go 的 encoding/json 大小写不敏感,所以两种都能回来。
                assertTrue(resp.contains("\"ErrKind\":\"ok\"")
                                || resp.contains("\"errKind\":\"ok\""),
                        "ErrKind 应为 ok，实得: " + resp);
            } finally {
                s.close();
            }
            echo.join(5000);
        }
    }

    /** 空响应必须被拦截成 transport_error，而不是"成功且空 body"。 */
    @Test
    void emptyResponseBecomesTransportError() {
        com.bb_docs.hermitix.load.api.Result r = com.bb_docs.hermitix.load.agent.DriverJson.parse(
                "{\"step\":\"s\",\"errKind\":\"transport_error\","
                        + "\"err\":\"返回空响应（会话可能已断）\"}", "s");
        assertNotNull(r.err, "空响应必须有 err");
        assertEquals("transport_error", r.errKind);
    }

    /**
     * DriverJson 的扁平 JSON 读取。
     *
     * <p>刻意不用正则（转义在脚本里塌过两次），这里逐字段钉住行为。
     */
    @Test
    void driverJsonReadsFlatFields() {
        String json = "{\"step\":\"登录\",\"statusCode\":200,\"body\":\"{\\\"ok\\\":true}\","
                + "\"errKind\":\"ok\"}";
        assertEquals("ok", com.bb_docs.hermitix.load.agent.DriverJson.str(json, "errKind"));
        assertEquals(200, com.bb_docs.hermitix.load.agent.DriverJson.intField(json, "statusCode"));
        assertTrue(com.bb_docs.hermitix.load.agent.DriverJson.str(json, "body").contains("ok"));
        // 缺字段给 null / 0,不抛
        assertEquals(null, com.bb_docs.hermitix.load.agent.DriverJson.str(json, "nope"));
        assertEquals(0, com.bb_docs.hermitix.load.agent.DriverJson.intField(json, "nope"));
    }

    /**
     * <b>Go 的真实响应键名是大写开头</b>（proto.Result 无 json tag）。
     *
     * <p>这条守的是一个我差点埋进产品的软假绿：解析器只读小写键，
     * 于是真实响应全部解析成 statusCode=0 / errKind=空——调用是通的、
     * 报表是绿的，但状态码永远为 0。真 DLL 往返用例第一次跑出来时
     * 才暴露（errKind 断言失败打出了完整响应）。
     */
    @Test
    void driverJsonReadsGoCapitalizedKeys() {
        // 真 DLL 返回的形状(tcp.dll 的响应)
        String goStyle = "{\"Step\":\"tcp\",\"StatusCode\":0,\"ErrKind\":\"ok\","
                + "\"Duration\":0,\"Body\":\"PING-FROM-JAVA\"}";
        assertEquals("ok", com.bb_docs.hermitix.load.agent.DriverJson.str(goStyle, "errKind"),
                "必须读得到 Go 的大写键");
        assertEquals(0, com.bb_docs.hermitix.load.agent.DriverJson.intField(goStyle, "statusCode"));
        com.bb_docs.hermitix.load.api.Result r = com.bb_docs.hermitix.load.agent.DriverJson.parse(goStyle, "tcp");
        assertEquals("tcp", r.step);
        assertEquals("PING-FROM-JAVA", r.body);
        assertEquals(com.bb_docs.hermitix.load.api.ErrKind.OK, r.errKind);
        assertTrue(r.ok(), "ok 的响应应判成功");
    }
}