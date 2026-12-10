package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.CaseService.CaseStatus;
import cn.hermitix.pmp.testing.CaseService.CaseStep;
import cn.hermitix.pmp.testing.CaseService.CaseVersion;
import cn.hermitix.pmp.testing.CaseService.ExecutionRecord;
import cn.hermitix.pmp.testing.CaseService.ExecutionVerdict;
import cn.hermitix.pmp.testing.CaseService.RejectedException;
import cn.hermitix.pmp.testing.CaseService.RejectedException.Reason;
import cn.hermitix.pmp.testing.CaseService.Repository;
import cn.hermitix.pmp.testing.CaseService.TestCase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CaseServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private CaseService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, TestCase> cases = new LinkedHashMap<>();
        private final Map<String, List<CaseVersion>> versions = new LinkedHashMap<>();
        private final Map<String, List<ExecutionRecord>> executions = new LinkedHashMap<>();

        @Override
        public List<TestCase> cases() {
            return List.copyOf(cases.values());
        }

        @Override
        public Optional<TestCase> findCase(String code) {
            return Optional.ofNullable(cases.get(code));
        }

        @Override
        public void putCase(TestCase testCase) {
            cases.put(testCase.code(), testCase);
        }

        @Override
        public List<CaseVersion> versions(String caseCode) {
            return List.copyOf(versions.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putVersion(CaseVersion version) {
            List<CaseVersion> list = versions.computeIfAbsent(version.caseCode(),
                    k -> new ArrayList<>());
            list.removeIf(v -> v.version() == version.version());
            list.add(version);
            list.sort((a, b) -> Integer.compare(a.version(), b.version()));
        }

        @Override
        public List<ExecutionRecord> executions(String caseCode) {
            return List.copyOf(executions.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putExecution(ExecutionRecord record) {
            executions.computeIfAbsent(record.caseCode(), k -> new ArrayList<>()).add(record);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new CaseService(repository, NOW);
        service.create("CASE-01", "登录-正确口令", "M01", "PRJ-AP");
        service.createVersion("CASE-01", "初版", "zhangqm",
                List.of(new CaseStep(1, "打开登录页", "显示表单"),
                        new CaseStep(2, "输口令", "进入首页")));
    }

    @Test
    @DisplayName("正例：版本链 append-only＋currentVersion 前移")
    void versionChainAppends() throws Exception {
        assertEquals(1, service.versions("CASE-01").size());
        CaseVersion v2 = service.createVersion("CASE-01", "补步骤", "lisi",
                List.of(new CaseStep(1, "打开登录页", "显示表单"),
                        new CaseStep(2, "输口令", "进入首页"),
                        new CaseStep(3, "登出", "回到登录页")));
        assertEquals(2, v2.version());
        assertEquals(2, repository.findCase("CASE-01").orElseThrow().currentVersion());
        assertEquals(2, service.versions("CASE-01").size());  // 旧版仍在
    }

    @Test
    @DisplayName("正例：版本差异 added/removed（可回溯的读侧）")
    void diffComputesDelta() throws Exception {
        service.createVersion("CASE-01", "改步骤2", "lisi",
                List.of(new CaseStep(1, "打开登录页", "显示表单")));
        Map<String, List<CaseStep>> d = service.diff("CASE-01", 1, 2);
        assertTrue(d.get("added").isEmpty());
        assertEquals(1, d.get("removed").size());
        assertEquals(2, d.get("removed").get(0).seq());
    }

    @Test
    @DisplayName("反例：差异的版本不存在即拒（VERSION_NOT_FOUND）")
    void diffRejectsMissingVersion() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.diff("CASE-01", 1, 99));
        assertEquals(Reason.VERSION_NOT_FOUND, failure.reason());
    }

    @Test
    @DisplayName("正例：恢复版本＝以旧版内容建新版（留痕，版本号递增不倒回）")
    void restoreKeepsChain() throws Exception {
        service.createVersion("CASE-01", "改坏", "lisi",
                List.of(new CaseStep(1, "打开登录页", "显示表单")));
        CaseVersion restored = service.restoreVersion("CASE-01", 1, "lisi");
        assertEquals(3, restored.version());
        assertEquals(2, restored.steps().size());
        assertEquals("恢复自 v1", restored.note());
        assertEquals(3, service.versions("CASE-01").size());
    }

    @Test
    @DisplayName("反例：被引用用例禁删；未引用删除＝归档禁物理抹除")
    void referencedCaseCannotBeDeleted() throws Exception {
        service.addReference("CASE-01", "PLAN-01");
        RejectedException referenced = assertThrows(RejectedException.class,
                () -> service.deleteCase("CASE-01"));
        assertEquals(Reason.REFERENCED_CASE, referenced.reason());
        service.create("CASE-02", "未引用", "M01", "PRJ-AP");
        service.deleteCase("CASE-02");
        assertEquals(CaseStatus.ARCHIVED,
                repository.findCase("CASE-02").orElseThrow().status());
    }

    @Test
    @DisplayName("反例：执行记录锚定当时版本（版本演进不回改历史回执）")
    void executionAnchorsVersion() throws Exception {
        service.recordExecution("EX-1", "CASE-01", ExecutionVerdict.PASSED, "zhangqm");
        service.createVersion("CASE-01", "v2", "lisi",
                List.of(new CaseStep(1, "打开登录页", "显示表单"),
                        new CaseStep(2, "输口令", "进入首页"),
                        new CaseStep(3, "登出", "回到登录页")));
        service.recordExecution("EX-2", "CASE-01", ExecutionVerdict.FAILED, "lisi");
        List<ExecutionRecord> records = service.executionsOf("CASE-01");
        assertEquals(2, records.size());
        assertEquals(1, records.get(0).caseVersion());  // 锚定当时 v1
        assertEquals(2, records.get(1).caseVersion());  // 锚定当时 v2
    }

    @Test
    @DisplayName("反例：步骤序号非正即拒（结构化步骤的值对象约束）")
    void stepSeqMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new CaseStep(0, "x", "y"));
    }

    @Test
    @DisplayName("反例：执行即引用——回执写入后用例禁删（FR-M10 引用源含执行记录）")
    void executionRegistersReference() throws Exception {
        service.create("CASE-09", "执行引用", "M01", "PRJ-AP");
        service.recordExecution("EX-9", "CASE-09", ExecutionVerdict.PASSED, "zhangqm");
        RejectedException referenced = assertThrows(RejectedException.class,
                () -> service.deleteCase("CASE-09"));
        assertEquals(Reason.REFERENCED_CASE, referenced.reason());
    }
}
