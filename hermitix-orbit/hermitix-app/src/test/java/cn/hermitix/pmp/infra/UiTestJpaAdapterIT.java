package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.UiTestService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-49：前端测试域 jpa 模式 H2 往返（用例版本/运行/视觉基线三聚合 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.uitest=jpa")
class UiTestJpaAdapterIT {

    @Autowired
    private UiTestJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：前端测试域 H2 往返（版本/运行/基线 round-trip）")
    void uiTestRoundTrip() throws Exception {
        var service = new UiTestService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 用例版本（复合键 code|version）
        service.saveUiCase("UC-J", "E2E", "click #btn", "zhangqm");
        assertEquals(1, adapter.latestVersion("UC-J"));
        assertEquals("click #btn", adapter.findCase("UC-J", 1).orElseThrow().script());
        // 运行
        service.runUi("RUN-J", "UC-J", "E2E", "PASS", "断言通过");
        assertEquals(1, adapter.runs("UC-J").size());
        // 视觉基线（复合键 upsert）
        service.approveBaseline("UC-J", "desktop", "sha-abc", "zhangqm");
        assertEquals("sha-abc", adapter.findBaseline("UC-J", "desktop")
                .orElseThrow().checksum());
        assertTrue(adapter.runs("UC-J").get(0).verdict().contains("通过")
                || adapter.runs("UC-J").get(0).verdict().contains("PASS"));
    }
}
