package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.policy.PolicyEngine;
import com.bb_docs.hermitix.orbit.policy.Violation;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 执行缺陷流转（`POST .../defects/{id}/transition`，需 `defect:manage`）。
 *
 * <p>入参 `{targetStatus, comment}`。目标状态必须落在当前状态的可用流转里，否则返回 1006。
 * 状态更新与流转历史写入放在同一事务。</p>
 *
 * <p>测试流程规范守卫：流转到「已验证」前必须关联测试用例（TRANSITION 规则
 * {@code defect.transition.verified.requireCase}），否则返回 1006。</p>
 */
public class DefectTransition implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(ctx.sql("defect.common.defectStatus"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String targetStatus = body.get("targetStatus") == null ? null : body.get("targetStatus").toString();
        if (targetStatus == null || targetStatus.trim().isEmpty()) {
            return ctx.error(1001, "目标状态不能为空");
        }

        String fromStatus = row.get("status") == null ? null : row.get("status").toString();
        boolean valid = false;
        for (Map<String, String> option : DefectStates.transitionsOf(fromStatus)) {
            if (option.get("targetStatus").equals(targetStatus)) {
                valid = true;
                break;
            }
        }
        if (!valid) {
            return ctx.error(1006, "不允许从 " + fromStatus + " 流转到 " + targetStatus);
        }

        // 测试流程规范 TRANSITION 守卫：流转到 VERIFIED 时，必须已关联测试用例。
        if ("VERIFIED".equals(targetStatus)) {
            PolicyEngine engine = new PolicyEngine(ctx.db);
            List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition",
                    "defect", String.valueOf(id));
            for (Violation v : violations) {
                if (v.isBlock()) {
                    return ctx.error(1006, v.message);
                }
            }
        }

        String now = ctx.now();
        String comment = body.get("comment") == null ? null : body.get("comment").toString();
        String operator = ctx.user == null ? null : (String) ctx.user.get("username");
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("defect.transition.updateStatus"),
                    Arrays.asList(targetStatus, now, id));
            ctx.db.insert(
                    ctx.sql("defect.transition.insertTransition"),
                    Arrays.asList(id, fromStatus, targetStatus, comment, operator, now));
            return null;
        });

        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("id", id);
        payload.put("status", targetStatus);
        payload.put("fromStatus", fromStatus);
        DefectSupport.publishChanged(ctx, id, projectId, workType, "TRANSITIONED", fromStatus, targetStatus,
                null, null);
        return ctx.ok(payload);
    }
}
