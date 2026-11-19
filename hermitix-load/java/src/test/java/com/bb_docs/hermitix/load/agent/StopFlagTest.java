package com.bb_docs.hermitix.load.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 停止机制的语义测试。
 *
 * <p>契约与 Go 侧一致：{@code control.yaml} 里一行 {@code stop} →
 * 压测收尾，已产生的指标照常进终局报表（见 {@code StopFlag} 的类注释）。
 */
class StopFlagTest {

    /** 无控制文件：不该停（默认正常结束条件由 run 模式管）。 */
    @Test
    void noControlFileMeansNoStop(@TempDir Path dir) {
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.pollOnce();
        assertFalse(f.isStopped(), "没有 control.yaml 就不该停");
    }

    /** 一行 stop：立刻停，原因要说清。 */
    @Test
    void stopLineStopsAndExplains(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("control.yaml"), "stop\n",
                StandardCharsets.UTF_8);
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.pollOnce();
        assertTrue(f.isStopped(), "stop 指令应生效");
        assertTrue(f.reason().contains("stop"), "原因要可读: " + f.reason());
    }

    /** stop: 前缀（带注释的写法）也认——用户可能想写原因。 */
    @Test
    void stopWithReasonIsAccepted(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("control.yaml"), "stop: 我改主意了\n",
                StandardCharsets.UTF_8);
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.pollOnce();
        assertTrue(f.isStopped());
    }

    /** 无关指令不误停（控制文件是给人工/外部工具用的，不能太敏感）。 */
    @Test
    void otherLinesDoNotStop(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("control.yaml"),
                "extend: +1h\ntps: 200\n", StandardCharsets.UTF_8);
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.pollOnce();
        assertFalse(f.isStopped(), "非 stop 指令不该停(将来 extend/改 TPS 是另一件事)");
    }

    /** 空文件/坏 UTF-8：不误停也不抛（压测不该被控制文件搞崩）。 */
    @Test
    void garbageControlFileIsIgnored(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve("control.yaml"),
                new byte[]{(byte) 0xC0, (byte) 0xFF, (byte) 0x80});
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.pollOnce();
        assertFalse(f.isStopped(), "乱码控制文件不误停");
    }

    /** 深一点的验收：线程起来后，控制文件出现就真的停。 */
    @Test
    void watcherPicksUpLateStopFile(@TempDir Path dir) throws Exception {
        StopFlag f = new StopFlag(dir.resolve("scenario.yaml"));
        f.startWatching();
        try {
            // 轮询间隔 1s,等文件写进去后它自己会读到
            Files.writeString(dir.resolve("control.yaml"), "stop\n",
                    StandardCharsets.UTF_8);
            long t0 = System.nanoTime();
            while (!f.isStopped() && (System.nanoTime() - t0) / 1e9 < 5) {
                Thread.sleep(50);
            }
            assertTrue(f.isStopped(), "5 秒内轮询应读到 stop");
        } finally {
            f.stopWatching();
        }
    }

    /** requestStop 后可重复调用且后一次不改原因（谁先算谁）。 */
    @Test
    void requestStopIsIdempotent() {
        StopFlag f = new StopFlag(null);
        f.requestStop("第一批原因");
        f.requestStop("第二批原因");
        assertEquals("第一批原因", f.reason(), "首次原因应保留");
    }
}