package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrame;
import io.netty.channel.DefaultChannelId;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 全局响应延时（类 LoadRunner pacing，《04》）：作用于 MQ 应答——脚本完成后的 MESSAGE 回发被延后。
 */
class MqResponseDelayTest {

    @TempDir
    Path tempRoot;

    private static void put(ZipOutputStream zos, String name, String body) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(body.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    /** 发一个带 reply-to 的 SEND，返回「首帧 MESSAGE 到达」的耗时（ms）。 */
    private long replyElapsedMs(int delayMs, int jitterMs) throws Exception {
        Path root = tempRoot.resolve("scripts").resolve("mqServer");
        Files.createDirectories(root);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            put(zos, "t/transaction.yaml", "destination: /queue/x\nmain: main.groovy\nentry: execute\n");
            put(zos, "t/main.groovy", "void execute(request, response) { }\n");
        }
        MqGroovyScriptEngine engine = new MqGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        ScriptExecutor ex = new ScriptExecutor(2, 100, 5000);
        EmbeddedChannel ch = new EmbeddedChannel(DefaultChannelId.newInstance(),
            new MqServerHandler(engine, new ConcurrentHashMap<>(), ex,
                new Metrics("mqServer", "test", "0"), delayMs, jitterMs));
        try {
            StompFrame f = new StompFrame("SEND");
            f.setHeader("destination", "/queue/x");
            f.setHeader("reply-to", "/queue/reply");
            f.setBody("ping".getBytes(StandardCharsets.UTF_8));
            long t0 = System.currentTimeMillis();
            ch.writeInbound(f);
            Object out = null;
            long deadline = t0 + 5000;
            while (System.currentTimeMillis() < deadline) {
                ch.runPendingTasks();
                out = ch.readOutbound();
                if (out instanceof StompFrame) {
                    break;
                }
                if (out != null) {
                    io.netty.util.ReferenceCountUtil.release(out);
                }
                Thread.sleep(5);
            }
            long elapsed = System.currentTimeMillis() - t0;
            assertTrue(out instanceof StompFrame, "应有 MESSAGE 响应帧，实得 " + out);
            return elapsed;
        } finally {
            ch.finishAndReleaseAll();
            ex.shutdown();
            engine.close();
        }
    }

    @Test
    @DisplayName("全局延时不作用于 MQ 应答？—— 应作用：回发被延 ~N ms")
    void globalDelayAppliesToReply() throws Exception {
        long elapsed = replyElapsedMs(300, 0);
        assertTrue(elapsed >= 280, "MQ 应答应延 ~300ms（含首次脚本编译余量），实得 " + elapsed + "ms");
    }

    @Test
    @DisplayName("未配置延时时立即回发")
    void noDelayIsImmediate() throws Exception {
        long elapsed = replyElapsedMs(0, 0);
        assertTrue(elapsed < 2000, "未配置延时应立即回发（首次编译余量内），实得 " + elapsed + "ms");
    }
}
