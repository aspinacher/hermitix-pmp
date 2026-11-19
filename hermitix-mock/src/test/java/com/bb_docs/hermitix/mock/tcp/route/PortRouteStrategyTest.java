package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link PortRouteStrategy} 单测（T-1，《挡板运行时/02》§8）：
 * 组内多交易时**不能**取「遍历到的第一个」（ConcurrentHashMap 无序 ⇒ 非确定），须**确定性**选择。
 */
class PortRouteStrategyTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private TcpGroovyScriptEngine engine;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(scriptRoot);
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("同组多交易：确定性选名字序最小者（多次匹配结果一致）")
    void multiTxGroupPicksDeterministically() throws Exception {
        writeGroupZip("gA", Map.of("zeta", 20001, "alpha", 20001));
        boot();
        PortRouteStrategy strategy = new PortRouteStrategy(Map.of(20001, "gA"));

        String first = pick(strategy, 20001);
        assertEquals("alpha", first, "应按名字序取最小者（此前取遍历到的第一个，不确定）");
        for (int i = 0; i < 5; i++) {
            assertEquals("alpha", pick(strategy, 20001), "多次匹配结果必须一致（确定性）");
        }
    }

    @Test
    @DisplayName("单交易组：正常命中；未知端口：null")
    void singleTxAndUnknownPort() throws Exception {
        writeGroupZip("gB", Map.of("only", 20002));
        boot();
        PortRouteStrategy strategy = new PortRouteStrategy(Map.of(20002, "gB"));
        assertEquals("only", pick(strategy, 20002), "单交易组应正常命中");
        assertNull(pick(strategy, 19999), "未映射端口应返回 null");
    }

    @Test
    @DisplayName("无 localPort 属性 / portToGroup 为 null ⇒ null（不 NPE）")
    void nullPortAndNullMapping() {
        TcpRequestContext noPort = new TcpRequestContext(new byte[0], null, null, null, "127.0.0.1");
        assertNull(new PortRouteStrategy(Map.of(20003, "g")).match(noPort, null),
            "无 localPort 属性应返回 null");

        TcpRequestContext withPort = new TcpRequestContext(new byte[0], null, null, null, "127.0.0.1");
        withPort.setAttribute("localPort", 20003);
        assertNull(new PortRouteStrategy(null).match(withPort, null),
            "portToGroup 为 null 应视为空映射、返回 null");
    }

    // ===== 辅助 =====

    private void boot() {
        engine = new TcpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
    }

    /** 以 localPort 属性匹配一次，返回命中的交易名（无命中返回 null）。 */
    private String pick(PortRouteStrategy strategy, int localPort) {
        TcpRequestContext req = new TcpRequestContext(
            new byte[0], null, null, null, "127.0.0.1");
        req.setAttribute("localPort", localPort);
        MatchResult m = strategy.match(req, engine);
        return m == null ? null : m.transaction().getName();
    }

    /** 一组多交易（txName -> port），无 cmdId（走端口路由）。 */
    private void writeGroupZip(String group, Map<String, Integer> txs) throws IOException {
        Path zip = scriptRoot.resolve(group + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, Integer> tx : txs.entrySet()) {
                // zip 内条目相对**组根**：<交易名>/transaction.yaml（组名由 zip 文件名给）
                String base = tx.getKey();
                String yaml = "main: main.groovy\nentry: execute\nport: " + tx.getValue() + "\n"
                    + "codec:\n  type: fixed-header\n  config:\n    maxBodyLength: 1048576\n";
                entry(zos, base + "/transaction.yaml", yaml);
                entry(zos, base + "/main.groovy", "void execute(request, response) { }");
            }
        }
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
