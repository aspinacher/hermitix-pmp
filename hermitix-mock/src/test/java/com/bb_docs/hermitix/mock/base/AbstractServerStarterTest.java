package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.config.ConfigLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 启动器基类生命周期：异步启动 bootstrap、stop 触发 shutdown；无脚本引擎的模式（createScriptEngine 返回 null）不建引擎。
 */
class AbstractServerStarterTest {

    /** 最小测试启动器：不用脚本引擎，bootstrap 只置位。 */
    private static class TestStarter extends AbstractServerStarter {
        final AtomicBoolean bootstrapped = new AtomicBoolean(false);
        final AtomicBoolean shutdownCalled = new AtomicBoolean(false);

        @Override protected String configProfile() { return "httpServer"; }
        @Override protected String profileKey() { return "httpServer"; }
        @Override protected String defaultScriptDir() { return "scripts/httpServer"; }
        @Override protected AbstractGroovyScriptEngine createScriptEngine() { return null; }
        @Override protected Runnable createBootstrap() {
            return () -> bootstrapped.set(true);
        }
        @Override protected void shutdown() { shutdownCalled.set(true); }
        @Override protected String serverName() { return "TEST"; }
    }

    @Test
    @DisplayName("start 异步跑 bootstrap；stop 触发 shutdown；无引擎模式不建引擎")
    void startStopLifecycle() throws Exception {
        TestStarter s = new TestStarter();
        assertNull(s.scriptEngine(), "createScriptEngine 返回 null 时不应建引擎");
        assertNotNull(s.portStates(), "无端口概念返回空清单");

        s.start();
        long deadline = System.currentTimeMillis() + 3_000;
        while (!s.bootstrapped.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(s.bootstrapped.get(), "start 应在独立线程执行 bootstrap");

        s.stop();
        assertTrue(s.shutdownCalled.get(), "stop 应触发 shutdown");
    }

    @Test
    @DisplayName("reloadConfig 取一份新配置（含运行目录覆盖）")
    void reloadConfigReturnsFresh() {
        TestStarter s = new TestStarter();
        var c = s.reloadConfig();
        assertNotNull(c);
        assertEquals("16", c.getString("hermitix.httpServer.scriptThreads", "?"),
            "应能读到 profile 配置");
    }

    @Test
    @DisplayName("start 幂等：重复调用直接返回")
    void startIdempotent() throws Exception {
        TestStarter s = new TestStarter();
        s.start();
        s.start();   // 第二次 running=true ⇒ 直接返回，不再起线程
        long deadline = System.currentTimeMillis() + 3_000;
        while (!s.bootstrapped.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(s.bootstrapped.get());
        s.stop();
    }

    @Test
    @DisplayName("无端口概念：stopPort/startPort 为空操作（不抛）")
    void portNoOps() {
        TestStarter s = new TestStarter();
        assertDoesNotThrow(() -> s.stopPort(1));
        assertDoesNotThrow(() -> s.startPort(1));
    }

    /**
     * **带池**的最小启动器：构造器里调 {@code initNettyResources}，好让 {@code startPoolTuning}
     * 有池可调（真正的池热调整测试用；前三个测试刻意不建池）。
     */
    private static class PooledStarter extends TestStarter {
        PooledStarter() {
            initNettyResources(1, 1);
        }
    }

    /**
     * 池参数热调整：改覆盖文件的 {@code scriptThreads} → 运行期**不重启**即生效。
     *
     * <p>这是《平台公共/06》§2.1 的核心承诺。单测只锁「配置变了 → 应用到池」这一半
     * （把 interval 压到 1s 以让 tuner 在本测内跑起来）；tuner 的**真进程**表现另由
     * {@code .tmp/tune_check2.py} 验过（日志见提交信息）。
     *
     * <p>overlay 走系统属性 {@code hermitix.config.overlay}，用**每测试唯一的临时文件**，
     * 故与其它并行测试互不干扰（不用共享的运行目录文件）。
     */
    @Test
    @DisplayName("改覆盖文件的 scriptThreads → 运行期热生效（不重启）")
    void poolThreadsHotTunedFromOverlay() throws Exception {
        Path dir = Files.createTempDirectory("hermitix-pool-tune");
        Path overlay = dir.resolve("application-httpServer.yaml");
        // interval=1s 让 tuner 在本测试内跑起来；scriptThreads: 8 是初值
        Files.writeString(overlay, "hermitix:\n  httpServer:\n    scanIntervalSeconds: 1\n"
            + "    scriptThreads: 8\n");
        String prop = ConfigLoader.OVERLAY_PROPERTY;
        String prev = System.getProperty(prop);
        System.setProperty(prop, overlay.toString());
        PooledStarter s = new PooledStarter();
        try {
            assertEquals(8, s.scriptExecutor.currentThreads(), "应读到 overlay 里的 8");
            s.start();                     // 起 tuner（1s 一拍）
            // 等 tuner 至少跑两轮（首拍是延迟 1s 后）
            Thread.sleep(2_500);

            // 改配置：线程数 8 → 24
            Files.writeString(overlay, "hermitix:\n  httpServer:\n    scanIntervalSeconds: 1\n"
                + "    scriptThreads: 24\n");
            long deadline = System.currentTimeMillis() + 6_000;
            int seen = s.scriptExecutor.currentThreads();
            while (seen != 24 && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
                seen = s.scriptExecutor.currentThreads();
            }
            assertEquals(24, seen, "改配置后应**运行期**热改成 24（不重启）");
        } finally {
            s.stop();                      // 内含 poolTuner.shutdownNow()，别漏（否则线程泄漏）
            if (prev == null) {
                System.clearProperty(prop);
            } else {
                System.setProperty(prop, prev);
            }
            Files.deleteIfExists(overlay);
            Files.deleteIfExists(dir);
        }
    }
}
