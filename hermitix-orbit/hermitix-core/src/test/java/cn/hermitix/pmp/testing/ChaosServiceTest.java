package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.ChaosService.RejectedException;
import cn.hermitix.pmp.testing.ChaosService.RejectedException.Reason;
import cn.hermitix.pmp.testing.ChaosService.Repository;
import cn.hermitix.pmp.testing.ChaosService.RunRecord;
import cn.hermitix.pmp.testing.ChaosService.Scenario;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChaosServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private ChaosService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Scenario> scenarios = new LinkedHashMap<>();
        private final Map<String, List<RunRecord>> runs = new LinkedHashMap<>();

        @Override
        public Optional<Scenario> findScenario(String code) {
            return Optional.ofNullable(scenarios.get(code));
        }

        @Override
        public void putScenario(Scenario scenario) {
            scenarios.put(scenario.code(), scenario);
        }

        @Override
        public List<RunRecord> runs(String scenarioCode) {
            return List.copyOf(runs.getOrDefault(scenarioCode, List.of()));
        }

        @Override
        public void putRun(RunRecord run) {
            runs.computeIfAbsent(run.scenarioCode(), k -> new ArrayList<>()).add(run);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new ChaosService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("反例：不存在故障模板拒绝（TEMPLATE_NOT_FOUND——白名单外）")
    void unknownTemplateRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.createScenario("SC-1", "x", "MAGNET_STORM",
                        "指标", "假设", List.of("NODE-1"), "条件", "zhangqm"));
        assertEquals(Reason.TEMPLATE_NOT_FOUND, failure.reason());
    }

    @Test
    @DisplayName("反例：稳态指标与验证假设未声明拒绝执行（HYPOTHESIS_REQUIRED 前置闸门）")
    void hypothesisRequired() throws Exception {
        service.createScenario("SC-2", "未声明场景", "CPU_STRESS", null, null,
                List.of("NODE-1"), "条件", "zhangqm");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.start("SC-2/run-1", "SC-2", "NODE-1"));
        assertEquals(Reason.HYPOTHESIS_REQUIRED, failure.reason());
    }

    @Test
    @DisplayName("反例：注入节点超出爆炸半径拒（NODE_NOT_IN_RADIUS）")
    void radiusEnforced() throws Exception {
        service.createScenario("SC-3", "完整场景", "CPU_STRESS", "P99<500ms",
                "服务可降级不崩溃", List.of("NODE-1"), "错误率>50%", "zhangqm");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.start("SC-3/run-1", "SC-3", "NODE-99"));
        assertEquals(Reason.NODE_NOT_IN_RADIUS, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：开始→完成留痕；中止回滚留痕；终态再中止拒")
    void runLifecycle() throws Exception {
        service.createScenario("SC-4", "完整场景", "LATENCY_INJECT", "P99<500ms",
                "服务可降级", List.of("NODE-1"), "错误率>50%", "zhangqm");
        RunRecord run = service.start("SC-4/run-1", "SC-4", "NODE-1");
        assertEquals("RUNNING", run.state());
        // 中止回滚留痕
        RunRecord aborted = service.abort("SC-4/run-1", "已回滚注入");
        assertEquals("ABORTED", aborted.state());
        assertEquals("已回滚注入", aborted.rollbackNote());
        // 终态再中止拒
        RejectedException again = assertThrows(RejectedException.class,
                () -> service.abort("SC-4/run-1", "x"));
        assertEquals(Reason.ILLEGAL_TRANSITION, again.reason());
        // 留痕：历史含 RUNNING＋ABORTED 两条
        assertEquals(2, service.runs("SC-4").size());
    }

    @Test
    @DisplayName("正例：完成留痕（RUNNING→COMPLETED 注入结果）")
    void completeFlow() throws Exception {
        service.createScenario("SC-5", "完整场景", "KILL_PROCESS", "可用性>99%",
                "自动恢复", List.of("NODE-2"), "不可恢复即中止", "zhangqm");
        service.start("SC-5/run-1", "SC-5", "NODE-2");
        RunRecord done = service.complete("SC-5/run-1", "稳态保持，假设验证通过");
        assertEquals("COMPLETED", done.state());
        assertTrue(done.injectionResult().contains("假设验证通过"));
    }
}
