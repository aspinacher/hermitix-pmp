package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 产物回传（见 docs/30 §8）：控制节点不共享文件系统时，把远端产物拉回本地。
 *
 * <p>这一层**安全上最关键**：artifacts 端点能读文件，若不白名单就是远程任意文件读取。
 * 所以这里既验「该给的能拿到」，也验「不该给的一律不给」。
 */
class ArtifactFetchTest {

    private static final String SCRIPT = """
            dataset("订单") {
                rows 4
                field "orderNo", type: "seq", prefix: "OD", width: 4
                output "csv", sink: "csv", path: "{entity}.csv", header: true
            }
            """;

    private ExecNodeServer node;

    @AfterEach
    void stopNode() {
        if (node != null) {
            node.stop();
        }
    }

    private void startNode() throws Exception {
        GeneratorRegistry generators = new GeneratorRegistry();
        generators.register(new SeqGenerator());
        generators.register(new DecimalGenerator());
        SinkRegistry sinks = new SinkRegistry();
        sinks.register("csv", CsvSink::new);
        node = new ExecNodeServer(0, new LocalExecutor(generators, sinks));
        node.start();
    }

    private ScriptDef script(Path dir) throws Exception {
        Path file = dir.resolve("t.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);
        return WorkspaceConfig.load(dir).apply(new ScriptLoader().load(file));
    }

    private Task task(ScriptDef def, Path target) {
        OutputDef output = def.entities().get(0).outputs().get(0);
        return new Task(def, "订单", 0, 4, 7L, Map.of(), output, target);
    }

    /** 执行节点写过的产物能原样取回（字节级）。 */
    @Test
    void fetchesArtifactTheNodeWrote(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        Path target = dir.resolve("a.csv");
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        assertTrue(http.execute(task(def, target)).ok());

        byte[] fetched = http.fetch(target.toString());
        assertNotNull(fetched, "执行节点写过的产物应能取回");
        assertArrayEquals(Files.readAllBytes(target), fetched, "取回内容应与本节点写出的一致");
    }

    /** **没写过的路径一律拒绝**——否则这个端点就是远程任意文件读取。 */
    @Test
    void refusesPathsItNeverWrote(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        // 先让它写一个真产物，确保服务是活的
        assertTrue(new HttpExecutor("http://localhost:" + node.port())
                .execute(task(def, dir.resolve("ok.csv"))).ok());

        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        // 工作区外的一个敏感路径（存在与否都无所谓，白名单先拦）
        Path secret = dir.getParent().resolve("hg_secret_probe.txt");
        assertNull(http.fetch(secret.toString()), "未登记过的路径不得读取");

        // 参数缺失也应被拒（400）
        assertNull(http.fetch(""), "空 file 参数不得读取");
    }

    /** 拉回来的内容可直接落盘 → 控制节点的既有能力（verify/pack）立即恢复。 */
    @Test
    void fetchedBytesLetControllerRebuildLocalView(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        Path remoteTarget = dir.resolve("remote_only.csv");
        // 先让执行节点写，再把「控制节点本地那份」删掉，模拟不共享文件系统
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        assertTrue(http.execute(task(def, remoteTarget)).ok());
        Path controllerView = dir.resolve("controller").resolve("remote_only.csv");
        Files.createDirectories(controllerView.getParent());
        assertTrue(Files.isRegularFile(remoteTarget), "前置：产物在执行节点上");

        byte[] fetched = http.fetch(remoteTarget.toString());
        assertNotNull(fetched);
        Files.write(controllerView, fetched);
        assertArrayEquals(Files.readAllBytes(remoteTarget), Files.readAllBytes(controllerView),
                "拉回并落盘后，控制节点本地视图应与远端逐字节一致");
    }

    /** 节点根本没这文件（被清掉）：返回 null 而不炸，让调用方决定怎么办。 */
    @Test
    void missingArtifactReturnsNullRatherThanThrowing(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        Path target = dir.resolve("gone.csv");
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        assertTrue(http.execute(task(def, target)).ok());

        Files.delete(target);   // 产物被清掉
        assertNull(http.fetch(target.toString()), "文件不在时应返回 null，不抛异常");
    }

    /** 服务端对未登记路径返回 404（黑名单真的生效，不是客户端自己放弃）。 */
    @Test
    void nodeAnswers404ForUnknownPath(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        assertTrue(new HttpExecutor("http://localhost:" + node.port())
                .execute(task(def, dir.resolve("x.csv"))).ok());

        var client = java.net.http.HttpClient.newHttpClient();
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                        "http://localhost:" + node.port() + "/api/artifacts?file="
                                + java.net.URLEncoder.encode("/etc/passwd", StandardCharsets.UTF_8)))
                .GET().build();
        var response = client.send(request,
                java.net.http.HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(404, response.statusCode(), "未登记路径必须 404：" + response.body());
        assertTrue(response.body().contains("拒绝读取"), response.body());
    }

    /**
     * fetcher 返回空时，manifest 必须**明确报错**而不是写个假校验和。
     *
     * <p>这条守的是「远端也拿不到」的兜底路径：此时再沉默就等于把
     * {@code bytes: -1} 和一个来路不明的 sha256 写进清单，而 {@code verify}
     * 会被它骗过。真实故障（节点掉线、产物被清）就该响亮失败。
     *
     * <p>至于「远端能拉到」的happy path，已由 {@link ArtifactFetchTest#fetchesArtifactTheNodeWrote}
     * 与 {@code ManifestTest.fetcherLetsManifestRecordRealHashOfRemoteBytes} 覆盖。
     */
    @Test
    void manifestFailsLoudlyWhenNeitherLocalNorRemoteHasIt(@TempDir Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch);
        Path ghost = batch.resolve("副本.csv");

        com.bb_docs.hermitix.seed.service.Manifest manifest =
                new com.bb_docs.hermitix.seed.service.Manifest();
        manifest.fetcher(p -> null);   // 远端也拿不到
        manifest.add(ghost);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> manifest.write(batch.resolve("manifest.json"), "r", "B",
                        java.time.LocalDateTime.of(2026, 11, 10, 9, 0),
                        Map.of(), "t.groovy", 1L));
        assertTrue(ex.getMessage().contains("拉取不到"), ex.getMessage());
    }

    /**
     * {@code fetchTo} 流式落盘：字节一致，且**不留下半文件残骸**。
     *
     * <p>前半条守正确性；后半条守「掉线时不给人一个看着完整的残file」——
     * 那比明确的失败更糟，会被当成产物用下去。临时文件 + 原子改名就是为这个。
     */
    @Test
    void fetchToStreamsToDiskAtomically(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        Path remote = dir.resolve("remote.csv");
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        assertTrue(http.execute(task(def, remote)).ok());
        byte[] original = Files.readAllBytes(remote);

        Path local = dir.resolve("pulled").resolve("remote.csv");
        long size = http.fetchTo(remote.toString(), local);
        assertEquals(original.length, size, "返回值应是实际写入字节数");
        assertArrayEquals(original, Files.readAllBytes(local), "落盘内容应与远端一致");
        // 没有 .part- 临时文件残留
        try (var s = Files.list(local.getParent())) {
            assertTrue(s.allMatch(p -> p.getFileName().toString().equals("remote.csv")),
                    "不应留下 .part- 临时文件：" + Files.list(local.getParent()).toList());
        }
    }

    /** 节点上没有这个文件时返回 -1，且不创建目标文件。 */
    @Test
    void fetchToReportsFailureWithoutCreatingTarget(@TempDir Path dir) throws Exception {
        startNode();
        ScriptDef def = script(dir);
        HttpExecutor http = new HttpExecutor("http://localhost:" + node.port());
        Path never = dir.resolve("never.csv");   // 没执行过，白名单里没有

        Path local = dir.resolve("pulled").resolve("never.csv");
        assertEquals(-1, http.fetchTo(never.toString(), local));
        assertTrue(!Files.exists(local), "失败时不该创建目标文件");
        // 也不该留下临时文件
        try (var s = Files.list(dir)) {
            assertTrue(s.noneMatch(p -> p.getFileName().toString().contains(".part-")),
                    "失败时不该留下 .part- 残骸");
        }
    }
}
