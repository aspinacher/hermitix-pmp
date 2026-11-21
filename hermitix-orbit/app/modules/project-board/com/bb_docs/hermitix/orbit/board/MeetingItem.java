package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 会议编辑 / 删除（`PUT` / `DELETE .../meetings/{id}`，`meeting:manage`）。
 *
 * <p>`PUT` 全量更新（`title` 必填；`status` 缺省保持原值）；`DELETE` 软删（`is_deleted = 1`，纪要一并隐藏）。</p>
 */
public class MeetingItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long meetingId = ctx.pathId();

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("project-board.meeting.findById"),
                Arrays.asList(meetingId, projectId, workType));
        if (existing == null) {
            return ctx.error(1004, "会议不存在");
        }

        String method = ctx.request.method == null ? "PUT" : ctx.request.method.toUpperCase();
        String now = ctx.now();

        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("project-board.meeting.softDelete"),
                    Arrays.asList(now, meetingId));
            return ctx.ok(Map.of("deleted", 1));
        }

        Map<String, Object> body = ctx.request.body();
        String title = MeetingList.text(body.get("title"));
        if (title == null) {
            return ctx.error(1001, "请给出会议标题");
        }
        String status = MeetingList.text(body.get("status"));
        if (status == null) {
            status = existing.get("status") == null ? "PLANNED" : existing.get("status").toString();
        }
        ctx.db.execute(ctx.sql("project-board.meeting.update"),
                Arrays.asList(title, MeetingList.text(body.get("type")), MeetingList.text(body.get("agenda")),
                        MeetingList.text(body.get("startTime")), MeetingList.text(body.get("endTime")),
                        MeetingList.text(body.get("location")), MeetingList.text(body.get("link")),
                        MeetingList.text(body.get("attendees")), status, now, meetingId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", meetingId);
        result.put("status", status);
        return ctx.ok(result);
    }
}
