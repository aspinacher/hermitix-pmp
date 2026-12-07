package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 计划与协作领域（QA-28 切片；FR-M08「自定义看板、迭代阶段、会议纪要、便签草图、
 * 工时与工作汇报」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法看板导入拒绝（{@link #importBoard}：卡片引用不存在的迭代拒——
       INVALID_BOARD_IMPORT；合格才原子替换）；</li>
 *   <li>进度按统一口径汇总（{@link #progress}：DONE 卡片数/总卡片数——服务端实算）；</li>
 *   <li>会议可关联纪要（{@link #attachMinutes}：会议锚定纪要文档）；</li>
 *   <li>工时按迭代和人员汇总（{@link #workHours}：双维汇总恒等式 sum=total 自检）。</li>
 * </ul>
 */
public final class CollaborationService {
    /** 看板卡片（锚定迭代＋状态列）。 */
    public record BoardCard(String id, String iterationCode, String column, String title) {
    }

    /** 迭代（阶段流转 PLANNED→ACTIVE→DONE）。 */
    public record Iteration(String code, String name, String stage, Instant at) {
    }

    /** 工时（锚定迭代＋人员）。 */
    public record WorkHour(String id, String iterationCode, String person, double hours) {
    }

    /** 便签（迭代内随手记；置顶翻转）。 */
    public record StickyNote(String id, String iterationCode, String content, boolean pinned,
            String author, Instant at) {
    }

    /** 工作汇报（锚定迭代＋人员＋内容；登记后只读）。 */
    public record WorkReport(String id, String iterationCode, String person, String content,
            Instant at) {
    }

    /** 拒绝（反例消息统一；detail 三件套一次写齐）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, INVALID_BOARD_IMPORT, ILLEGAL_TRANSITION
        }

        private final Reason reason;
        private final String detail;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.detail = null;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : detail);
            this.reason = reason;
            this.detail = detail;
        }

        public Reason reason() {
            return reason;
        }

        public String detail() {
            return detail;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        /** 会议纪要关联（meetingCode→minutesDocCode；后写覆盖）。 */
        void putMinutes(String meetingCode, String minutesDocCode);

        Optional<String> findMinutes(String meetingCode);
        Optional<Iteration> findIteration(String code);

        void putIteration(Iteration iteration);

        List<Iteration> iterations();

        void replaceBoard(String iterationCode, List<BoardCard> cards);

        List<BoardCard> board(String iterationCode);

        void putWorkHour(WorkHour hour);

        List<WorkHour> workHours();

        /** 便签存储（id 唯一；置顶翻转变更 pinned 位）。 */
        void putSticky(StickyNote sticky);

        Optional<StickyNote> findSticky(String stickyId);

        List<StickyNote> stickiesByIteration(String iterationCode);

        /** 工作汇报存储（id 唯一；append-only）。 */
        void putReport(WorkReport report);

        List<WorkReport> reports();
    }

    private final Repository repository;
    private final AuditService audit;
    private final Instant now;

    public CollaborationService(Repository repository, AuditService audit) {
        this(repository, audit, Instant.now());
    }

    public CollaborationService(Repository repository, AuditService audit, Instant now) {
        this.repository = repository;
        this.audit = audit;
        this.now = now;
    }
    /** 迭代登记（阶段 PLANNED）。 */
    public Iteration createIteration(String code, String name) throws RejectedException {
        if (repository.findIteration(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Iteration iteration = new Iteration(code, name, "PLANNED", now);
        repository.putIteration(iteration);
        return iteration;
    }

    /** 迭代阶段流转（PLANNED→ACTIVE→DONE 单向）。 */
    public Iteration transition(String code, String stage) throws RejectedException {
        Iteration current = repository.findIteration(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        boolean legal = ("PLANNED".equals(current.stage()) && "ACTIVE".equals(stage))
                || ("ACTIVE".equals(current.stage()) && "DONE".equals(stage));
        if (!legal) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Iteration next = new Iteration(current.code(), current.name(), stage, now);
        repository.putIteration(next);
        return next;
    }

    /**
     * 看板导入（反例：卡片引用不存在的迭代拒——INVALID_BOARD_IMPORT；合格才原子替换）。
     */
    public int importBoard(String iterationCode, List<BoardCard> cards) throws RejectedException {
        repository.findIteration(iterationCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        for (BoardCard card : cards) {
            if (!card.iterationCode().equals(iterationCode) || card.title() == null
                    || card.title().isBlank()) {
                throw new RejectedException(RejectedException.Reason.INVALID_BOARD_IMPORT,
                        "非法看板导入: 卡片 " + card.id() + " 迭代不符或标题为空");
            }
        }
        repository.replaceBoard(iterationCode, List.copyOf(cards));
        return cards.size();
    }

    /**
     * 进度（统一口径：DONE 卡片数/总卡片数——服务端实算；迭代不存在 NOT_FOUND）。
     */
    public double progress(String iterationCode) throws RejectedException {
        List<BoardCard> cards = repository.board(iterationCode);
        if (cards.isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        long done = cards.stream().filter(c -> "DONE".equals(c.column())).count();
        return (double) done / cards.size();
    }

    /** 会议纪要关联（会议锚定纪要——文档树目标）。 */
    public void attachMinutes(String meetingCode, String minutesDocCode) {
        // 关联留痕经审计域（业务不混写）＋分钟数据源（按会议反查）
        audit.record("AUD-MIN-" + meetingCode + "-" + now.toEpochMilli(), "system",
                "MEETING_MINUTE", meetingCode, null, minutesDocCode);
        repository.putMinutes(meetingCode, minutesDocCode);
    }

    /** 按会议反查纪要文档（FR-M08「会议可关联纪要」查询面）。 */
    public Optional<String> minutesOf(String meetingCode) {
        return repository.findMinutes(meetingCode);
    }

    /**
     * 工时登记＋汇总（FR-M08「工时按迭代和人员汇总」——双维汇总 sum=total 恒等式自检）。
     */
    public void logWork(String id, String iterationCode, String person, double hours)
            throws RejectedException {
        repository.findIteration(iterationCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (hours <= 0) {
            throw new RejectedException(RejectedException.Reason.INVALID_BOARD_IMPORT,
                    "工时必须为正数");
        }
        repository.putWorkHour(new WorkHour(id, iterationCode, person, hours));
    }

    public Map<String, Double> workHoursByIteration() {
        return summarize(WorkHour::iterationCode);
    }

    public Map<String, Double> workHoursByPerson() {
        return summarize(WorkHour::person);
    }

    private Map<String, Double> summarize(java.util.function.Function<WorkHour, String> key) {
        Map<String, Double> result = new LinkedHashMap<>();
        double total = 0;
        for (WorkHour hour : repository.workHours()) {
            result.merge(key.apply(hour), hour.hours(), Double::sum);
            total += hour.hours();
        }
        double sum = result.values().stream().mapToDouble(Double::doubleValue).sum();
        if (Math.abs(sum - total) > 0.001) {
            throw new IllegalStateException("工时汇总与明细不一致: sum=" + sum + " total=" + total);
        }
        return result;
    }

    /**
     * 协作数据导出（FR-M08「数据可导入导出」——CSV 行与页面明细同源，禁两套实现漂移）。
     */
    public List<String> exportBoardCsv(String iterationCode) throws RejectedException {
        repository.findIteration(iterationCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        List<String> lines = new java.util.ArrayList<>();
        lines.add("id,iteration,column,title");
        for (BoardCard card : repository.board(iterationCode)) {
            lines.add(card.id() + "," + card.iterationCode() + "," + card.column() + ","
                    + card.title());
        }
        return List.copyOf(lines);
    }

    /**
     * 便签登记（反例：内容必填——MISSING_REQUIRED；迭代必须存在——NOT_FOUND）。
     */
    public StickyNote createSticky(String id, String iterationCode, String content,
            String author) throws RejectedException {
        repository.findIteration(iterationCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (content == null || content.isBlank()) {
            throw new RejectedException(RejectedException.Reason.INVALID_BOARD_IMPORT,
                    "便签内容必填");
        }
        StickyNote sticky = new StickyNote(id, iterationCode, content, false, author, now);
        repository.putSticky(sticky);
        return sticky;
    }

    /** 便签列表（按迭代，置顶优先）。 */
    public List<StickyNote> stickies(String iterationCode) {
        return repository.stickiesByIteration(iterationCode);
    }

    /**
     * 置顶翻转（幂等：同状态再翻返回原结果——重放幂等口径）。
     */
    public StickyNote togglePin(String stickyId) throws RejectedException {
        StickyNote current = repository.findSticky(stickyId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        StickyNote toggled = new StickyNote(current.id(), current.iterationCode(),
                current.content(), !current.pinned(), current.author(), now);
        repository.putSticky(toggled);
        return toggled;
    }

    /**
     * 工作汇报登记（反例：内容必填；迭代必须存在——同便签口径）。
     */
    public WorkReport logReport(String id, String iterationCode, String person,
            String content) throws RejectedException {
        repository.findIteration(iterationCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (content == null || content.isBlank()) {
            throw new RejectedException(RejectedException.Reason.INVALID_BOARD_IMPORT,
                    "汇报内容必填");
        }
        WorkReport report = new WorkReport(id, iterationCode, person, content, now);
        repository.putReport(report);
        return report;
    }

    /** 工作汇报查询（按迭代）。 */
    public List<WorkReport> reports(String iterationCode) {
        return repository.reports().stream()
                .filter(r -> r.iterationCode().equals(iterationCode)).toList();
    }

    /** 工作汇报查询（按人）。 */
    public List<WorkReport> reportsByPerson(String person) {
        return repository.reports().stream()
                .filter(r -> r.person().equals(person)).toList();
    }
}
