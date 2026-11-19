package com.bb_docs.hermitix.mock.server.engine.tcp;

import com.bb_docs.hermitix.mock.server.base.GroupEndpoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * TCP 交易的**组级编解码器配置**解析：codec.type / codec.config 应进入端点，
 * 供 TcpServerStarter 按组构建该端口的编解码管道。
 */
class TcpEngineCodecParseTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("codec.type / codec.config 解析进组端点")
    void codecParsedIntoEndpoint() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "t1")
                .port(19010)
                .yamlLines("""
                    codec:
                      type: length-prefixed
                      config:
                        lengthFieldLength: 2
                    """)
                .write();
        ZipFixtures.zipGroupAll(root, "g");

        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        AtomicReference<Map<String, GroupEndpoint>> captured = new AtomicReference<>();
        engine.setEndpointListener(captured::set);
        try {
            engine.scanAll();
            GroupEndpoint ep = captured.get().get("g");
            assertNotNull(ep, "应有组端点");
            assertEquals(19010, ep.port());
            assertEquals("length-prefixed", ep.codecType(), "codec.type 应解析");
            assertEquals(2, ep.codecConfig().get("lengthFieldLength"), "codec.config 应解析");
        } finally {
            engine.close();
        }
    }
}