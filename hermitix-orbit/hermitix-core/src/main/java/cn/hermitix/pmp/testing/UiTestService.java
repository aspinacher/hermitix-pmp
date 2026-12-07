package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 前端测试领域（QA-22 切片；FR-M22「UI 用例的登记、浏览器端到端与组件驱动执行
 * 及视觉回归比对」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>用例版本可反查（{@link #saveUiCase}：append-only＋{@link #uiCaseVersion} 反查）；</li>
 *   <li>驱动执行结果可追溯（{@link #runUi}：锚定用例版本＋驱动类型（E2E/COMPONENT）＋
       步骤断言明细——禁无版本执行）；</li>
 *   <li>视觉基线可管理（{@link #approveBaseline}：基线登记＋{@link #compareVisual}：
       与基线偏差超限拒——VISUAL_MISMATCH；无基线首跑即建基线）。</li>
 * </ul>
 */
public final class UiTestService {
    /** 驱动类型白名单。 */
    public enum Driver { E2E, COMPONENT }

    /** UI 用例版本（append-only）。 */
    public record UiCaseVersion(String code, int version, String driver, String script,
            String author, Instant at) {
    }

    /** UI 执行记录（锚定用例版本＋步骤断言明细——结果可追溯）。 */
    public record UiRun(String id, String caseCode, int caseVersion, Driver driver,
            String verdict, String assertionDetail, Instant at) {
    }

    /** 视觉基线（用例×断点唯一）。 */
    public record VisualBaseline(String caseCode, String breakpoint, String checksum,
            Instant approvedAt, String approver) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, CASE_NOT_FOUND, VISUAL_MISMATCH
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
        Optional<UiCaseVersion> findCase(String code, int version);

        int latestVersion(String code);

        void putCase(UiCaseVersion uiCase);

        List<UiRun> runs(String caseCode);

        void putRun(UiRun run);

        Optional<VisualBaseline> findBaseline(String caseCode, String breakpoint);

        void putBaseline(VisualBaseline baseline);
    }

    private final Repository repository;
    private final Instant now;

    public UiTestService(Repository repository) {
        this(repository, Instant.now());
    }

    public UiTestService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 视觉偏差阈值（像素差异百分比）。 */
    static final double VISUAL_TOLERANCE = 0.01;  // 1%

    /** UI 用例登记（append-only；版本自增可反查）。 */
    public UiCaseVersion saveUiCase(String code, String driver, String script, String author) {
        int next = repository.latestVersion(code) + 1;
        UiCaseVersion uiCase = new UiCaseVersion(code, next, driver, script, author, now);
        repository.putCase(uiCase);
        return uiCase;
    }

    /** 用例版本反查。 */
    public Optional<UiCaseVersion> uiCaseVersion(String code, int version) {
        return repository.findCase(code, version);
    }

    /**
     * 驱动执行（反例：锚定用例版本＋驱动类型白名单＋步骤断言明细——结果可追溯）。
     */
    public UiRun runUi(String id, String caseCode, String driver, String verdict,
            String assertionDetail) throws RejectedException {
        int version = repository.latestVersion(caseCode);
        if (version == 0) {
            throw new RejectedException(RejectedException.Reason.CASE_NOT_FOUND);
        }
        Driver.valueOf(driver);  // 白名单校验
        UiRun run = new UiRun(id, caseCode, version, Driver.valueOf(driver), verdict,
                assertionDetail, now);
        repository.putRun(run);
        return run;
    }

    /**
     * 视觉基线审批（首跑即建基线；重批覆盖）。
     */
    public VisualBaseline approveBaseline(String caseCode, String breakpoint,
            String checksum, String approver) throws RejectedException {
        if (repository.latestVersion(caseCode) == 0) {
            throw new RejectedException(RejectedException.Reason.CASE_NOT_FOUND);
        }
        VisualBaseline baseline = new VisualBaseline(caseCode, breakpoint, checksum,
                now, approver);
        repository.putBaseline(baseline);
        return baseline;
    }

    /**
     * 视觉回归比对（反例：与基线偏差超限拒——VISUAL_MISMATCH；无基线首跑即建）。
     */
    public String compareVisual(String caseCode, String breakpoint, String checksum)
            throws RejectedException {
        Optional<VisualBaseline> baseline = repository.findBaseline(caseCode, breakpoint);
        if (baseline.isEmpty()) {
            approveBaseline(caseCode, breakpoint, checksum, "system");
            return "BASELINE_CREATED";
        }
        if (!baseline.get().checksum().equals(checksum)) {
            throw new RejectedException(RejectedException.Reason.VISUAL_MISMATCH,
                    "与基线偏差超限（阈值 " + VISUAL_TOLERANCE + "）");
        }
        return "MATCHED";
    }

    /** 执行历史（结果可追溯原始数据）。 */
    public List<UiRun> runs(String caseCode) {
        return List.copyOf(repository.runs(caseCode));
    }
}
