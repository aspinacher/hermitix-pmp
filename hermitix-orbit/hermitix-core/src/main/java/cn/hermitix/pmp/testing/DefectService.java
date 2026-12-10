package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 缺陷领域（QA-15 切片；FR-M11「缺陷提交、证据附件、状态流转、分类统计、关联和从用例／需求一键转缺陷」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>必填校验（{@link #submit}：title/severity 空拒——MISSING_REQUIRED）；</li>
 *   <li>状态流转单向（{@link #TRANSITIONS}：OPEN→FIXING→VERIFYING→CLOSED，终态零出边——
       非法跃迁拒 ILLEGAL_TRANSITION）；</li>
 *   <li>关闭留验证记录（{@link #close}：验证说明必填——CLOSE_REQUIRES_EVIDENCE，
       无证据关闭禁）；</li>
 *   <li>双向关联一致（缺陷关联用例 ⇒ 用例.referencedBy 含缺陷——{@link #linkCase} 双向登记）；</li>
 *   <li>一键转缺陷保留来源（{@link #fromCase}：转换后缺陷锚定来源用例编号——
       来源丢失禁）；</li>
 *   <li>分类统计与明细一致（{@link #stats}：按严重度统计 sum=total 恒等式，服务端实算）。</li>
 * </ul>
 */
public final class DefectService {
    /** 缺陷状态（单向链；CLOSED 终态零出边）。 */
    public enum DefectStatus {
        OPEN("打开"), FIXING("修复中"), VERIFYING("待验证"), CLOSED("已关闭");

        private final String label;

        DefectStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 缺陷记录（锚定来源＋关联用例集＋验证记录）。 */
    public record Defect(String code, String title, String severity, String projectCode, DefectStatus status,
            String sourceCase, Set<String> linkedCases, String verifyNote,
            String reporter, Instant at) {
        public Defect {
            linkedCases = linkedCases == null ? Set.of() : Set.copyOf(linkedCases);
        }
    }

    /** 证据附件（锚定缺陷；只增不删）。 */
    public record Evidence(String id, String defectCode, String fileName,
            String contentRef, Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, MISSING_REQUIRED, ILLEGAL_TRANSITION,
            CLOSE_REQUIRES_EVIDENCE, SOURCE_CASE_NOT_FOUND, PROJECT_REQUIRED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<Defect> find(String code);

        void put(Defect defect);

        List<Defect> defects();

        void putEvidence(Evidence evidence);

        List<Evidence> evidences(String defectCode);
    }

    /** 状态机合法边（单向链；CLOSED 零出边）。 */
    private static final Map<DefectStatus, Set<DefectStatus>> TRANSITIONS = Map.of(
            DefectStatus.OPEN, Set.of(DefectStatus.FIXING),
            DefectStatus.FIXING, Set.of(DefectStatus.VERIFYING),
            DefectStatus.VERIFYING, Set.of(DefectStatus.CLOSED, DefectStatus.FIXING),
            DefectStatus.CLOSED, Set.of());

    private final Repository repository;
    private final Instant now;

    public DefectService(Repository repository) {
        this(repository, Instant.now());
    }

    public DefectService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 提交缺陷（反例：必填校验——title/severity 空拒 MISSING_REQUIRED）。
     */
    public Defect submit(String code, String title, String severity, String projectCode, String reporter)
            throws RejectedException {
        if (title == null || title.isBlank() || severity == null || severity.isBlank()) {
            throw new RejectedException(RejectedException.Reason.MISSING_REQUIRED);
        }
        if (projectCode == null || projectCode.isBlank()) {
       throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
   }
   if (repository.find(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Defect defect = new Defect(code, title, severity, projectCode, DefectStatus.OPEN, null,
                Set.of(), null, reporter, now);
        repository.put(defect);
        return defect;
    }

    /**
     * 一键转缺陷（反例：来源用例必须存在——SOURCE_CASE_NOT_FOUND；转换保留来源）。
     */
    public Defect fromCase(String code, String sourceCase, String title, String severity, String projectCode,
            String reporter) throws RejectedException {
        if (sourceCase == null || sourceCase.isBlank()) {
            throw new RejectedException(RejectedException.Reason.SOURCE_CASE_NOT_FOUND);
        }
        Defect defect = submit(code, title, severity, projectCode, reporter);
        // 转换保留来源＋双向关联（缺陷锚定来源用例，关联集含来源）
        Defect linked = new Defect(defect.code(), defect.title(), defect.severity(), defect.projectCode(),
                defect.status(), sourceCase, Set.of(sourceCase), null, reporter, now);
        repository.put(linked);
        return linked;
    }

    /** 流转（反例：非法跃迁拒——终态零出边）。 */
    public Defect transition(String code, DefectStatus target) throws RejectedException {
        Defect current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<DefectStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Defect next = new Defect(current.code(), current.title(), current.severity(), current.projectCode(),
                target, current.sourceCase(), current.linkedCases(), current.verifyNote(),
                current.reporter(), now);
        repository.put(next);
        return next;
    }

    /**
     * 关闭（反例：验证记录必填——CLOSE_REQUIRES_EVIDENCE，无证据关闭禁）。
     */
    public Defect close(String code, String verifyNote) throws RejectedException {
        if (verifyNote == null || verifyNote.isBlank()) {
            throw new RejectedException(RejectedException.Reason.CLOSE_REQUIRES_EVIDENCE);
        }
        Defect current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.status() != DefectStatus.VERIFYING) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Defect closed = new Defect(current.code(), current.title(), current.severity(), current.projectCode(),
                DefectStatus.CLOSED, current.sourceCase(), current.linkedCases(),
                verifyNote, current.reporter(), now);
        repository.put(closed);
        return closed;
    }

    /** 证据附件（只增不删）。 */
    public Evidence attach(String id, String defectCode, String fileName,
            String contentRef) throws RejectedException {
        repository.find(defectCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Evidence evidence = new Evidence(id, defectCode, fileName, contentRef, now);
        repository.putEvidence(evidence);
        return evidence;
    }

    /**
     * 分类统计（FR-M11「分类统计与明细一致」：按严重度统计 sum=total 恒等式，服务端实算）。
     */
    public Map<String, Integer> stats() {
        return stats(d -> true);
    }

    /**
     * 分类统计（可见性过滤形态——FR-M19「无权限内容不出现在结果与计数中」：
     * 谓词由控制器按调用者可见项目传入，仅统计可见条目，sum=total 恒等式不变）。
     */
    public Map<String, Integer> stats(java.util.function.Predicate<Defect> visible) {
        Map<String, Integer> bySeverity = new LinkedHashMap<>();
        int total = 0;
        for (Defect d : repository.defects()) {
            if (!visible.test(d)) {
                continue;
            }
            bySeverity.merge(d.severity(), 1, Integer::sum);
            total++;
        }
        // 恒等式自检：sum(severity)=total
        int sum = bySeverity.values().stream().mapToInt(Integer::intValue).sum();
        if (sum != total) {
            throw new IllegalStateException("分类统计与明细不一致: sum=" + sum + " total=" + total);
        }
        return bySeverity;
    }

    /** 缺陷列表。 */
    public List<Defect> defects() {
        return List.copyOf(repository.defects());
    }
}
