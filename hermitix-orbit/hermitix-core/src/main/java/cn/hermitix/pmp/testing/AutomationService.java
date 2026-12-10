package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 自动化测试领域（QA-21 切片；FR-M21「规格登记、框架对接、触发方式与领域执行，
 * 回流结果与报告；识别并隔离不稳定用例，支持重试策略与趋势统计」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>规格版本可反查（{@link #saveSpec}：版本 append-only；{@link #specVersion} 反查）；</li>
 *   <li>执行记录自持（{@link #run}：锚定规格版本＋触发方式——禁无版本执行）；</li>
 *   <li>flaky 隔离（{@link #recordResult}：**连续 3 次失败自动标记 flaky**——
       FLAKY_ISOLATED；重试策略留痕 retryPolicy 随执行记录）；</li>
 *   <li>失败可转缺陷（{@link #toDefect}：复用 QA-15 DefectService.fromCase 口径——
       保留来源规格+版本）。</li>
 * </ul>
 */
public final class AutomationService {
    /** 规格版本（append-only；框架＋脚本内容锚定）。 */
    public record SpecVersion(String code, int version, String projectCode, String framework, String script,
            String author, Instant at) {
    }

    /** 自动化执行记录（锚定规格版本＋触发方式＋结果＋重试策略）。 */
    public record AutoRun(String id, String specCode, int specVersion, String trigger,
            String verdict, String retryPolicy, int attempt, String flakyNote,
            Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, SPEC_NOT_FOUND, DEFECT_SOURCE_MISSING, PROJECT_REQUIRED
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

    /** 触发方式白名单。 */
    public enum Trigger { MANUAL, SCHEDULED, EVENT }

    /** 存储端口。 */
    public interface Repository {
        Optional<SpecVersion> findSpec(String code, int version);

        int latestVersion(String code);

        void putSpec(SpecVersion spec);

        List<AutoRun> runs(String specCode);

        void putRun(AutoRun run);

        boolean flakyMarked(String specCode);

        void markFlaky(String specCode, String note);
    }

    private final Repository repository;
    private final Instant now;

    public AutomationService(Repository repository) {
        this(repository, Instant.now());
    }

    public AutomationService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 连续失败隔离阈值。 */
    static final int FLAKY_THRESHOLD = 3;

    /**
     * 规格登记（append-only：同 code 版本自增；版本可反查）。
     */
    public SpecVersion saveSpec(String code, String framework, String script, String projectCode, String author) throws RejectedException {
        if (projectCode == null || projectCode.isBlank()) {
            throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
        }
        int next = repository.latestVersion(code) + 1;
        SpecVersion spec = new SpecVersion(code, next, projectCode, framework, script, author, now);
        repository.putSpec(spec);
        return spec;
    }

    /** 规格版本反查。 */
    public Optional<SpecVersion> specVersion(String code, int version) {
        return repository.findSpec(code, version);
    }

    /**
     * 领域执行（反例：锚定规格当前版本＋触发方式白名单；执行记录自持）。
     */
    public AutoRun run(String id, String specCode, String trigger, String verdict,
            String retryPolicy, int attempt) throws RejectedException {
        int version = repository.latestVersion(specCode);
        if (version == 0) {
            throw new RejectedException(RejectedException.Reason.SPEC_NOT_FOUND);
        }
        Trigger.valueOf(trigger);  // 白名单校验（非法即 IllegalArgumentException）
        boolean failed = "FAILED".equals(verdict);
        // flaky 识别：连续 3 次失败自动标记隔离
        String flakyNote = null;
        if (failed) {
            long recentFailures = recentFailureStreak(specCode);
            if (recentFailures + 1 >= FLAKY_THRESHOLD
                    && !repository.flakyMarked(specCode)) {
                repository.markFlaky(specCode, "连续 " + (recentFailures + 1)
                        + "次失败，已隔离（flaky）");
                flakyNote = "已隔离（flaky）";
            }
        }
        AutoRun run = new AutoRun(id, specCode, version, trigger, verdict, retryPolicy,
                attempt, flakyNote, now);
        repository.putRun(run);
        return run;
    }

    private long recentFailureStreak(String specCode) {
        List<AutoRun> history = repository.runs(specCode);
        long streak = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            if ("FAILED".equals(history.get(i).verdict())) {
                streak++;
            } else {
                break;  // 连续失败计数（遇成功即断）
            }
        }
        return streak;
    }

    /**
     * 失败转缺陷（复用 QA-15 口径：保留来源规格+版本）。
     */
    public DefectService.Defect toDefect(DefectService defectService, String defectCode,
            String specCode, String title, String projectCode, String reporter) throws RejectedException,
            DefectService.RejectedException {
        int version = repository.latestVersion(specCode);
        if (version == 0) {
            throw new RejectedException(RejectedException.Reason.DEFECT_SOURCE_MISSING);
        }
        // 复用 DefectService.fromCase 口径（来源锚定规格版本）
        return defectService.fromCase(defectCode, specCode + "/v" + version, title, "P2", projectCode,
                reporter);
    }

    /** 执行历史（趋势统计原始数据）。 */
    public List<AutoRun> runs(String specCode) {
        return List.copyOf(repository.runs(specCode));
    }
}
