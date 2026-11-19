package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.codec.FixedHeaderCodec;
import com.bb_docs.hermitix.mock.server.tcp.route.CmdIdRouteStrategy;
import com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy;
import io.netty.channel.embedded.EmbeddedChannel;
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
 * TCP 故障注入集成测试（M05）：EmbeddedChannel + 真实引擎 + 自建带 fault 的组 zip。
 * 帧格式（fixed-header）：{@code AA 55 | 01 | msgType(1) | length(4 大端) | body}。
 * 钉住：disconnect 直接断连（脚本不执行）、garbage 等长脏字节、partial 只回一半。
 */
class TcpFaultInjectionTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private TcpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;
    private Metrics metrics;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(scriptRoot);
        writeFaultZip();

        engine = new TcpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        CompositeRouteStrategy route = new CompositeRouteStrategy().addStrategy(new CmdIdRouteStrategy());
        channel = new EmbeddedChannel(
            new TcpProtocolDecoderAdapter(new FixedHeaderCodec(1024 * 1024)),
            new TcpProtocolEncoderAdapter(new FixedHeaderCodec(1024 * 1024)),
            new TcpServerHandler(engine, route, null, executor, metrics));
    }

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.finishAndReleaseAll();
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("disconnect：命中即断连，脚本不执行、无响应写出")
    void disconnectClosesWithoutResponse() {
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(requestFrame(201, "hello")));

        channel.runPendingTasks();
        assertFalse(channel.isOpen(), "命中 disconnect 应关闭连接");
        assertNull(channel.readOutbound(), "断连前不应写任何响应");
        assertEquals(1, metrics.faults());
    }

    @Test
    @DisplayName("partial：脚本正常执行（回 8 字节），写回被破坏为前半 4 字节（payload 级半包）")
    void partialReturnsHalfPayload() {
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(requestFrame(202, "hello")));

        byte[] frame = awaitFrame(3000);
        assertNotNull(frame, "应在超时内写出被破坏的响应帧");
        // 帧结构：8 字节头 + body；正常 body 8 字节（"resp1234"），破坏后 4 字节
        assertEquals(8 + 4, frame.length, "partial 应只回前半 payload（帧头仍完整）: "
            + java.util.HexFormat.of().formatHex(frame));
        assertEquals("resp", new String(frame, 8, 4, StandardCharsets.UTF_8));
        assertEquals(1, metrics.faults());
    }

    @Test
    @DisplayName("garbage：等长脏字节（长度对、内容坏），确定性可复现")
    void garbageIsSameLengthJunk() {
        channel.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(requestFrame(203, "hello")));

        byte[] frame = awaitFrame(3000);
        assertNotNull(frame);
        assertEquals(8 + 8, frame.length, "garbage 应保持等长");
        assertEquals((byte) (0xDE ^ 0), frame[8], "body 首字节应为确定性脏模式");
        assertEquals((byte) (0xDE ^ 7), frame[15]);
        assertEquals(1, metrics.faults());
    }

    // ===== 辅助 =====

    /** 构造 fixed-header 请求帧：AA 55 | 01 | msgType | length(4) | body。 */
    private static byte[] requestFrame(int cmdId, String body) {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        byte[] frame = new byte[8 + b.length];
        frame[0] = (byte) 0xAA;
        frame[1] = (byte) 0x55;
        frame[2] = 0x01;
        frame[3] = (byte) cmdId;
        frame[4] = (byte) ((b.length >>> 24) & 0xFF);
        frame[5] = (byte) ((b.length >>> 16) & 0xFF);
        frame[6] = (byte) ((b.length >>> 8) & 0xFF);
        frame[7] = (byte) (b.length & 0xFF);
        System.arraycopy(b, 0, frame, 8, b.length);
        return frame;
    }

    /** 轮询读 outbound 帧（脚本在业务线程写回），返回完整帧字节；超时返回 null。 */
    private byte[] awaitFrame(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof io.netty.buffer.ByteBuf buf) {
                byte[] bytes = new byte[buf.readableBytes()];
                buf.readBytes(bytes);
                buf.release();
                return bytes;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    /** 三个交易组：cmdId 201=disconnect、202=partial、203=garbage；脚本均回 8 字节 "resp1234"。 */
    private void writeFaultZip() throws IOException {
        Path zip = scriptRoot.resolve("faulttcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "dc/transaction.yaml", tcpYaml(201, "disconnect"));
            entry(zos, "dc/main.groovy", SCRIPT);
            entry(zos, "half/transaction.yaml", tcpYaml(202, "partial"));
            entry(zos, "half/main.groovy", SCRIPT);
            entry(zos, "junk/transaction.yaml", tcpYaml(203, "garbage"));
            entry(zos, "junk/main.groovy", SCRIPT);
        }
    }

    private static final String SCRIPT =
        "void execute(request, response) { response.setPayloadText('resp1234') }";

    private static String tcpYaml(int cmdId, String mode) {
        return "main: main.groovy\nentry: execute\ncmdId: " + cmdId + "\nport: 1"
            + cmdId + "\ncodec:\n  type: fixed-header\n  config:\n    maxBodyLength: 1048576\n"
            + "fault:\n  tcp:\n    mode: " + mode + "\n";
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
