package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.codec.Iso8583Codec;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.route.CmdIdRouteStrategy;
import com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;
import io.netty.buffer.Unpooled;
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
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 声明式字段级响应集成测试（M09）：真实引擎 + **单层 iso8583 codec**（它自带分帧，
 * 无外层 fixed-header；路由走 msgType 头——"0100" 即 cmdId=100，见 CmdIdRouteStrategy）。
 * 钉住 DoD：**不写脚本完成 8583 应答**、`${...}` echo 请求域、非 iso8583 拒绝、disconnect 叠加。
 */
class TcpDeclarativeResponseTest {

    /** 全组共用域表（请求域 2/11/37 + 响应域 37/38/39 都要在——整表替换语义）。 */
    private static Map<Integer, Iso8583Codec.FieldSpec> fields() {
        return Map.of(
            2, new Iso8583Codec.FieldSpec(0, -1, 2),
            11, new Iso8583Codec.FieldSpec(0, 6, 0),
            37, new Iso8583Codec.FieldSpec(2, 12, 0),
            38, new Iso8583Codec.FieldSpec(2, 8, 0),
            39, new Iso8583Codec.FieldSpec(2, 2, 0));
    }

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
        writeDeclarativeZip();

        engine = new TcpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        CompositeRouteStrategy route = new CompositeRouteStrategy().addStrategy(new CmdIdRouteStrategy());
        Iso8583Codec codec = new Iso8583Codec(1024, 0, fields());
        channel = new EmbeddedChannel(
            new TcpProtocolDecoderAdapter(codec),
            new TcpProtocolEncoderAdapter(codec),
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

    /** 组 zip：decl（声明式应答，cmdId=100 即 msgType 0100）+ declfault（声明式 + disconnect）。 */
    private void writeDeclarativeZip() throws IOException {
        Path zip = scriptRoot.resolve("decliso.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            // 声明式：**不写 main**——字面域 + echo 请求域
            entry(zos, "decl/transaction.yaml", """
                cmdId: 100
                port: 1100
                codec:
                  type: iso8583
                  config:
                    fields:
                      2:  {type: n, varLen: 2}
                      11: {type: a, fixedLen: 6}
                      37: {type: a, fixedLen: 12}
                      38: {type: a, fixedLen: 8}
                      39: {type: a, fixedLen: 2}
                response:
                  msgType: "0110"
                  tpdu: "0001"
                  field39: "00"
                  field37: "${field37}"
                  field38: "AB${field11}"
                """);
            // 声明式 + disconnect 叠加（破坏型 garbage/partial 对 iso8583 不适用——响应由 headers 重建）
            entry(zos, "declfault/transaction.yaml", """
                cmdId: 211
                port: 1211
                codec:
                  type: iso8583
                  config:
                    fields:
                      39: {type: a, fixedLen: 2}
                fault:
                  tcp:
                    mode: disconnect
                response:
                  msgType: "0110"
                  field39: "00"
                """);
        }
    }

    /** 构造 8583 请求帧：Length(2)+TPDU(2)+msgType(4)+位图(8)+域2(LLVAR)/域11(定长6)/域37(定长12)。 */
    private byte[] requestFrame(String msgType, String field37) {
        byte[] bitmap = new byte[8];
        setBits(bitmap, 2, 11, 37);
        String body = msgType
            + new String(bitmap, StandardCharsets.ISO_8859_1)
            + "16" + "6222020000000000"   // 域2 LLVAR
            + "000123"                     // 域11 定长6
            + field37;                     // 域37 定长12
        byte[] bodyBytes = body.getBytes(StandardCharsets.US_ASCII);
        byte[] frame = new byte[4 + bodyBytes.length];
        frame[0] = (byte) ((2 + bodyBytes.length) >> 8);
        frame[1] = (byte) (2 + bodyBytes.length);
        frame[2] = 0x00;
        frame[3] = 0x01;
        System.arraycopy(bodyBytes, 0, frame, 4, bodyBytes.length);
        return frame;
    }

    private static void setBits(byte[] bitmap, int... fields) {
        for (int f : fields) {
            int idx = f - 1;
            bitmap[idx / 8] |= (byte) (0x80 >> (idx % 8));
        }
    }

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

    @Test
    @DisplayName("DoD：不写脚本完成 8583 应答——字面域 + echo 请求域（msgType 0100 → cmdId 100 路由）")
    void declarativeFieldsResponse() {
        // 逐层定位：先钉注册与解析，再看传输
        com.bb_docs.hermitix.mock.server.base.Transaction reg = engine.matchByCmdId(100);
        assertNotNull(reg, "decl 交易应已注册（null ⇒ 注册期被拒，看日志的「拒绝注册」行）");
        assertTrue(reg instanceof TcpGroovyScriptEngine.TcpTransaction tt && tt.getFixedResponse() != null,
            "声明式响应应已解析（null ⇒ response: 节没被识别）");

        channel.writeInbound(Unpooled.wrappedBuffer(requestFrame("0100", "REF000000001")));

        byte[] frame = awaitFrame(3000);
        assertNotNull(frame, "声明式交易应写回响应帧");
        TcpRequestContext resp = TcpCodecFixtures.decodeOne(new Iso8583Codec(1024, 0, fields()), frame);
        assertNotNull(resp, "声明式响应应为合法 8583 报文");
        assertEquals("0110", resp.getHeader("msgType"));
        assertEquals("00", resp.getHeader("field39"), "字面量域");
        assertEquals("REF000000001", resp.getHeader("field37"), "${field37} 应 echo 请求域");
        assertEquals("AB000123", resp.getHeader("field38"), "字面量与占位可混排");
        assertNull(resp.getHeader("field2"), "未声明的域不应出现在响应");
    }

    @Test
    @DisplayName("与故障注入叠加：声明式响应同样被 disconnect 断连（判定在写回前，与响应形态无关）")
    void declarativePlusDisconnect() {
        channel.writeInbound(Unpooled.wrappedBuffer(requestFrame("0211", "REF000000001")));

        channel.runPendingTasks();
        assertFalse(channel.isOpen(), "命中 disconnect 应关闭连接");
        assertNull(channel.readOutbound(), "断连前不应写任何响应");
        assertEquals(1, metrics.faults());
    }

    @Test
    @DisplayName("非 iso8583 codec 配 response: ⇒ 交易被拒（显式告警，不静默无效）")
    void nonIso8583RejectsDeclarative() throws IOException {
        Path zip = scriptRoot.resolve("wrongcodec.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "bad/transaction.yaml", """
                cmdId: 299
                port: 1299
                codec:
                  type: fixed-header
                response:
                  msgType: "0110"
                """);
        }
        engine.scanAll();
        assertNull(engine.matchByCmdId(299), "fixed-header 下声明式应被拒（无该交易路由）");
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
