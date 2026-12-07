package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.CollaborationService.BoardCard;
import cn.hermitix.pmp.mgmt.CollaborationService.RejectedException;
import cn.hermitix.pmp.mgmt.CollaborationService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.CollaborationService.Repository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CollaborationServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private CollaborationService service;
    private InMemoryAuditRepository auditRepoRef;

    private static final class InMemoryAuditRepository implements AuditService.Repository {
        private final List<AuditService.AuditEntry> data = new ArrayList<>();

        @Override
        public List<AuditService.AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(AuditService.AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            return 0;
        }
    }

    private static final class InMemoryRepository implements Repository {
        private final Map<String, CollaborationService.Iteration> iterations = new HashMap<>();
        private final Map<String, List<BoardCard>> boards = new HashMap<>();
        private final List<CollaborationService.WorkHour> hours = new ArrayList<>();

        @Override
        public Optional<CollaborationService.Iteration> findIteration(String code) {
            return Optional.ofNullable(iterations.get(code));
        }

        @Override
        public void putIteration(CollaborationService.Iteration iteration) {
            iterations.put(iteration.code(), iteration);
        }

        @Override
        public List<CollaborationService.Iteration> iterations() {
            return List.copyOf(iterations.values());
        }

        @Override
        public void replaceBoard(String iterationCode, List<BoardCard> cards) {
            boards.put(iterationCode, List.copyOf(cards));
        }

        @Override
        public List<BoardCard> board(String iterationCode) {
            return List.copyOf(boards.getOrDefault(iterationCode, List.of()));
        }

        private final Map<String, String> minutes = new HashMap<>();

        @Override
        public void putMinutes(String meetingCode, String minutesDocCode) {
            minutes.put(meetingCode, minutesDocCode);
        }

        @Override
        public java.util.Optional<String> findMinutes(String meetingCode) {
            return java.util.Optional.ofNullable(minutes.get(meetingCode));
        }

        private final Map<String, CollaborationService.StickyNote> stickies = new HashMap<>();

        @Override
        public void putSticky(CollaborationService.StickyNote sticky) {
            stickies.put(sticky.id(), sticky);
        }

        @Override
        public Optional<CollaborationService.StickyNote> findSticky(String stickyId) {
            return Optional.ofNullable(stickies.get(stickyId));
        }

        private final List<CollaborationService.WorkReport> reportData = new ArrayList<>();

        @Override
        public void putReport(CollaborationService.WorkReport report) {
            reportData.add(report);
        }

        @Override
        public List<CollaborationService.WorkReport> reports() {
            return List.copyOf(reportData);
        }

        @Override
        public List<CollaborationService.StickyNote> stickiesByIteration(String iterationCode) {
            return stickies.values().stream()
                    .filter(s -> s.iterationCode().equals(iterationCode))
                    .sorted(java.util.Comparator.comparing(CollaborationService.StickyNote::pinned).reversed())
                    .toList();
        }

        @Override
        public void putWorkHour(CollaborationService.WorkHour hour) {
            hours.add(hour);
        }

        @Override
        public List<CollaborationService.WorkHour> workHours() {
            return List.copyOf(hours);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        auditRepoRef = new InMemoryAuditRepository();
        service = new CollaborationService(repository, new AuditService(auditRepoRef),
                Instant.parse("2026-12-07T10:00:00Z"));
        service.createIteration("IT-1", "迭代一");
    }

    @Test
    @DisplayName("反例：非法看板导入拒绝（迭代不符/标题空——INVALID_BOARD_IMPORT）；合格原子替换")
    void boardImportValidated() throws Exception {
        List<BoardCard> bad = List.of(new BoardCard("C-1", "IT-OTHER", "TODO", "x"));
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.importBoard("IT-1", bad));
        assertEquals(Reason.INVALID_BOARD_IMPORT, failure.reason());
        // 合格导入
        assertEquals(2, service.importBoard("IT-1", List.of(
                new BoardCard("C-1", "IT-1", "TODO", "卡A"),
                new BoardCard("C-2", "IT-1", "DONE", "卡B"))));
    }

    @Test
    @DisplayName("正例：进度统一口径（DONE/总数——服务端实算）；迭代不存在 NOT_FOUND")
    void progressUniform() throws Exception {
        service.importBoard("IT-1", List.of(
                new BoardCard("C-1", "IT-1", "DONE", "卡A"),
                new BoardCard("C-2", "IT-1", "TODO", "卡B"),
                new BoardCard("C-3", "IT-1", "DONE", "卡C")));
        assertEquals(2.0 / 3, service.progress("IT-1"), 0.001);
        RejectedException noBoard = assertThrows(RejectedException.class,
                () -> service.progress("IT-NO"));
        assertEquals(Reason.NOT_FOUND, noBoard.reason());
    }

    @Test
    @DisplayName("正例：迭代阶段单向流转（PLANNED→ACTIVE→DONE；跳级拒）")
    void iterationStageFlow() throws Exception {
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("IT-1", "DONE"));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        assertEquals("ACTIVE", service.transition("IT-1", "ACTIVE").stage());
        assertEquals("DONE", service.transition("IT-1", "DONE").stage());
    }

    @Test
    @DisplayName("正例：工时双维汇总（按迭代/按人员——sum=total 恒等式自检）；负工时拒")
    void workHoursSummary() throws Exception {
        // 隔离纪律：自建迭代（工时跨用例累积，断言相对值）
        service.createIteration("IT-ISO", "隔离迭代");
        service.logWork("W-1", "IT-ISO", "zhangqm", 4);
        service.logWork("W-2", "IT-ISO", "zhangqm", 2);
        service.logWork("W-3", "IT-ISO", "lisi", 3);
        assertEquals(9.0, service.workHoursByIteration().get("IT-ISO"), 0.001);  // 4+2+3=9（迭代维）
        assertEquals(3.0, service.workHoursByPerson().get("lisi"), 0.001);  // lisi 仅 W-3 一条（隔离锚点）
        assertEquals(6.0, service.workHoursByPerson().get("zhangqm"), 0.001);
        // 负工时拒
        RejectedException negative = assertThrows(RejectedException.class,
                () -> service.logWork("W-4", "IT-1", "zhangqm", -1));
        assertEquals(Reason.INVALID_BOARD_IMPORT, negative.reason());
    }

    @Test
    @DisplayName("正例：会议纪要关联留痕（经审计域五元组——操作留痕口径贯彻）")
    void attachMinutesAuditTrail() {
        service.attachMinutes("MEET-1", "DOC-MIN-1");
        // 留痕断言：审计仓有记录（fixture 持有 auditRepo 引用）
        org.junit.jupiter.api.Assertions.assertEquals(1, auditRepoRef.data.size());
    }

    @Test
    @DisplayName("正例：会议纪要关联后按会议反查（FR-M08「会议可关联纪要」查询面）")
    void minutesRoundTrip() {
        service.attachMinutes("MEET-2", "DOC-MIN-2");
        assertEquals(java.util.Optional.of("DOC-MIN-2"), service.minutesOf("MEET-2"));
        assertTrue(service.minutesOf("MEET-NO").isEmpty());
    }

    @Test
    @DisplayName("正反闭环：便签登记→内容空拒→置顶翻转（幂等）→列表置顶优先")
    void stickyLifecycle() throws Exception {
        service.createSticky("S-1", "IT-1", "随手记A", "zhangqm");
        service.createSticky("S-2", "IT-1", "随手记B", "lisi");
        // 内容空拒
        RejectedException empty = assertThrows(RejectedException.class,
                () -> service.createSticky("S-3", "IT-1", "  ", "zhangqm"));
        assertEquals(Reason.INVALID_BOARD_IMPORT, empty.reason());
        // 置顶翻转
        CollaborationService.StickyNote pinned = service.togglePin("S-2");
        assertTrue(pinned.pinned());
        // 列表置顶优先（S-2 pinned 在前）
        assertEquals("S-2", service.stickies("IT-1").get(0).id());
        // 再翻回（幂等翻转）
        CollaborationService.StickyNote unpinned = service.togglePin("S-2");
        org.junit.jupiter.api.Assertions.assertFalse(unpinned.pinned());
    }

    @Test
    @DisplayName("正例：工作汇报登记→按迭代查询→按人查询；内容空拒")
    void workReportFlow() throws Exception {
        service.createIteration("IT-R", "汇报迭代");
        service.logReport("WR-1", "IT-R", "zhangqm", "完成卡A");
        service.logReport("WR-2", "IT-R", "lisi", "联调通过");
        assertEquals(2, service.reports("IT-R").size());
        assertEquals(1, service.reportsByPerson("lisi").size());
        RejectedException empty = assertThrows(RejectedException.class,
                () -> service.logReport("WR-3", "IT-R", "zhangqm", "  "));
        assertEquals(Reason.INVALID_BOARD_IMPORT, empty.reason());
    }

    @Test
    @DisplayName("集成冒烟：迭代→看板→进度→纪要→便签→工时→汇报→导出全链贯通")
    void fullChainSmoke() throws Exception {
        service.createIteration("IT-SMOKE", "冒烟迭代");
        service.transition("IT-SMOKE", "ACTIVE");
        assertEquals(3, service.importBoard("IT-SMOKE", List.of(
                new BoardCard("C-1", "IT-SMOKE", "DONE", "卡A"),
                new BoardCard("C-2", "IT-SMOKE", "DONE", "卡B"),
                new BoardCard("C-3", "IT-SMOKE", "TODO", "卡C"))));
        assertEquals(2.0 / 3, service.progress("IT-SMOKE"), 0.001);
        service.attachMinutes("MEET-S", "DOC-MIN-S");
        assertEquals(java.util.Optional.of("DOC-MIN-S"), service.minutesOf("MEET-S"));
        service.createSticky("SK-S", "IT-SMOKE", "便签", "zhangqm");
        assertEquals(1, service.stickies("IT-SMOKE").size());
        service.logWork("W-S", "IT-SMOKE", "zhangqm", 6);
        assertEquals(6.0, service.workHoursByIteration().get("IT-SMOKE"), 0.001);
        service.logReport("WR-S", "IT-SMOKE", "zhangqm", "冒烟汇报");
        assertEquals(1, service.reports("IT-SMOKE").size());
        List<String> csv = service.exportBoardCsv("IT-SMOKE");
        assertEquals(4, csv.size());  // 表头＋3 卡
        assertTrue(csv.get(1).startsWith("C-1"));
    }
}
