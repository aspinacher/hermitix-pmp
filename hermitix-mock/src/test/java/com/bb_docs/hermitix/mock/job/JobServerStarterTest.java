package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.config.ConfigLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JobServerStarter 的轻量生命周期（对齐 TcpServerStarter/MqServerStarter 测试；
 * 真实任务调度行为由 JobIntegrationTest 覆盖）：
 * start→stop 全流程、重复 stop 幂等、jobStates 观测接口、引擎非空且为 JOB 专用类型。
 *
 * <p>脚本目录指向空临时目录（无任务 zip）——不触发任何调度，测试只走生命周期胶水。
 * stop 打断 bootstrap 线程的 join，scanTimer/scheduler 随之关闭。
 */
class JobServerStarterTest {

    @TempDir
    Path tmp;

    @AfterEach
    void clear() {
        System.clearProperty(ConfigLoader.OVERLAY_PROPERTY);
        System.clearProperty("hermitix.log.mode");
    }

    private JobServerStarter newStarterWithEmptyScripts() throws Exception {
        Path overlay = tmp.resolve("application-jobServer.yaml");
        Path scripts = Files.createDirectories(tmp.resolve("scripts").resolve("jobServer"));
        Files.writeString(overlay, """
            hermitix:
              jobServer:
                scriptDir: '%s'
                scanIntervalSeconds: 0
            """.formatted(scripts.toString().replace('\\', '/')));
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());
        return new JobServerStarter();
    }

    @Test
    @DisplayName("start → stop 全流程走通，重复 stop 幂等")
    void startThenStopIsIdempotent() throws Exception {
        JobServerStarter starter = newStarterWithEmptyScripts();
        starter.start();
        Thread.sleep(200);   // 给 bootstrap 线程跑完首次扫描（scanInterval=0 不起周期）
        starter.stop();
        starter.stop();   // 重复 stop 不抛（幂等）
    }

    @Test
    @DisplayName("jobStates 观测接口可用；引擎非空且为 JOB 专用类型")
    void observabilityAndEngineType() throws Exception {
        JobServerStarter starter = newStarterWithEmptyScripts();
        try {
            assertNotNull(starter.jobStates(), "jobStates 应可用（空目录 ⇒ 空清单也行）");
            assertTrue(starter.jobStates().isEmpty(), "空脚本目录不应有任务");
            assertNotNull(starter.scriptEngine(), "JOB 模式必须创建脚本引擎");
            assertTrue(starter.scriptEngine() instanceof com.bb_docs.hermitix.mock.server.engine.job.JobGroovyScriptEngine);
        } finally {
            starter.stop();
        }
    }
}
