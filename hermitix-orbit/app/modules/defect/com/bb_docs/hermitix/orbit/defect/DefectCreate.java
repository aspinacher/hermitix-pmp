package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.policy.PolicyEngine;
import com.bb_docs.hermitix.orbit.policy.Violation;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 新建缺陷（`POST .../defects`，需 `defect:manage`）；初始 NEW，severity 默认「一般」、priority 默认 MEDIUM。
 *
 * <p>测试流程规范 MANDATORY 守卫：建缺陷必填「复现步骤」（规则 {@code defect.create.requireSteps}），
 * 缺失则返回 1006。</p>
 */
public class DefectCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        return create(ctx, ctx.request.body());
    }

    /** 普通新建与转缺陷共用的唯一创建逻辑；调用方可把本方法放入自己的事务。 */
    static Object create(ScriptContext ctx, Map<String, Object> body) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        String title = body.get("title") == null ? null : body.get("title").toString();
        if (title == null || title.trim().isEmpty()) {
            return ctx.error(1001, "缺陷标题不能为空");
        }

        // 测试流程规范 MANDATORY 守卫：复现步骤必填
        PolicyEngine engine = new PolicyEngine(ctx.db);
        List<Violation> violations = engine.evaluate(ctx, "create", "defect:create", "defect", null);
        for (Violation v : violations) {
            if (v.isBlock()) {
                return ctx.error(1006, v.message);
            }
        }

        String now = ctx.now();
        Integer assigneeId = DefectSupport.assigneeId(body.get("assigneeId"));
        String assignee = body.get("assignee") == null ? null : body.get("assignee").toString();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(title.trim());
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(orDefault(body.get("severity"), "一般"));
        params.add(orDefault(body.get("priority"), "MEDIUM"));
        params.add(body.get("assignee"));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(body.get("environment"));
        params.add(body.get("version"));
        // 分类 / 处理人(成员 id) / 解决方案
        params.add(DefectSupport.text(body.get("category")));
        params.add(assigneeId);
        params.add(DefectSupport.text(body.get("resolution")));
        // 结构性字段（来源 / 复现概率 / 复现步骤 / 期望·实际结果 / 修复版本 / 截止日期 / 标签）
        params.addAll(DefectSupport.fieldExtValues(body));
        // 迭代归属：新建时不指定，后续经 DefectIteration 设置
        params.add(null);
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(
                ctx.sql("defect.create.insert"),
                params);
        // 广播出去：谁关心缺陷变化谁去接（如通知插件推「新缺陷」）——无人订阅则什么都不发生
        DefectSupport.publishChanged(ctx, id, projectId, workType, "CREATED", null, "NEW",
                title.trim(), assignee);
        // 建时即指派的，另广播一条「指派」事件（被指派人据此收到站内消息）——「新建」与「指派给你」是两件事
        if (assigneeId != null) {
            DefectSupport.publishAssigned(ctx, id, projectId, workType, title.trim(), assigneeId, assignee);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("status", "NEW");
        return ctx.ok(result);
    }

    private static Object orDefault(Object value, String fallback) {
        return value == null || value.toString().isEmpty() ? fallback : value;
    }
}
