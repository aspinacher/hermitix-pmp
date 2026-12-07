package cn.hermitix.pmp.release;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 挡板联调领域（QA-25 切片；FR-M16「挡板实例、匹配规则、交易组热加载和运行态，
 * 并支持离线独立运行」——P2 条件包）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>重复启动拒绝（{@link #start}：RUNNING 态再启动拒——ALREADY_RUNNING）；</li>
 *   <li>规则可预验证（{@link #validateRules}：匹配条件/响应体格式校验——
       不合格规则列出清单，禁半校验）；</li>
 *   <li>加载失败保留原配置（{@link #hotLoad}：规则集加载失败→原配置原样保留——
       「加载失败保留原配置」；成功才替换——事务性口径）；</li>
 *   <li>离线独立运行（运行态 OFFLINE 可脱离平台自持——stubs 数据本地自持）。</li>
 * </ul>
 */
public final class StubService {
    /** 挡板实例（运行态：OFFLINE/RUNNING/STOPPED）。 */
    public record StubInstance(String code, String name, String state,
            String currentRuleset, Instant startedAt, String operator) {
    }

    /** 匹配规则（交易类型→响应模板）。 */
    public record MatchRule(String id, String txType, String matchCondition,
            String responseTemplate) {
    }

    /** 拒绝（反例消息统一；detail 三件套一次写齐）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, ALREADY_RUNNING, RULE_INVALID, LOAD_FAILED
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
        Optional<StubInstance> findStub(String code);

        void putStub(StubInstance instance);

        List<MatchRule> rules(String stubCode);

        /** 原子替换规则集（成功才替换——事务性口径）。 */
        void replaceRules(String stubCode, List<MatchRule> rules);
    }

    private final Repository repository;
    private final Instant now;

    public StubService(Repository repository) {
        this(repository, Instant.now());
    }

    public StubService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 启动挡板（反例：重复启动拒绝——ALREADY_RUNNING；RUNNING 态再启动即拒）。
     */
    public StubInstance start(String code, String operator) throws RejectedException {
        StubInstance current = repository.findStub(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if ("RUNNING".equals(current.state())) {
            throw new RejectedException(RejectedException.Reason.ALREADY_RUNNING);
        }
        StubInstance started = new StubInstance(current.code(), current.name(), "RUNNING",
                current.currentRuleset(), now, operator);
        repository.putStub(started);
        return started;
    }

    /** 停止挡板（RUNNING→STOPPED）。 */
    public StubInstance stop(String code, String operator) throws RejectedException {
        StubInstance current = repository.findStub(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        StubInstance stopped = new StubInstance(current.code(), current.name(), "STOPPED",
                current.currentRuleset(), null, operator);
        repository.putStub(stopped);
        return stopped;
    }

    /**
     * 规则预验证（反例：匹配条件/响应模板格式校验——不合格列出清单禁半校验）。
     */
    public List<String> validateRules(List<MatchRule> rules) {
        List<String> problems = new java.util.ArrayList<>();
        for (MatchRule rule : rules) {
            if (rule.txType() == null || rule.txType().isBlank()) {
                problems.add(rule.id() + ": 交易类型为空");
            }
            if (rule.matchCondition() == null || rule.matchCondition().isBlank()) {
                problems.add(rule.id() + ": 匹配条件为空");
            }
            if (rule.responseTemplate() == null || rule.responseTemplate().isBlank()) {
                problems.add(rule.id() + ": 响应模板为空");
            }
        }
        return List.copyOf(problems);
    }

    /**
     * 交易组热加载（反例：加载失败保留原配置——先全量校验，不合格整批拒不落；
       合格才原子替换——事务性口径）。
     */
    public int hotLoad(String stubCode, List<MatchRule> newRules) throws RejectedException {
        repository.findStub(stubCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        List<String> problems = validateRules(newRules);
        if (!problems.isEmpty()) {
            // 加载失败保留原配置：整批拒（禁半加载）
            throw new RejectedException(RejectedException.Reason.LOAD_FAILED,
                    "规则校验失败 " + problems.size() + " 条，原配置保留: "
                            + String.join("；", problems));
        }
        repository.replaceRules(stubCode, List.copyOf(newRules));
        return newRules.size();
    }

    /** 规则清单（运行态查询）。 */
    public List<MatchRule> rules(String stubCode) throws RejectedException {
        repository.findStub(stubCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        return List.copyOf(repository.rules(stubCode));
    }

    /** 挡板登记（初始 OFFLINE——离线独立运行口径：本地自持不依赖平台）。 */
    public StubInstance register(String code, String name, String operator)
            throws RejectedException {
        if (repository.findStub(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        StubInstance instance = new StubInstance(code, name, "OFFLINE", null, null, operator);
        repository.putStub(instance);
        return instance;
    }
}
