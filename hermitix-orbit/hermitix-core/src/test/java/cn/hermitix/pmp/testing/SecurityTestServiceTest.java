package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.SecurityTestService.RejectedException;
import cn.hermitix.pmp.testing.SecurityTestService.RejectedException.Reason;
import cn.hermitix.pmp.testing.SecurityTestService.Repository;
import cn.hermitix.pmp.testing.SecurityTestService.SecCaseVersion;
import cn.hermitix.pmp.testing.SecurityTestService.SecEvidence;
import cn.hermitix.pmp.testing.SecurityTestService.SecRun;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecurityTestServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private SecurityTestService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Map<Integer, SecCaseVersion>> cases = new LinkedHashMap<>();
        private final Map<String, List<SecRun>> runs = new LinkedHashMap<>();
        private final Map<String, SecRun> runIndex = new LinkedHashMap<>();
        private final Map<String, List<SecEvidence>> evidences = new LinkedHashMap<>();

        @Override
        public Optional<SecCaseVersion> findCase(String code, int version) {
            return Optional.ofNullable(cases.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return cases.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putCase(SecCaseVersion secCase) {
            cases.computeIfAbsent(secCase.code(), k -> new LinkedHashMap<>())
                    .put(secCase.version(), secCase);
        }

        @Override
        public List<SecRun> runs(String caseCode) {
            return List.copyOf(runs.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putRun(SecRun run) {
            runs.computeIfAbsent(run.caseCode(), k -> new ArrayList<>()).add(run);
            runIndex.put(run.id(), run);
        }

        @Override
        public Optional<SecRun> findRun(String runId) {
            return Optional.ofNullable(runIndex.get(runId));
        }

        @Override
        public void putEvidence(SecEvidence evidence) {
            evidences.computeIfAbsent(evidence.runId(), k -> new ArrayList<>()).add(evidence);
        }

        @Override
        public List<SecEvidence> evidences(String runId) {
            return List.copyOf(evidences.getOrDefault(runId, List.of()));
        }
    }

    @BeforeEach
    void setUp() {
        service = new SecurityTestService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：安全用例版本 append-only＋版本可反查")
    void caseVersioned() {
        SecCaseVersion v1 = service.saveCase("SEC-1", "BROWSER", "s1", "zhangqm");
        SecCaseVersion v2 = service.saveCase("SEC-1", "API", "s2", "zhangqm");
        assertEquals(1, v1.version());
        assertEquals(2, v2.version());
        assertEquals("s1", service.caseVersion("SEC-1", 1).orElseThrow().script());
    }

    @Test
    @DisplayName("正例：执行锚定用例版本＋载体白名单（记录自持可反查）；未登记拒")
    void runTracesVersion() throws Exception {
        service.saveCase("SEC-2", "SCANNER", "s", "zhangqm");
        SecRun run = service.run("SR-1", "SEC-2", "SCANNER", "FAILED", "发现 SQL 注入点");
        assertEquals(1, run.caseVersion());
        assertEquals("发现 SQL 注入点", run.finding());
        assertEquals(1, repository.runs("SEC-2").size());
        assertThrows(RejectedException.class,
                () -> service.run("SR-2", "SEC-NO", "API", "PASSED", ""));
    }

    @Test
    @DisplayName("反例：孤立证据拒（锚定执行 id——RUN_NOT_FOUND）；锚定后可反查")
    void evidenceAnchorsRun() throws Exception {
        RejectedException orphan = assertThrows(RejectedException.class,
                () -> service.attach("SE-1", "SR-NO", "报告.pdf", "ref-1"));
        assertEquals(Reason.RUN_NOT_FOUND, orphan.reason());
        // 锚定后可反查
        service.saveCase("SEC-3", "API", "s", "zhangqm");
        SecRun run = service.run("SR-3", "SEC-3", "API", "FAILED", "越权访问");
        service.attach("SE-2", run.id(), "证据.pdf", "ref-2");
        assertEquals(1, service.evidences(run.id()).size());
    }

    @Test
    @DisplayName("反例：载体白名单外拒（IllegalArgumentException）")
    void carrierWhitelist() throws Exception {
        service.saveCase("SEC-4", "API", "s", "zhangqm");
        assertThrows(IllegalArgumentException.class,
                () -> service.run("SR-4", "SEC-4", "MANUAL", "PASSED", ""));
    }
}
