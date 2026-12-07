package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 安全测试领域（QA-23 切片；FR-M23「安全用例的登记、执行与证据附件管理」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>执行记录自持并可反查用例版本（{@link #run}：锚定用例版本＋载体（BROWSER/API/）
       SCANNER 白名单——结果可追溯）；</li>
 *   <li>结果与证据可追溯（{@link #attach}：证据锚定执行 id——禁孤立证据；
       {@link #evidences} 按执行反查）；</li>
 *   <li>detail 三件套一次写齐（S39 判据固化：字段/构造器/getter）。</li>
 * </ul>
 */
public final class SecurityTestService {
    /** 测试载体白名单。 */
    public enum Carrier { BROWSER, API, SCANNER }

    /** 安全用例版本（append-only）。 */
    public record SecCaseVersion(String code, int version, String carrier, String script,
            String author, Instant at) {
    }

    /** 安全执行记录（锚定用例版本——结果可追溯）。 */
    public record SecRun(String id, String caseCode, int caseVersion, Carrier carrier,
            String verdict, String finding, Instant at) {
    }

    /** 证据附件（锚定执行 id——禁孤立）。 */
    public record SecEvidence(String id, String runId, String fileName, String contentRef,
            Instant at) {
    }

    /** 拒绝（反例消息统一；detail 三件套一次写齐）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, CASE_NOT_FOUND, RUN_NOT_FOUND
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
        Optional<SecCaseVersion> findCase(String code, int version);

        int latestVersion(String code);

        void putCase(SecCaseVersion secCase);

        List<SecRun> runs(String caseCode);

        void putRun(SecRun run);

        Optional<SecRun> findRun(String runId);

        void putEvidence(SecEvidence evidence);

        List<SecEvidence> evidences(String runId);
    }

    private final Repository repository;
    private final Instant now;

    public SecurityTestService(Repository repository) {
        this(repository, Instant.now());
    }

    public SecurityTestService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 安全用例登记（append-only；版本自增可反查）。 */
    public SecCaseVersion saveCase(String code, String carrier, String script, String author) {
        int next = repository.latestVersion(code) + 1;
        SecCaseVersion secCase = new SecCaseVersion(code, next, carrier, script, author, now);
        repository.putCase(secCase);
        return secCase;
    }

    /** 用例版本反查。 */
    public Optional<SecCaseVersion> caseVersion(String code, int version) {
        return repository.findCase(code, version);
    }

    /**
     * 执行（反例：锚定用例版本＋载体白名单——记录自持可反查）。
     */
    public SecRun run(String id, String caseCode, String carrier, String verdict,
            String finding) throws RejectedException {
        int version = repository.latestVersion(caseCode);
        if (version == 0) {
            throw new RejectedException(RejectedException.Reason.CASE_NOT_FOUND);
        }
        Carrier.valueOf(carrier);  // 白名单校验
        SecRun secRun = new SecRun(id, caseCode, version, Carrier.valueOf(carrier),
                verdict, finding, now);
        repository.putRun(secRun);
        return secRun;
    }

    /**
     * 证据附件（反例：锚定执行 id——禁孤立证据；结果与证据可追溯）。
     */
    public SecEvidence attach(String id, String runId, String fileName, String contentRef)
            throws RejectedException {
        repository.findRun(runId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.RUN_NOT_FOUND));
        SecEvidence evidence = new SecEvidence(id, runId, fileName, contentRef, now);
        repository.putEvidence(evidence);
        return evidence;
    }

    /** 按执行反查证据。 */
    public List<SecEvidence> evidences(String runId) {
        return List.copyOf(repository.evidences(runId));
    }

    /** 执行历史。 */
    public List<SecRun> runs(String caseCode) {
        return List.copyOf(repository.runs(caseCode));
    }
}
