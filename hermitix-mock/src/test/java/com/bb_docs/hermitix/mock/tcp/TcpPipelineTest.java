package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.codec.FixedHeaderCodec;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolDecoder;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolDecoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolEncoderAdapter;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP 全链路集成测试：编解码 → 路由 → 脚本执行 → 编码响应。
 * 通过 Netty EmbeddedChannel 模拟客户端连接，不打开真实端口。
 */
class TcpPipelineTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private TcpGroovyScriptEngine engine;
    private EmbeddedChannel channel;
    /** 请求级统计（埋点）：断言一帧请求被记账。 */
    private com.bb_docs.hermitix.mock.server.base.Metrics stats;

    @BeforeEach
    void setUp() throws IOException {
        // 创建测试脚本目录并复制 pack.zip
        scriptRootDir = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(scriptRootDir);
        Path projectScriptsDir = Path.of("scripts/tcpServer").toAbsolutePath();
        Files.copy(projectScriptsDir.resolve("pack.zip"), scriptRootDir.resolve("pack.zip"));
        Files.copy(projectScriptsDir.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));

        // 初始化引擎
        engine = new TcpGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        // 构建 Netty Pipeline（解码器 + 业务处理器）
        FixedHeaderCodec codec = new FixedHeaderCodec(1024 * 1024);
        TcpProtocolDecoderAdapter decoderAdapter =
            new TcpProtocolDecoderAdapter(codec);
        // 组合路由策略，首项为 cmdId 路由
        com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy composite =
            new com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy()
                .addStrategy(new com.bb_docs.hermitix.mock.server.tcp.route.CmdIdRouteStrategy());
        // 请求级埋点（D-17）：这里注入真统计并断言它真的在计数
        stats = new com.bb_docs.hermitix.mock.server.base.Metrics("test", "test", "0");
        TcpServerHandler handler = new TcpServerHandler(engine, composite, null,
            new com.bb_docs.hermitix.mock.server.base.ScriptExecutor(), stats);
        channel = new EmbeddedChannel(decoderAdapter, new TcpProtocolEncoderAdapter(codec), handler);
    }

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.finishAndReleaseAll();
        }
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("全局响应延时（pacing）：TCP 应答被延 ~N ms，交易级仍先于全局")
    void globalResponseDelay() throws Exception {
        // 另建一条带延时的管道（复用 setUp 的 engine）
        FixedHeaderCodec c2 = new FixedHeaderCodec(1024 * 1024);
        com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy composite2 =
            new com.bb_docs.hermitix.mock.server.tcp.route.CompositeRouteStrategy()
                .addStrategy(new com.bb_docs.hermitix.mock.server.tcp.route.CmdIdRouteStrategy());
        TcpServerHandler h2 = new TcpServerHandler(engine, composite2, null,
            new com.bb_docs.hermitix.mock.server.base.ScriptExecutor(), stats, 300, 0);
        EmbeddedChannel ch = new EmbeddedChannel(
            new TcpProtocolDecoderAdapter(c2), new TcpProtocolEncoderAdapter(c2), h2);
        try {
            ByteBuf request = Unpooled.buffer();
            request.writeShort(0xAA55);
            request.writeByte(1);
            request.writeByte(100);
            request.writeInt(4);
            request.writeBytes("ping".getBytes(StandardCharsets.UTF_8));
            long t0 = System.currentTimeMillis();
            ch.writeInbound(request);
            Object response = null;
            long deadline = t0 + 5000;
            while (System.currentTimeMillis() < deadline) {
                ch.runPendingTasks();
                response = ch.readOutbound();
                if (response != null) {
                    break;
                }
                Thread.sleep(5);
            }
            long elapsed = System.currentTimeMillis() - t0;
            assertNotNull(response, "应有响应");
            assertTrue(elapsed >= 280, "全局延时 300ms 应生效，实得 " + elapsed + "ms");
            io.netty.util.ReferenceCountUtil.release(response);
        } finally {
            ch.finishAndReleaseAll();
        }
    }

    @Test
    void testFixedHeaderPipeline_routesByCmdIdAndExecutes() {
        byte[] body = "ping".getBytes(StandardCharsets.UTF_8);

        // 构造固定头部请求包（Magic=AA55, Version=1, MsgType=100, Length=4）
        ByteBuf request = Unpooled.buffer();
        request.writeShort(0xAA55);
        request.writeByte(1);
        request.writeByte(100); // cmdId = 100 -> pack 交易
        request.writeInt(body.length);
        request.writeBytes(body);

        // 写入 EmbeddedChannel（解码器会在 finally 中释放请求 ByteBuf，故 writeInbound 返回 false 属正常）
        channel.writeInbound(request);
        // 脚本经 ScriptExecutor 异步执行（业务线程池）——轮询等待响应写回，
        // 上限 5s 防挂死
        ByteBuf response = null;
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            response = channel.readOutbound();
            if (response != null) {
                break;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // 读取响应（应为固定头 + ECHO:ping）
        assertNotNull(response, "Should produce an outbound response");

        // 解析固定头部
        assertEquals(FixedHeaderCodec.MAGIC, response.readShort(), "Magic should match");
        assertEquals(1, response.readByte(), "Version should match");
        response.readByte(); // msgType
        int length = response.readInt();

        // 读取 Body
        byte[] payload = new byte[length];
        response.readBytes(payload);
        String payloadText = new String(payload, StandardCharsets.UTF_8);

        assertEquals("ECHO:ping", payloadText, "Should echo with ECHO: prefix");

        // 请求级埋点（D-17）：这一帧应被记账（reqCount/耗时），且不算失败
        assertEquals(1, stats.requests(), "一帧请求应记一次");
        assertEquals(0, stats.errors(), "正常应答不该记失败");
        assertTrue(stats.latencySumUs() >= 0, "耗时应被累计");
        assertEquals(0, stats.inFlight(), "已应答 ⇒ 在途归零");
    }

    /**
     * 半包/分片：一帧被拆到两次 TCP 读（首字节、其余）也应能拼接出完整帧。
     * 覆盖「解码器 needMoreData 后累积、下次读继续拼」的路径（真实网络必然分片）。
     */
    @Test
    void testFragmentedFrame_isReassembled() {
        byte[] body = "ping".getBytes(StandardCharsets.UTF_8);
        ByteBuf full = Unpooled.buffer();
        full.writeShort(0xAA55);
        full.writeByte(1);
        full.writeByte(100);
        full.writeInt(body.length);
        full.writeBytes(body);
        byte[] frame = new byte[full.readableBytes()];
        full.readBytes(frame);
        full.release();

        // 拆成 3 字节 + 其余两段（切在头部中间，强制跨读拼接）
        int split = 3;
        ByteBuf part1 = Unpooled.copiedBuffer(frame, 0, split);
        ByteBuf part2 = Unpooled.copiedBuffer(frame, split, frame.length - split);

        channel.writeInbound(part1);
        channel.writeInbound(part2);

        ByteBuf response = null;
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            response = channel.readOutbound();
            if (response != null) {
                break;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        assertNotNull(response, "分片帧应被拼接并产生响应");
        assertEquals(FixedHeaderCodec.MAGIC, response.readShort());
        response.readByte();
        response.readByte();
        int length = response.readInt();
        byte[] payload = new byte[length];
        response.readBytes(payload);
        assertEquals("ECHO:ping", new String(payload, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("累积缓冲超上限（未见完整帧）⇒ 抛错（防无界缓冲 DoS）")
    void cumulationBudgetExceeded() {
        TcpProtocolDecoder alwaysNeedMore = new TcpProtocolDecoder() {
            @Override public String getName() { return "stub"; }
            @Override public TcpProtocolDecoder.DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) {
                return TcpProtocolDecoder.DecodeResult.needMoreData();
            }
        };
        TcpProtocolDecoderAdapter adapter = new TcpProtocolDecoderAdapter(alwaysNeedMore);
        byte[] big = new byte[16 * 1024 * 1024 + 1024];   // 超 MAX_CUMULATION，且永不成帧
        assertThrows(IllegalStateException.class,
            () -> adapter.decode(null, Unpooled.wrappedBuffer(big), new java.util.ArrayList<>()));
    }

    @Test
    @DisplayName("非 TcpRequestContext 入站：不按请求处理（不产生响应）")
    void nonRequestPassthrough() {
        EmbeddedChannel ch = new EmbeddedChannel(new TcpServerHandler(null, null, null, null,
            new com.bb_docs.hermitix.mock.server.base.Metrics("test", "test", "0")));
        ch.writeInbound("not-a-request");
        assertNull(ch.readOutbound(), "非请求消息不应产生响应");
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("编码适配器：非 ResponseContext 原样透传（不编码）")
    void encoderAdapterPassesThroughNonResponse() {
        EmbeddedChannel ch = new EmbeddedChannel(new TcpProtocolEncoderAdapter(
            new com.bb_docs.hermitix.mock.server.tcp.codec.FixedHeaderCodec(1024)));
        ch.writeOutbound("not-a-response");
        assertEquals("not-a-response", ch.readOutbound(), "非响应对象应原样透传");
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("脚本抛异常：回 ERROR 帧（业务线程回调写回）")
    void testScriptError_producesErrorFrame() throws Exception {
        writeThrowingGroup();
        engine.scanAll();

        ByteBuf request = Unpooled.buffer();
        request.writeShort(0xAA55);
        request.writeByte(1);
        request.writeByte(999);   // cmdId 999 → boom（抛异常）
        request.writeInt(1);
        request.writeByte('x');
        channel.writeInbound(request);

        ByteBuf response = awaitOutbound();
        assertNotNull(response, "脚本异常也应写回响应");
        assertEquals(FixedHeaderCodec.MAGIC, response.readShort(), "magic 应匹配");
        response.readByte();  // version
        response.readByte();  // msgType
        int len = response.readInt();
        byte[] payload = new byte[len];
        response.readBytes(payload);
        assertTrue(new String(payload, StandardCharsets.UTF_8).startsWith("ERROR:"),
            "异常应答体应以 ERROR: 开头: " + new String(payload, StandardCharsets.UTF_8));
    }

    /** 轮询读 outbound（脚本异步回包），最长 5s。 */
    private ByteBuf awaitOutbound() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            ByteBuf r = channel.readOutbound();
            if (r != null) {
                return r;
            }
            Thread.sleep(20);
        }
        return null;
    }

    /** 造一个 cmdId=999、脚本抛异常的组 zip。 */
    private void writeThrowingGroup() throws IOException {
        Path g = scriptRootDir.resolve("boom").resolve("t");
        Files.createDirectories(g);
        Files.writeString(g.resolve("transaction.yaml"),
            "cmdId: 999\nmain: main.groovy\nentry: execute\n"
                + "codec:\n  type: fixed-header\n  config:\n    maxBodyLength: 1048576\n");
        Files.writeString(g.resolve("main.groovy"),
            "void execute(request, response) { throw new RuntimeException('tcp-boom') }\n");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(scriptRootDir.resolve("boom.zip")))) {
            try (var walk = Files.walk(scriptRootDir.resolve("boom"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        scriptRootDir.resolve("boom").relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
    }
}