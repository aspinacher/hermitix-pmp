package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.mgmt.TraceabilityService;
import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-55：追溯域 jpa 模式 H2 往返（基线面委托＋评论落库 round-trip）。
 */
@SpringBootTest(properties = {
        // trace 适配器的基线面委托 RequirementBaselineJpaAdapter（同源复用禁二次实现），
        // 故 trace=jpa 必须同时开 requirement=jpa，否则基线面 bean 缺失 → 上下文装配失败。
        "hermitix.persistence.trace=jpa",
        "hermitix.persistence.requirement=jpa",
})
class TraceJpaAdapterIT {

    @Autowired
    private TraceJpaAdapter adapter;

    @Autowired
    private RequirementBaselineJpaAdapter baselineAdapter;

    @Test
    @DisplayName("jpa 模式：追溯域 H2 往返（基线面委托/评论落库 round-trip）")
    void traceRoundTrip() throws Exception {
        var baselineService = new RequirementBaselineService(baselineAdapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 经基线面造需求＋基线（同源复用验证）
        baselineService.createRequirement("FR-T", "追溯需求",
                RequirementBaselineService.RequirementLevel.P2, "zhangqm");
        assertEquals(1, adapter.requirements().size());
        // 评论落库→回读
        adapter.putComment(new TraceabilityService.ReviewComment("TC-J", "FR-T",
                "REQUIREMENT", "lisi", "追溯评论", Instant.parse("2026-12-07T10:05:00Z"), false));
        assertEquals(1, adapter.comments().size());
        assertEquals("追溯评论", adapter.comments().get(0).content());
    }
}
