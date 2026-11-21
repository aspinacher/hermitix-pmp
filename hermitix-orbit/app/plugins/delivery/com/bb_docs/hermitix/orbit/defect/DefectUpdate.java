package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 更新缺陷（`PUT .../defects/{id}`，需 `defect:manage`）——整体替换。
 *
 * <p>状态不在这里改：只能走流转接口，避免绕过状态机把缺陷改到任意状态。</p>
 */
public class DefectUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("defect.common.defectExists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        Map<String, Object> before = ctx.db.one(ctx.sql("defect.common.assigneeId"),
                Arrays.asList(id, projectId, workType));
        Integer oldAssigneeId = before == null ? null : DefectSupport.assigneeId(before.get("assigneeId"));

        Map<String, Object> body = ctx.request.body();
        String title = body.get("title") == null ? null : body.get("title").toString();
        if (title == null || title.trim().isEmpty()) {
            return ctx.error(1001, "缺陷标题不能为空");
        }

        Integer assigneeId = DefectSupport.assigneeId(body.get("assigneeId"));
        List<Object> params = new ArrayList<>();
        params.add(body.get("title"));
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(body.get("severity"));
        params.add(body.get("priority"));
        params.add(body.get("assignee"));
        params.add(body.get("environment"));
        params.add(body.get("version"));
        // 分类 / 处理人(成员 id) / 解决方案
        params.add(DefectSupport.text(body.get("category")));
        params.add(assigneeId);
        params.add(DefectSupport.text(body.get("resolution")));
        // 结构性字段（来源 / 复现概率 / 复现步骤 / 期望·实际结果 / 修复版本 / 截止日期 / 标签）
        params.addAll(DefectSupport.fieldExtValues(body));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("defect.update.update"),
                params);
        // 负责人变了（且新负责人非空）→ 广播「指派」事件；被指派人据此收到站内消息
        if (assigneeId != null && !assigneeId.equals(oldAssigneeId)) {
            DefectSupport.publishAssigned(ctx, id, projectId, workType, title.trim(), assigneeId,
                    body.get("assignee") == null ? null : body.get("assignee").toString());
        }
        return ctx.ok(Map.of("id", id));
    }
}
