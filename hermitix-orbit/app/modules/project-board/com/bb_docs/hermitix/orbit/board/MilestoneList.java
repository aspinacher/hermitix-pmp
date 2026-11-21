package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 里程碑列表 / 新建（`GET` / `POST .../milestones`，`board:view` / `project:configure`）。
 *
 * <p>里程碑是**项目 × 工作类型**级的排期关键节点（「项目管理 › 计划」页）。`GET` 列出未删除的（按截止日）；
 * `POST` 新建（`{name, dueDate, status, owner, description}`，`name` 必填，`status` 缺省 PLANNED）。</p>
 */
public class MilestoneList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String name = MeetingList.text(body.get("name"));
            if (name == null) {
                return ctx.error(1001, "请给出里程碑名称");
            }
            String now = ctx.now();
            long id = ctx.db.insert(
                    ctx.sql("project-board.milestone.insert"),
                    Arrays.asList(projectId, workType, name, statusOf(body.get("status")),
                            MeetingList.text(body.get("dueDate")), MeetingList.text(body.get("owner")),
                            MeetingList.text(body.get("description")), now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.milestone.list"),
                Arrays.asList(projectId, workType));
        return ctx.ok(rows);
    }

    /** 归一状态：`REACHED` 已达成 / `MISSED` 已逾期 / 其余一律 `PLANNED` 计划中。 */
    static String statusOf(Object value) {
        String status = value == null ? null : value.toString().trim().toUpperCase(Locale.ROOT);
        return List.of("REACHED", "MISSED").contains(status) ? status : "PLANNED";
    }
}
