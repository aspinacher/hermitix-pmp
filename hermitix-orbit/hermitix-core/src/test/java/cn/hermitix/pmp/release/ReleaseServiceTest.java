package cn.hermitix.pmp.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.release.ReleaseService.Acceptance;
import cn.hermitix.pmp.release.ReleaseService.AcceptanceItem;
import cn.hermitix.pmp.release.ReleaseService.CheckItem;
import cn.hermitix.pmp.release.ReleaseService.CheckSheet;
import cn.hermitix.pmp.release.ReleaseService.CheckStatus;
import cn.hermitix.pmp.release.ReleaseService.RejectedException;
import cn.hermitix.pmp.release.ReleaseService.RejectedException.Reason;
import cn.hermitix.pmp.release.ReleaseService.ReleaseOrder;
import cn.hermitix.pmp.release.ReleaseService.ReleaseStatus;
import cn.hermitix.pmp.release.ReleaseService.Repository;
import cn.hermitix.pmp.release.ReleaseService.SignVerdict;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReleaseServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private ReleaseService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, ReleaseOrder> releases = new LinkedHashMap<>();
        private final Map<String, CheckSheet> sheets = new LinkedHashMap<>();
        private final Map<String, Acceptance> acceptances = new LinkedHashMap<>();
        private final Map<String, Set<String>> retros = new LinkedHashMap<>();

        @Override
        public List<ReleaseOrder> releases() {
            return List.copyOf(releases.values());
        }

        @Override
        public Optional<ReleaseOrder> findRelease(String code) {
            return Optional.ofNullable(releases.get(code));
        }

        @Override
        public void putRelease(ReleaseOrder order) {
            releases.put(order.code(), order);
        }

        @Override
        public Optional<CheckSheet> findSheet(String releaseCode) {
            return Optional.ofNullable(sheets.get(releaseCode));
        }

        @Override
        public void putSheet(CheckSheet sheet) {
            sheets.put(sheet.releaseCode(), sheet);
        }

        @Override
        public List<Acceptance> acceptances(String releaseCode) {
            return acceptances.values().stream()
                    .filter(a -> a.releaseCode().equals(releaseCode)).toList();
        }

        @Override
        public Optional<Acceptance> findAcceptance(String code) {
            return Optional.ofNullable(acceptances.get(code));
        }

        @Override
        public void putAcceptance(Acceptance acceptance) {
            acceptances.put(acceptance.code(), acceptance);
        }

        @Override
        public List<String> retrospectives(String releaseCode) {
            return List.copyOf(retros.getOrDefault(releaseCode, Set.of()));
        }

        @Override
        public void putRetrospective(String releaseCode, String retroCode) {
            retros.computeIfAbsent(releaseCode, k -> new LinkedHashSet<>()).add(retroCode);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new ReleaseService(repository, NOW);
        service.create("REL-1", "v1.0.0", "prod", "PRJ-R1");
        service.createSheet("REL-1", List.of("CK-1", "CK-2"));
    }

    @Test
    @DisplayName("反例：未全勾禁放行（CHECK_INCOMPLETE）")
    void releaseBlockedWhenCheckIncomplete() throws Exception {
        service.confirm("REL-1", "CK-1", CheckStatus.PASSED, "zhangqm");
        RejectedException incomplete = assertThrows(RejectedException.class,
                () -> service.release("REL-1", "zhangqm"));
        assertEquals(Reason.CHECK_INCOMPLETE, incomplete.reason());
    }

    @Test
    @DisplayName("反例：有失败项禁放行（CHECK_FAILED）")
    void releaseBlockedWhenCheckFailed() throws Exception {
        service.confirm("REL-1", "CK-1", CheckStatus.PASSED, "zhangqm");
        service.confirm("REL-1", "CK-2", CheckStatus.FAILED, "zhangqm");
        RejectedException failed = assertThrows(RejectedException.class,
                () -> service.release("REL-1", "zhangqm"));
        assertEquals(Reason.CHECK_FAILED, failed.reason());
    }

    @Test
    @DisplayName("正例：全勾通过后放行；放行后检查单冻结（confirm 拒）")
    void releaseFreezesSheet() throws Exception {
        service.confirm("REL-1", "CK-1", CheckStatus.PASSED, "zhangqm");
        service.confirm("REL-1", "CK-2", CheckStatus.PASSED, "lisi");
        assertEquals(ReleaseStatus.RELEASED,
                service.release("REL-1", "zhangqm").status());
        RejectedException frozen = assertThrows(RejectedException.class,
                () -> service.confirm("REL-1", "CK-1", CheckStatus.FAILED, "wangwu"));
        assertEquals(Reason.RELEASE_NOT_DRAFT, frozen.reason());
    }

    @Test
    @DisplayName("反例：验收项未全过禁完成（ACCEPTANCE_INCOMPLETE）")
    void completionBlockedUntilAllAccepted() throws Exception {
        service.openAcceptance("AC-1", "REL-1", List.of("FR-M07", "FR-M08"));
        service.sign("AC-1", "FR-M07", SignVerdict.ACCEPTED, "customer");
        RejectedException incomplete = assertThrows(RejectedException.class,
                () -> service.completeAcceptance("AC-1"));
        assertEquals(Reason.ACCEPTANCE_INCOMPLETE, incomplete.reason());
        service.sign("AC-1", "FR-M08", SignVerdict.ACCEPTED, "customer");
        assertTrue(service.completeAcceptance("AC-1").completed());
    }

    @Test
    @DisplayName("反例：签收后只读（二次签收拒；reopen 后才可重签）")
    void signedItemReadonlyUntilReopen() throws Exception {
        service.openAcceptance("AC-2", "REL-1", List.of("FR-M07"));
        service.sign("AC-2", "FR-M07", SignVerdict.ACCEPTED, "customer");
        RejectedException readonly = assertThrows(RejectedException.class,
                () -> service.sign("AC-2", "FR-M07", SignVerdict.RETURNED, "customer"));
        assertEquals(Reason.SIGNED_ITEM_READONLY, readonly.reason());
        service.reopenItem("AC-2", "FR-M07");
        service.sign("AC-2", "FR-M07", SignVerdict.RETURNED, "customer");
        Acceptance after = repository.findAcceptance("AC-2").orElseThrow();
        assertEquals(SignVerdict.RETURNED, after.items().get(0).verdict());
    }

    @Test
    @DisplayName("反例：已完成验收单禁再签（ACCEPTANCE_COMPLETED）")
    void completedAcceptanceReadonly() throws Exception {
        service.openAcceptance("AC-3", "REL-1", List.of("FR-M07"));
        service.sign("AC-3", "FR-M07", SignVerdict.ACCEPTED, "customer");
        service.completeAcceptance("AC-3");
        RejectedException done = assertThrows(RejectedException.class,
                () -> service.sign("AC-3", "FR-M07", SignVerdict.RETURNED, "customer"));
        assertEquals(Reason.ACCEPTANCE_COMPLETED, done.reason());
    }

    @Test
    @DisplayName("正例：复盘可关联发布单（linkRetrospective 双向可查）")
    void retrospectiveLinkable() throws Exception {
        service.linkRetrospective("REL-1", "RET-1");
        service.linkRetrospective("REL-1", "RET-2");
        assertEquals(List.of("RET-1", "RET-2"), service.retrospectives("REL-1"));
        RejectedException missing = assertThrows(RejectedException.class,
                () -> service.linkRetrospective("REL-NO", "RET-3"));
        assertEquals(Reason.NOT_FOUND, missing.reason());
    }
}
