package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.testing.PrecisionService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-52：精准测试域 jpa 模式 H2 往返（推荐生成/采纳 round-trip——CSV 空串守卫判据复用）。
 */
@SpringBootTest(properties = "hermitix.persistence.precision=jpa")
class PrecisionJpaAdapterIT {

    @Autowired
    private PrecisionJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：精准测试域 H2 往返（生成/采纳/CSV 反序列化 round-trip）")
    void precisionRoundTrip() throws Exception {
        var service = new PrecisionService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 推荐（changeRef 锚定变更；caseCodes CSV 序列化）
        service.generate("PR-J", "CR-J", List.of("CASE-J1", "CASE-J2"), "zhangqm",
                () -> true);  // 变更检测器恒真示例
        assertEquals(2, adapter.find("PR-J").orElseThrow().caseCodes().size());
        // 采纳
        service.adopt("PR-J", "lisi");
        assertEquals(PrecisionService.RecommendationStatus.ADOPTED,
                adapter.find("PR-J").orElseThrow().status());
    }

    @Test
    @DisplayName("回归：csvToSet 空串守卫（QA-45 真实缺陷判据复用——空集反序列化不含空串）")
    void csvEmptyGuard() {
        // 空用例集 round-trip（守卫缺失时 Set 会多一个 "" 元素）
        adapter.put(new PrecisionService.Recommendation("PR-EMPTY", "CR-EMPTY",
                List.of(), PrecisionService.RecommendationStatus.GENERATED,
                null, "zhangqm", null, null));
        assertEquals(0, adapter.find("PR-EMPTY").orElseThrow().caseCodes().size());
    }
}
