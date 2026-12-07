package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.UiTestService.UiCaseVersion;
import cn.hermitix.pmp.testing.UiTestService.UiRun;
import cn.hermitix.pmp.testing.UiTestService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UiTestServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private UiTestService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Map<Integer, UiCaseVersion>> cases = new LinkedHashMap<>();
        private final Map<String, List<UiRun>> runs = new LinkedHashMap<>();
        private final Map<String, UiTestService.VisualBaseline> baselines = new LinkedHashMap<>();

        private String baselineKey(String caseCode, String breakpoint) {
            return caseCode + "/" + breakpoint;
        }

        @Override
        public Optional<UiCaseVersion> findCase(String code, int version) {
            return Optional.ofNullable(cases.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return cases.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putCase(UiCaseVersion uiCase) {
            cases.computeIfAbsent(uiCase.code(), k -> new LinkedHashMap<>())
                    .put(uiCase.version(), uiCase);
        }

        @Override
        public List<UiRun> runs(String caseCode) {
            return List.copyOf(runs.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putRun(UiRun run) {
            runs.computeIfAbsent(run.caseCode(), k -> new ArrayList<>()).add(run);
        }

        @Override
        public Optional<UiTestService.VisualBaseline> findBaseline(String caseCode, String breakpoint) {
            return Optional.ofNullable(baselines.get(baselineKey(caseCode, breakpoint)));
        }

        @Override
        public void putBaseline(UiTestService.VisualBaseline baseline) {
            baselines.put(baselineKey(baseline.caseCode(), baseline.breakpoint()), baseline);
        }
    }

    @BeforeEach
    void setUp() {
        service = new UiTestService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：UI 用例版本 append-only＋版本可反查")
    void uiCaseVersioned() {
        UiCaseVersion v1 = service.saveUiCase("UI-1", "E2E", "script-v1", "zhangqm");
        UiCaseVersion v2 = service.saveUiCase("UI-1", "E2E", "script-v2", "zhangqm");
        assertEquals(1, v1.version());
        assertEquals(2, v2.version());
        assertEquals("script-v1", service.uiCaseVersion("UI-1", 1).orElseThrow().script());
    }

    @Test
    @DisplayName("正例：驱动执行锚定用例版本＋断言明细（结果可追溯）；未登记拒")
    void runTracesVersion() throws Exception {
        service.saveUiCase("UI-2", "E2E", "s", "zhangqm");
        UiRun run = service.runUi("UR-1", "UI-2", "E2E", "PASSED", "step1=ok;step2=ok");
        assertEquals(1, run.caseVersion());
        assertEquals("step1=ok;step2=ok", run.assertionDetail());
        assertEquals(1, repository.runs("UI-2").size());
        assertThrows(UiTestService.RejectedException.class,
                () -> service.runUi("UR-2", "UI-NO", "E2E", "PASSED", ""));
    }

    @Test
    @DisplayName("视觉基线：首跑即建基线；一致 MATCHED；不一致 VISUAL_MISMATCH 拒")
    void visualBaselineLifecycle() throws Exception {
        service.saveUiCase("UI-3", "E2E", "s", "zhangqm");
        // 首跑建基线
        assertEquals("BASELINE_CREATED", service.compareVisual("UI-3", "desktop", "sha-a"));
        // 一致 MATCHED
        assertEquals("MATCHED", service.compareVisual("UI-3", "desktop", "sha-a"));
        // 不一致拒
        UiTestService.RejectedException mismatch = assertThrows(
                UiTestService.RejectedException.class,
                () -> service.compareVisual("UI-3", "desktop", "sha-b"));
        assertEquals(UiTestService.RejectedException.Reason.VISUAL_MISMATCH,
                mismatch.reason());
        // 重批基线后新值 MATCHED
        service.approveBaseline("UI-3", "desktop", "sha-b", "zhangqm");
        assertEquals("MATCHED", service.compareVisual("UI-3", "desktop", "sha-b"));
    }

    @Test
    @DisplayName("反例：断点独立（desktop/mobile 基线互不影响）")
    void breakpointsIndependent() throws Exception {
        service.saveUiCase("UI-4", "E2E", "s", "zhangqm");
        service.compareVisual("UI-4", "desktop", "sha-d");
        // mobile 首跑建自己的基线
        assertEquals("BASELINE_CREATED", service.compareVisual("UI-4", "mobile", "sha-m"));
        assertEquals("MATCHED", service.compareVisual("UI-4", "desktop", "sha-d"));
    }

    @Test
    @DisplayName("反例：未登记用例禁批基线（CASE_NOT_FOUND）")
    void baselineRequiresCase() {
        UiTestService.RejectedException failure = assertThrows(
                UiTestService.RejectedException.class,
                () -> service.approveBaseline("UI-NO", "desktop", "sha", "zhangqm"));
        assertEquals(UiTestService.RejectedException.Reason.CASE_NOT_FOUND, failure.reason());
    }
}
