package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会议列表 / 新建（`GET` / `POST .../meetings`，`board:view` / `meeting:manage`）。
 *
 * <p>会议是**项目级**（`project_id` + `work_type`）。`GET` 列出未删除的会议（按开始时间倒序）；
 * `POST` 新建（`{title, type, agenda, startTime, endTime, location, link, attendees}`，`title` 必填）。</p>
 */
public class MeetingList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出会议标题");
            }
            String now = ctx.now();
            String creator = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
            long id = ctx.db.insert(
                    ctx.sql("project-board.meeting.insert"),
                    Arrays.asList(projectId, workType, title, text(body.get("type")), text(body.get("agenda")),
                            text(body.get("startTime")), text(body.get("endTime")), text(body.get("location")),
                            text(body.get("link")), text(body.get("attendees")), "PLANNED", creator, now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("project-board.meeting.list"),
                Arrays.asList(projectId, workType));
        return ctx.ok(rows);
    }

    /** 取字符串（空串按缺失处理）。 */
    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
