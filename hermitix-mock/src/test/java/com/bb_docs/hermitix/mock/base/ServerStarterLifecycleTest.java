package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.http.HttpServerStarter;
import com.bb_docs.hermitix.mock.server.job.JobServerStarter;
import com.bb_docs.hermitix.mock.server.mq.MqServerStarter;
import com.bb_docs.hermitix.mock.server.war.WarServerStarter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 装配胶水的轻量生命周期：各 Starter 构造即读默认配置、{@code stop()} 释放资源。
 * 不绑端口、不起真实服务——只验证构造与停止路径（此前仅被端到端冒烟覆盖，jacoco 不计）。
 *
 * <p>各 profile 的 scriptDir 指到临时目录，避免扫/建仓库自带的 scripts/*。
 */
class ServerStarterLifecycleTest {

    @TempDir
    Path tmp;

    private void pointScriptDir(String profile) {
        System.setProperty("hermitix." + profile + ".scriptDir", tmp.resolve(profile).toString());
    }

    @AfterEach
    void clearProps() {
        for (String p : List.of("httpServer", "tcpServer", "mqServer", "jobServer", "warServer", "proxyServer")) {
            System.clearProperty("hermitix." + p + ".scriptDir");
        }
        System.clearProperty("hermitix.log.mode");
    }

    @Test
    @DisplayName("构造读默认值 + stop 释放（HTTP/MQ/JOB/WAR）")
    void constructAndStop() {
        pointScriptDir("httpServer");
        HttpServerStarter http = new HttpServerStarter();
        try {
            assertEquals(11000, http.port(), "HTTP 默认端口 11000");
            assertNotNull(http.scriptEngine(), "HTTP 必须有脚本引擎");
        } finally {
            http.stop();
        }

        pointScriptDir("mqServer");
        MqServerStarter mq = new MqServerStarter();
        try {
            assertTrue(mq.portStates().isEmpty(), "MQ 无端口概念，端口清单为空");
            assertNotNull(mq.scriptEngine(), "MQ 必须有脚本引擎");
        } finally {
            mq.stop();
        }

        pointScriptDir("jobServer");
        JobServerStarter job = new JobServerStarter();
        try {
            assertTrue(job.jobStates().isEmpty(), "未调度时任务清单为空");
        } finally {
            job.stop();
        }

        pointScriptDir("warServer");
        WarServerStarter war = new WarServerStarter();
        try {
            assertTrue(war.warStates().isEmpty(), "未部署时 war 清单为空");
            assertNotNull(war.scriptEngine(), "WAR 用 NullScriptEngine 满足基类契约");
        } finally {
            war.stop();
        }
    }

    @Test
    @DisplayName("HTTP 端口覆盖构造：HttpServerStarter(port) 采用覆盖值")
    void httpPortOverride() {
        pointScriptDir("httpServer");
        HttpServerStarter http = new HttpServerStarter(12345);
        try {
            assertEquals(12345, http.port());
        } finally {
            http.stop();
        }
    }

    @Test
    @DisplayName("stop 幂等：重复 stop 不抛")
    void stopIsIdempotent() {
        pointScriptDir("jobServer");
        JobServerStarter job = new JobServerStarter();
        assertDoesNotThrow(() -> {
            job.stop();
            job.stop();
        });
    }

    /**
     * 装配：Starter 必须把自己创建的 Metrics 注入脚本引擎。
     *
     * <p>这是 `/metrics` 僵尸序列修复的**真实装配路径**（`GroupMetricsLifecycleTest` 只验证了
     * 引擎拿到 Metrics 后的行为，没验证 Starter 真的会注入）。漏注入不会报错、只是静默
     * 少删僵尸序列——所以必须由测试钉住，否则将来重构 Starter 时容易悄悄丢掉这行。
     */
    @Test
    @DisplayName("装配：Starter 把 Metrics 注入脚本引擎（四协议）")
    void starterInjectsMetricsIntoEngine() {
        for (var profile : List.of("httpServer", "tcpServer", "mqServer", "jobServer")) {
            pointScriptDir(profile);
            var starter = switch (profile) {
                case "httpServer" -> new HttpServerStarter();
                case "tcpServer" -> new com.bb_docs.hermitix.mock.server.tcp.TcpServerStarter();
                case "mqServer" -> new MqServerStarter();
                default -> new JobServerStarter();
            };
            try {
                assertTrue(metricsIsInjected(starter.scriptEngine()),
                    profile + " 必须把 Metrics 注入脚本引擎，否则组卸载时僵尸序列不会被遗忘");
            } finally {
                starter.stop();
            }
        }
    }

    /** 引擎是否已拿到非 null 的 Metrics（反射私有字段；未注入则为 null）。 */
    private static boolean metricsIsInjected(com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine engine) {
        if (engine == null) {
            return false;
        }
        try {
            var f = com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine.class
                .getDeclaredField("metrics");
            f.setAccessible(true);
            return f.get(engine) != null;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("取不到 metrics 字段（改名/移除？装配断言需可验证）", e);
        }
    }
}
