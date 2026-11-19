package com.bb_docs.hermitix.mock.server.engine.tcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP {@code cmdId} **全局唯一**（L-2，《平台公共/02》§6）：路由按 cmdId 全局匹配
 * （{@code findTransactionByCmdId} 不看端口），重号会让命中结果取决于遍历顺序 ⇒ 重号者**拒绝注册**。
 */
class TcpCmdIdConflictTest {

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

    private void boot() {
        engine = new TcpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
    }

    @Test
    @DisplayName("跨组 cmdId 重号：只注册一个，另一个被拒绝（不留歧义路由）")
    void duplicateCmdIdAcrossGroupsRejected() throws Exception {
        writeGroupZip("gA", 100, 20001);
        writeGroupZip("gB", 100, 20002);   // 与 gA 同 cmdId
        boot();

        long withCmd = engine.getAllTransactions().stream()
            .filter(t -> Integer.valueOf(100).equals(t.getCmdId())).count();
        assertEquals(1, withCmd, "cmdId 100 全局只应注册一个（另一个被拒）");
        assertNotNull(engine.matchByCmdId(100), "应有且只有一个 cmdId=100 的路由");
    }

    @Test
    @DisplayName("cmdId 各不相同：两组都注册（不误伤）")
    void distinctCmdIdsBothRegistered() throws Exception {
        writeGroupZip("gA", 100, 20001);
        writeGroupZip("gB", 200, 20002);
        boot();
        assertEquals(2, engine.getAllTransactions().size(), "cmdId 不同应都注册");
        assertNotNull(engine.matchByCmdId(100));
        assertNotNull(engine.matchByCmdId(200));
    }

    // ===== 辅助 =====

    private void writeGroupZip(String group, int cmdId, int port) throws IOException {
        String yaml = "main: main.groovy\nentry: execute\ncmdId: " + cmdId + "\nport: " + port + "\n"
            + "codec:\n  type: fixed-header\n  config:\n    maxBodyLength: 1048576\n";
        Path zip = scriptRoot.resolve(group + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry(group + "/transaction.yaml"));
            zos.write(yaml.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(group + "/main.groovy"));
            zos.write("void execute(request, response) { }".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }
}
