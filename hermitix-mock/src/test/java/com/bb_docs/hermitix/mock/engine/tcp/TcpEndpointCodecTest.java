package com.bb_docs.hermitix.mock.server.engine.tcp;

import com.bb_docs.hermitix.mock.server.base.EndpointListener;
import com.bb_docs.hermitix.mock.server.base.GroupEndpoint;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 组端点编解码器汇总（T-2，《挡板运行时/02》§8）：一个端口只解码一次 ⇒ 组内多交易时
 * codec 必须一致；取用须**确定性**（按交易名序），不能按 ConcurrentHashMap 乱序取「第一个」。
 */
class TcpEndpointCodecTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private TcpGroovyScriptEngine engine;
    private final AtomicReference<Map<String, GroupEndpoint>> lastEndpoints = new AtomicReference<>();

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
    @DisplayName("组内多交易 codec 不同：取名字序最小者的 codec，且多次扫描一致（确定性）")
    void inconsistentCodecPicksDeterministically() throws Exception {
        writeGroupZip("gA", "aaa", "fixed-header", "bbb", "iso8583");
        boot();

        assertEquals("fixed-header", lastEndpoints.get().get("gA").codecType(),
            "应按名字序取最小交易('aaa')的 codec");
        for (int i = 0; i < 3; i++) {
            engine.scanAll();
            assertEquals("fixed-header", lastEndpoints.get().get("gA").codecType(),
                "多次扫描结果必须一致（确定性）");
        }
    }

    @Test
    @DisplayName("组内 codec 一致：正常取用")
    void consistentCodec() throws Exception {
        writeGroupZip("gB", "onlyA", "iso20022", "onlyB", "iso20022");
        boot();
        assertEquals("iso20022", lastEndpoints.get().get("gB").codecType());
    }

    // ===== 辅助 =====

    private void boot() {
        engine = new TcpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.setEndpointListener((EndpointListener) lastEndpoints::set);
        engine.scanAll();
    }

    /** 一个组两个交易，各自 codec 不同（同端口）。 */
    private void writeGroupZip(String group, String tx1, String codec1, String tx2, String codec2)
        throws IOException {
        Path zip = scriptRoot.resolve(group + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            addTx(zos, tx1, 20001, codec1);
            addTx(zos, tx2, 20001, codec2);
        }
    }

    private static void addTx(ZipOutputStream zos, String tx, int port, String codec) throws IOException {
        String yaml = "main: main.groovy\nentry: execute\nport: " + port + "\n"
            + "codec:\n  type: " + codec + "\n  config:\n    maxBodyLength: 1048576\n";
        entry(zos, tx + "/transaction.yaml", yaml);
        entry(zos, tx + "/main.groovy", "void execute(request, response) { }");
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
