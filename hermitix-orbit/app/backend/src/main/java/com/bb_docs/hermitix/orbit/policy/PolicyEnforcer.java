package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.ErrorCode;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 策略执行器：在请求处理器分派到业务脚本**之前**调用 PolicyEngine 求值，
 * BLOCK 则短路拒绝（1006），WARN 则放行并写 {@code pm_policy_violation} 留痕。
 *
 * <p>治理由内核内置，不由插件提供——避免"卸载插件即失效"。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public final class PolicyEnforcer {

    private final PolicyEngine engine;
    private final DataAccess db;

    public PolicyEnforcer(PolicyEngine engine, DataAccess db) {
        this.engine = engine;
        this.db = db;
    }

    /**
     * 在路由权限校验之后、处理器调用之前执行。
     *
     * @param ctx      脚本上下文（user / project / workType / request 均已就绪）
     * @param action   动作，如 {@code create} / {@code transition} / {@code execute} / {@code archive}
     * @param target   作用对象，如 {@code defect:create} / {@code defect:transition}
     * @param subject  被操作实体类型，如 {@code defect}
     * @param subjectId 被操作实体 id（字符串；新建/查询类操作可为 null）
     * @return {@code true} 表示放行（通过或 WARN）；抛 {@link ApiException} 表示被 BLOCK
     */
    public boolean enforce(ScriptContext ctx, String action, String target,
                           String subject, String subjectId) {
        List<Violation> violations = engine.evaluate(ctx, action, target, subject, subjectId);
        if (violations.isEmpty()) {
            return true;
        }

        boolean hasBlock = violations.stream().anyMatch(Violation::isBlock);
        if (hasBlock) {
            Violation block = violations.stream().filter(Violation::isBlock).findFirst().get();
            writeViolation(ctx, action, target, subject, subjectId, block, "BLOCKED");
            throw ApiException.business(block.message);
        }

        // WARN：放行，但全部留痕（对齐 ALCOA「可归因 / 同步记录」）
        for (Violation v : violations) {
            writeViolation(ctx, action, target, subject, subjectId, v, "WARN");
        }
        return true;
    }

    private void writeViolation(ScriptContext ctx, String action, String target,
                                String subject, String subjectId, Violation v, String outcome) {
        try {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("ruleCode", v.ruleCode);
            detail.put("type", v.type);
            detail.put("target", v.target);
            detail.put("predicate", v.predicate);
            detail.put("message", v.message);
            detail.put("docUrl", v.docUrl);
            if (subject != null) {
                detail.put("subject", subject);
            }
            if (subjectId != null) {
                detail.put("subjectId", subjectId);
            }

            Map<String, Object> project = ctx.project;
            db.execute(
                    ctx.sql("kernel.policyViolation.insert"),
                    java.util.Arrays.asList(
                            v.ruleCode, subject, subjectId, action, outcome,
                            ctx.user == null ? null : ctx.user.get("userId"),
                            project == null ? null : project.get("id"),
                            ctx.workType,
                            detail.toString(), ctx.now()));
        } catch (Exception ex) {
            // 留痕失败不得影响主流程：只记警告
            org.slf4j.LoggerFactory.getLogger(PolicyEnforcer.class)
                    .warn("记录策略违规留痕失败：{}", ex.getMessage());
        }
    }
}
