package com.bb_docs.hermitix.mock.server.war;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * war 目录预检（W-4，《挡板运行时/05》§6）：不是 zip 的 `.war` 应**跳过并告警**，
 * 不去惊动 Tomcat（否则日志里是一长串启动异常，看不出"只是放错了文件"）。
 */
class EmbeddedWarRunnerTest {

    @TempDir
    Path tmp;

    @Test
    @DisplayName("非 zip 的 .war：跳过、不部署、不抛异常")
    void nonZipWarIsSkipped() throws Exception {
        Path warsDir = tmp.resolve("wars");
        Files.createDirectories(warsDir);
        Files.writeString(warsDir.resolve("bad.war"), "这不是一个 war 包（不是 zip）");

        EmbeddedWarRunner runner = new EmbeddedWarRunner(warsDir, 18000, Map.of());
        assertDoesNotThrow(runner::deployAll, "坏包应被静默跳过，不应抛异常");
        assertTrue(runner.warStates().isEmpty(), "非 zip 的 war 不应被部署");
    }

    @Test
    @DisplayName("war 目录不存在：deployAll/reloadChanged/stopAll 静默无操作")
    void missingDirNoop() {
        EmbeddedWarRunner runner = new EmbeddedWarRunner(tmp.resolve("no-such-dir"), 18000, Map.of());
        assertDoesNotThrow(runner::deployAll, "目录不存在不应抛异常");
        assertDoesNotThrow(runner::reloadChanged);
        assertDoesNotThrow(runner::stopAll);
        assertTrue(runner.warStates().isEmpty());
    }

    @Test
    @DisplayName("configuredPorts 为 null：按空表处理，不 NPE")
    void nullConfiguredPorts() throws Exception {
        Path warsDir = tmp.resolve("wars-null-port");
        Files.createDirectories(warsDir);
        EmbeddedWarRunner runner = new EmbeddedWarRunner(warsDir, 18000, null);
        assertDoesNotThrow(runner::deployAll);
        assertTrue(runner.warStates().isEmpty());
    }

    @Test
    @DisplayName("配置端口重复：构造时告警，不抛")
    void duplicateConfiguredPortWarns() {
        EmbeddedWarRunner runner = new EmbeddedWarRunner(tmp.resolve("wars-dup"), 18000,
            Map.of("a", 18888, "b", 18888));
        assertNotNull(runner, "端口重复只告警，不应抛");
    }

    @Test
    @DisplayName("坏包失败按 mtime 记忆：同内容重扫不重试，改内容后重试")
    void nonZipFailureCachedByMtime() throws Exception {
        Path warsDir = tmp.resolve("wars-retry");
        Files.createDirectories(warsDir);
        Path bad = warsDir.resolve("bad.war");
        Files.writeString(bad, "not a zip");
        EmbeddedWarRunner runner = new EmbeddedWarRunner(warsDir, 18000, Map.of());

        runner.deployAll();       // 首轮：记录失败 mtime（并告警一次）
        runner.reloadChanged();   // 同内容：命中失败记忆、跳过（不重复部署）

        // 改内容并前移 mtime ⇒ 允许重试（此处仍为坏包，仅走预检、不进 Tomcat）
        Files.writeString(bad, "still not a zip, but longer now");
        Files.setLastModifiedTime(bad, java.nio.file.attribute.FileTime.fromMillis(
            System.currentTimeMillis() + 10_000));
        assertDoesNotThrow(runner::reloadChanged, "改内容后应允许重试");
        assertTrue(runner.warStates().isEmpty(), "坏包始终不部署");
    }

    @Test
    @DisplayName("坏包被移除后重扫：端口/失败记忆被清理（不残留）")
    void removedBadWarCleanup() throws Exception {
        Path warsDir = tmp.resolve("wars-rm");
        Files.createDirectories(warsDir);
        Path bad = warsDir.resolve("bad.war");
        Files.writeString(bad, "not a zip");
        EmbeddedWarRunner runner = new EmbeddedWarRunner(warsDir, 18000, Map.of());

        runner.deployAll();       // 记录失败 mtime + 实际路径
        Files.delete(bad);        // 移除坏包
        assertDoesNotThrow(runner::reloadChanged, "移除坏包后重扫应清理其记录、不抛");
        assertTrue(runner.warStates().isEmpty());
    }
}
