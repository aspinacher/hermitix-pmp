package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Redis 输出端（docs/31 #26、docs/32 MDU-13）：起一个**内存假 Redis**（单线程
 * ServerSocket + 立即回 +OK）验真实 RESP 交互——命令拼装、编码、应答解析全走
 * 网络路径。假实例比嵌着真 Redis 轻，比不测强（连外部实例不可移植）。
 */
class RedisSinkTest {

    /** 记录收到的命令并回 +OK 的最小假服务。 */
    private record FakeRedis(ServerSocket server, List<String> received,
                             Thread thread) implements AutoCloseable {
        static FakeRedis start() throws IOException {
            ServerSocket server = new ServerSocket(0);
            List<String> received = new CopyOnWriteArrayList<>();
            Thread t = new Thread(() -> {
                try (Socket s = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(
                            s.getInputStream(), StandardCharsets.UTF_8));
                    OutputStreamWriter out = new OutputStreamWriter(
                            s.getOutputStream(), StandardCharsets.UTF_8);
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (line.startsWith("*")) {
                            int n = Integer.parseInt(line.substring(1));
                            StringBuilder cmd = new StringBuilder();
                            for (int i = 0; i < n; i++) {
                                in.readLine();               // $len
                                String arg = in.readLine();
                                if (i > 0) {
                                    cmd.append(' ');
                                }
                                cmd.append(arg);
                            }
                            received.add(cmd.toString());
                        }
                        out.write("+OK\r\n");
                        out.flush();
                    }
                } catch (IOException ignored) {
                    // 客户端断开即线程结束
                }
            });
            t.setDaemon(true);
            t.start();
            return new FakeRedis(server, received, t);
        }

        int port() {
            return server.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            server.close();
            thread.interrupt();
        }
    }

    private static Path writeWorkspace(Path dir, String scriptBody, int port) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);
        Path script = dir.resolve("r.groovy");
        Files.writeString(script, scriptBody.replace("${PORT}", String.valueOf(port)),
                StandardCharsets.UTF_8);
        return script;
    }

    private static int run(Path script, Path dir) {
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                        LocalDateTime.now(), script.toString(), null,
                        config.defaultEncoding()));
        return 0;
    }

    /** hash 模式：每行一条 HSET，键 = 前缀:行号，字段名为脚本声明名。 */
    @Test
    void hashModeSendsHsetPerField(@TempDir Path dir) throws Exception {
        try (FakeRedis redis = FakeRedis.start()) {
            Path script = writeWorkspace(dir, """
                    dataset("客户") {
                        rows 2
                        field "custNo", type: "seq", prefix: "C", width: 4
                        field "城市", type: "const", value: "北京"
                        output "r", sink: "redis", host: "localhost", port: ${PORT}
                    }
                    """, redis.port());
            run(script, dir);

            List<String> cmds = redis.received();
            assertEquals(4, cmds.size(), "2 行 × 2 字段 = 4 条 HSET：" + cmds);
            assertTrue(cmds.get(0).startsWith("HSET 客户:0 custNo C0001"), cmds.get(0));
            assertTrue(cmds.get(2).startsWith("HSET 客户:1 custNo C0002"), cmds.get(2));
        }
    }

    /** list 模式：每行一条 LPUSH，值为 JSON。 */
    @Test
    void listModeSendsJsonLpush(@TempDir Path dir) throws Exception {
        try (FakeRedis redis = FakeRedis.start()) {
            Path script = writeWorkspace(dir, """
                    dataset("客户") {
                        rows 2
                        field "custNo", type: "seq", prefix: "C", width: 4
                        output "r", sink: "redis", host: "localhost", port: ${PORT}, mode: "list"
                    }
                    """, redis.port());
            run(script, dir);

            List<String> cmds = redis.received();
            assertEquals(2, cmds.size(), "2 行 = 2 条 LPUSH：" + cmds);
            assertTrue(cmds.get(0).startsWith("LPUSH 客户 "), cmds.get(0));
            assertTrue(cmds.get(0).contains("\"custNo\": \"C0001\""), "值应为 JSON：" + cmds.get(0));
        }
    }

    /** 中文键值经 UTF-8 完整送达（假服务按 UTF-8 解码，含中文的字段名应原样）。 */
    @Test
    void chineseFieldNamesSurviveResp(@TempDir Path dir) throws Exception {
        try (FakeRedis redis = FakeRedis.start()) {
            Path script = writeWorkspace(dir, """
                    dataset("客户") {
                        rows 1
                        field "姓名", type: "const", value: "张三"
                        output "r", sink: "redis", host: "localhost", port: ${PORT}
                    }
                    """, redis.port());
            run(script, dir);

            List<String> cmds = redis.received();
            assertEquals(1, cmds.size());
            assertTrue(cmds.get(0).contains("HSET 客户:0 姓名 张三"), "中文应原样送达：" + cmds.get(0));
        }
    }

    /** 连不上（端口未监听）：中文报错点名地址，不是裸 IOException。 */
    @Test
    void unreachableGivesChineseError(@TempDir Path dir) throws Exception {
        java.net.ServerSocket probe = new java.net.ServerSocket(0);
        int deadPort = probe.getLocalPort();
        probe.close();
        Path script = writeWorkspace(dir, """
                dataset("客户") {
                    rows 1
                    field "a", type: "const", value: "x"
                    output "r", sink: "redis", host: "localhost", port: ${PORT}
                }
                """, deadPort);

        RuntimeException e = assertThrows(RuntimeException.class, () -> run(script, dir));
        assertTrue(String.valueOf(e.getMessage()).contains("Redis"),
                "报错应点名 Redis：" + e.getMessage());
    }
}
