package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.AutomationService.AutoRun;
import cn.hermitix.pmp.testing.AutomationService.SpecVersion;
import cn.hermitix.pmp.testing.AutomationService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AutomationServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private AutomationService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Map<Integer, SpecVersion>> specs = new LinkedHashMap<>();
        private final Map<String, List<AutoRun>> runs = new LinkedHashMap<>();
        private final Set<String> flaky = new HashSet<>();
        private final Map<String, String> flakyNotes = new LinkedHashMap<>();

        @Override
        public Optional<SpecVersion> findSpec(String code, int version) {
            return Optional.ofNullable(specs.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return specs.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putSpec(SpecVersion spec) {
            specs.computeIfAbsent(spec.code(), k -> new LinkedHashMap<>())
                    .put(spec.version(), spec);
        }

        @Override
        public List<AutoRun> runs(String specCode) {
            return List.copyOf(runs.getOrDefault(specCode, List.of()));
        }

        @Override
        public void putRun(AutoRun run) {
            runs.computeIfAbsent(run.specCode(), k -> new ArrayList<>()).add(run);
        }

        @Override
        public boolean flakyMarked(String specCode) {
            return flaky.contains(specCode);
        }

        @Override
        public void markFlaky(String specCode, String note) {
            flaky.add(specCode);
            flakyNotes.put(specCode, note);
        }
    }

    private static final class InMemoryDefectRepository implements DefectService.Repository {
        private final Map<String, DefectService.Defect> data = new LinkedHashMap<>();

        @Override
        public Optional<DefectService.Defect> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(DefectService.Defect defect) {
            data.put(defect.code(), defect);
        }

        @Override
        public List<DefectService.Defect> defects() {
            return List.copyOf(data.values());
        }

        @Override
        public void putEvidence(DefectService.Evidence evidence) {
        }

        @Override
        public List<DefectService.Evidence> evidences(String defectCode) {
            return List.of();
        }
    }

    @BeforeEach
    void setUp() {
        service = new AutomationService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：规格版本 append-only＋版本可反查")
    void specVersioned() throws Exception {
        SpecVersion v1 = service.saveSpec("AS-1", "junit", "script-v1", "PRJ-AP", "zhangqm");
        SpecVersion v2 = service.saveSpec("AS-1", "junit", "script-v2", "PRJ-AP", "zhangqm");
        assertEquals(1, v1.version());
        assertEquals(2, v2.version());
        assertEquals("script-v1", service.specVersion("AS-1", 1).orElseThrow().script());
    }

    @Test
    @DisplayName("正例：领域执行锚定规格版本＋触发方式；记录自持")
    void runAnchorsSpec() throws Exception {
        service.saveSpec("AS-2", "junit", "s", "PRJ-AP", "zhangqm");
        AutoRun run = service.run("AR-1", "AS-2", "SCHEDULED", "PASSED", "retry=2", 1);
        assertEquals(1, run.specVersion());
        assertEquals("SCHEDULED", run.trigger());
        assertEquals(1, repository.runs("AS-2").size());
        // 未登记规格执行拒
        assertThrows(AutomationService.RejectedException.class,
                () -> service.run("AR-2", "AS-NO", "MANUAL", "PASSED", "", 1));
    }

    @Test
    @DisplayName("反例：连续 3 次失败自动标记 flaky 隔离（重试策略留痕）")
    void flakyIsolation() throws Exception {
        service.saveSpec("AS-3", "junit", "s", "PRJ-AP", "zhangqm");
        service.run("AR-3", "AS-3", "MANUAL", "FAILED", "retry=2", 1);
        service.run("AR-4", "AS-3", "MANUAL", "FAILED", "retry=2", 1);
        assertTrue(repository.flakyMarked("AS-3") == false);  // 2 次未达阈值
        AutoRun third = service.run("AR-5", "AS-3", "MANUAL", "FAILED", "retry=2", 1);
        assertEquals("已隔离（flaky）", third.flakyNote());  // 第 3 次触发隔离
        assertTrue(repository.flakyMarked("AS-3"));
        assertEquals("retry=2", third.retryPolicy());  // 重试策略留痕
    }

    @Test
    @DisplayName("正例：失败转缺陷（复用 QA-15 口径——保留来源规格+版本）")
    void failureToDefect() throws Exception {
        service.saveSpec("AS-4", "junit", "s", "PRJ-AP", "zhangqm");
        InMemoryDefectRepository defectRepo = new InMemoryDefectRepository();
        DefectService defectService = new DefectService(defectRepo,
                Instant.parse("2026-12-07T10:00:00Z"));
        DefectService.Defect defect = service.toDefect(defectService, "DF-A", "AS-4",
                "自动化失败", "PRJ-AP", "zhangqm");
        assertEquals("AS-4/v1", defect.sourceCase());  // 来源保留（规格+版本）
    }

    @Test
    @DisplayName("趋势统计原始数据：执行历史可回放（PASSED/FAILED 计数）")
    void trendData() throws Exception {
        service.saveSpec("AS-5", "junit", "s", "PRJ-AP", "zhangqm");
        service.run("AR-6", "AS-5", "MANUAL", "PASSED", "", 1);
        service.run("AR-7", "AS-5", "MANUAL", "FAILED", "", 1);
        long passed = service.runs("AS-5").stream()
                .filter(r -> "PASSED".equals(r.verdict())).count();
        assertEquals(1, passed);
    }
}
