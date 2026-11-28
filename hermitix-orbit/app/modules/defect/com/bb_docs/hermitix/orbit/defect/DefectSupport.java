package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 缺陷的公共小工具：结构性字段取值与关联对象的读写。 */
final class DefectSupport {

    private DefectSupport() {
    }

    /**
     * 结构性字段的值列表（来源 / 复现概率 / 复现步骤 / 期望·实际结果 / 修复版本 / 截止日期 / 标签），
     * 列序与 `defect.*.insert` / `defect.update.update` 里的片段一致——建/改共用，避免两处顺序漂移。
     */
    static List<Object> fieldExtValues(Map<String, Object> body) {
        return Arrays.asList(
                text(body.get("source")), text(body.get("reproChance")), text(body.get("steps")),
                text(body.get("expected")), text(body.get("actual")), text(body.get("fixVersion")),
                text(body.get("dueDate")), text(body.get("tags")));
    }

    /** 处理人（成员 id）：非数字视为 null（前端可能传空串）。 */
    static Integer assigneeId(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    /** 迭代归属（`sys_project_iteration.id`）：非数字视为 null。 */
    static Integer iterationId(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    /** 缺陷的关联对象（测试记录 / 用例）。 */
    static List<Map<String, Object>> links(ScriptContext ctx, long defectId) {
        return ctx.db.list(
                ctx.sql("defect.support.links"),
                Arrays.asList(defectId));
    }

    /** 空串视为 null（前端会传空串）。 */
    static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    /**
     * 广播缺陷变化（`defect.changed`）——发布方不必知道谁在听。
     *
     * <p>载荷只带**基本可读字段**（标题 / 状态流转 / 处理人），订阅方需要更多细节时自己按下
     * `defectId` 回查（跨插件读别人的表不允许，走事件是唯一耦合）。</p>
     *
     * @param eventType CREATED / TRANSITIONED / ASSIGNED
     * @param title     新建时给出；流转时为 null（订阅方按 defectId 回查）
     */
    static void publishChanged(ScriptContext ctx, long defectId, long projectId, String workType,
                               String eventType, String fromStatus, String toStatus,
                               String title, String assignee) {
        Map<String, Object> payload = base(ctx, defectId, projectId, workType);
        payload.put("eventType", eventType);
        payload.put("fromStatus", fromStatus);
        payload.put("status", toStatus);
        payload.put("title", title);
        payload.put("assignee", assignee);
        payload.put("reporter", ctx.user == null ? null : ctx.user.get("username"));
        ctx.publish("defect.changed", payload);
    }

    /**
     * 广播「缺陷被指派给某人」（`defect.changed` + `eventType=ASSIGNED`）。
     *
     * <p>与 {@link #publishChanged} 分开成文：指派的**关键信息是收件人**（{@code assigneeId}），
     * 订阅方（通知插件）据此把站内消息发给被指派人；是否跳过「自己指派给自己」由订阅方按
     * {@code actorId} 判定，发布方只管如实广播「负责人变成了谁」。</p>
     *
     * @param assigneeId 新负责人（成员 id），非空
     */
    static void publishAssigned(ScriptContext ctx, long defectId, long projectId, String workType,
                                String title, Integer assigneeId, String assignee) {
        Map<String, Object> payload = base(ctx, defectId, projectId, workType);
        payload.put("eventType", "ASSIGNED");
        payload.put("title", title);
        payload.put("assigneeId", assigneeId);
        payload.put("assignee", assignee);
        ctx.publish("defect.changed", payload);
    }

    /** 验证通过事件：除兼容的 defect.changed 外，供发布验收域消费。 */
    static void publishVerified(ScriptContext ctx, long defectId, long projectId, String workType, String fromStatus) {
        Map<String, Object> payload = base(ctx, defectId, projectId, workType);
        payload.put("fromStatus", fromStatus);
        payload.put("status", "VERIFIED");
        ctx.publish("m11.defect.verified", payload);
    }

    /** `defect.changed` 载荷的公共头：定位（缺陷 / 项目 / 工作类型）+ 谁触发的（actor）。 */
    private static Map<String, Object> base(ScriptContext ctx, long defectId, long projectId, String workType) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("defectId", defectId);
        payload.put("projectId", projectId);
        payload.put("workType", workType);
        payload.put("actorId", ctx.user == null ? null : ctx.user.get("userId"));
        return payload;
    }
}
