package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.CaseService;
import cn.hermitix.pmp.testing.CaseService.CaseStep;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/** Q1-P3：testing 域 jpa 模式验证（装配＋H2 往返＋版本链 append-only 落库）。 */
@SpringBootTest(properties = {
        "hermitix.persistence.testing=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p3;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@TestPropertySource(properties = "spring.autoconfigure.exclude=")
class TestingJpaAdapterIT {

    @Autowired
    private TestingJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：testing 域 H2 往返（用例＋版本链 append-only）")
    void h2RoundTrip() throws Exception {
        var service = new CaseService(adapter, Instant.parse("2026-12-07T10:00:00Z"));
        service.create("CASE-J", "JPA 示范", "M01", "PRJ-AP");
        service.createVersion("CASE-J", "v1", "zhangqm",
                List.of(new CaseStep(1, "打开", "显示")));
        service.createVersion("CASE-J", "v2", "lisi",
                List.of(new CaseStep(1, "打开", "显示"), new CaseStep(2, "提交", "成功")));
        // 版本链 append-only：两条版本可回溯
        assertEquals(2, adapter.versions("CASE-J").size());
        // 执行锚定 v2（执行前 0 条，执行后 1 条且 caseVersion=2）
        assertEquals(0, service.executionsOf("CASE-J").size());
        service.recordExecution("EX-J", "CASE-J",
                CaseService.ExecutionVerdict.PASSED, "zhangqm");
        assertEquals(1, service.executionsOf("CASE-J").size());
        assertEquals(2, adapter.executions("CASE-J").get(0).caseVersion());
        assertTrue(adapter.findCase("CASE-J").orElseThrow().isReferenced());
    }

    @Test
    @DisplayName("jpa 模式：CaseReviewService.ReviewPort 同适配器复用（同存储）")
    void reviewPortReuse() throws Exception {
        var reviewService = new cn.hermitix.pmp.testing.CaseReviewService(adapter, adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        reviewService.submit("CASE-J", "lisi");
        assertEquals(cn.hermitix.pmp.testing.CaseReviewService.ReviewStatus.IN_REVIEW,
                reviewService.reviewOf("CASE-J").orElseThrow().status());
    }
}
