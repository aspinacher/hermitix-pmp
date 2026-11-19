package com.bb_docs.hermitix.orbit.ops;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运维共享件 {@link OpsSupport} 的**本机进程执行**那一族里**不碰数据库**的部分
 * （{@code runLocal} / {@code pidOf} / {@code startLocal}）。
 *
 * <p><b>{@code runLocalScript} 挪走了</b>（S-227）：解释器清单**数据化**后，它要查表取
 * **命令模板**（不再是按类型名 switch）⇒ 需要数据库 ⇒ 那两个用例挪到
 * {@link OpsSupportHelpersTests}（有库）。本类继续只放「不碰库」的那族。</p>
 *
 * <p>与 {@link OpsSupportTests} 分开的原因：这一族**不碰数据库**（全是静态方法），
 * 而那一族要真 SQLite 库。合在一起会让文件超 500 行（合规自查 S-210），故按「要不要库」拆。</p>
 *
 * <p>本机是 **Windows**：POSIX 专属分支（后台起进程拿 PID）在本机**不可达**，已如实标注，
 * 不断言成「恒绿」。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class OpsSupportProcessTests {

    /** 跨平台的「睡一会儿」：POSIX `sleep`、Windows `ping -n`（没有便携的 sleep）。 */
    private static String sleepyCommand() {
        return OpsSupport.isWindows() ? "ping -n 6 127.0.0.1" : "sleep 5";
    }

    @Test
    void runLocalReportsExitCodeAndOutput() {
        OpsSupport.Exec ok = OpsSupport.runLocal("echo hermitix-orbit-hi", null, 10);
        assertEquals(0, ok.exitCode());
        assertTrue(ok.output().contains("hermitix-orbit-hi"));

        OpsSupport.Exec bad = OpsSupport.runLocal("exit 3", null, 10);
        assertEquals(3, bad.exitCode(), "退出码要如实带回来（调用方据此判成败）");
    }

    @Test
    void runLocalRejectsBlankCommand() {
        assertEquals(-1, OpsSupport.runLocal("", null, 5).exitCode());
        assertEquals(-1, OpsSupport.runLocal("   ", null, 5).exitCode());
        assertTrue(OpsSupport.runLocal(null, null, 5).output().contains("命令为空"));
    }

    @Test
    void runLocalCreatesWorkDirWhenMissing() throws Exception {
        Path dir = Path.of("target", "ops-workdir-test").resolve("nested/child");
        Files.deleteIfExists(dir);
        OpsSupport.runLocal("echo x", dir.toString(), 10);
        assertTrue(Files.isDirectory(dir), "工作目录不存在时应建出来");
    }

    @Test
    void runLocalKillsOnTimeout() {
        OpsSupport.Exec timedOut = OpsSupport.runLocal(sleepyCommand(), null, 1);
        assertEquals(-1, timedOut.exitCode(), "超时按 -1（不是 0 假成功）");
        assertTrue(timedOut.output().contains("命令超时"), "输出要说清是超时");
    }

}
