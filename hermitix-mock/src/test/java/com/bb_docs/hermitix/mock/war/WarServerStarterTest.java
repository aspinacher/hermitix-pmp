package com.bb_docs.hermitix.mock.server.war;

import com.bb_docs.hermitix.mock.server.config.ConfigLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * WarServerStarter 的配置解析（不启动 Tomcat）：ports 混合类型（数字/字符串/非法）宽容解析。
 */
class WarServerStarterTest {

    @TempDir
    Path tmp;

    @AfterEach
    void clear() {
        System.clearProperty(ConfigLoader.OVERLAY_PROPERTY);
        System.clearProperty("hermitix.log.mode");
    }

    @Test
    @DisplayName("warServer.ports 混合类型（数字/字符串/非法）解析不抛；未部署时清单为空")
    void portsParsingToleratesMixedTypes() throws Exception {
        Path overlay = tmp.resolve("application-warServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              warServer:
                warsDir: 'no-such-wars-dir'
                ports:
                  a: 18101
                  b: "18102"
                  c: "not-a-port"
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        WarServerStarter starter = new WarServerStarter();
        try {
            assertTrue(starter.warStates().isEmpty(), "未部署时 war 清单为空");
            assertNotNull(starter.scriptEngine(), "war 用 NullScriptEngine 满足基类契约");
        } finally {
            starter.stop();
        }
    }

    @Test
    @DisplayName("W-3 透传：对未运行的 war，stopWar/startWar 应转达 runner 的拒绝语义")
    void manualStartStopRejectsUnknownWar() throws Exception {
        Path overlay = tmp.resolve("application-warServer.yaml");
        Files.writeString(overlay, """
            hermitix:
              warServer:
                warsDir: 'no-such-wars-dir'
            """);
        System.setProperty(ConfigLoader.OVERLAY_PROPERTY, overlay.toString());

        WarServerStarter starter = new WarServerStarter();
        try {
            assertThrows(IllegalStateException.class, () -> starter.stopWar("ghost"),
                "对未运行的 war 手动停止应报错");
            assertThrows(IllegalStateException.class, () -> starter.startWar("ghost"),
                "对从未手动停止过的 war 手动启动应报错");
        } finally {
            starter.stop();
        }
        // W-3 的正向行为（停⇒清单可见⇒热扫描不拉起⇒重启复用端口）由 WarIntegrationTest.manualStopStart
        // 在 runner 层覆盖；此处只验 Starter 的透传与拒绝路径（不部署 Tomcat，保持轻量）。
    }
}
