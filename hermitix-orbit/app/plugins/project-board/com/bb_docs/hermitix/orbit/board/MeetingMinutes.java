package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 会议纪要（`GET` / `PUT .../meetings/{id}/minutes`，`board:view` / `meeting:manage`）。
 *
 * <p>一场会议一份：`content`（Markdown 正文）+ `decisions`（决议）+ `actionItems`（行动项）。
 * `PUT` 全量保存；`GET` 读回（未写过返回 `{exists:false}`）。</p>
 */
public class MeetingMinutes implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long meetingId = ctx.pathId();

        if (ctx.db.one(ctx.sql("project-board.meeting.idExists"),
                Arrays.asList(meetingId, projectId, workType)) == null) {
            return ctx.error(1004, "会议不存在");
        }

        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("PUT".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String now = ctx.now();
            int updated = ctx.db.execute(
                    ctx.sql("project-board.meetingMinutes.update"),
                    Arrays.asList(MeetingList.text(body.get("content")), MeetingList.text(body.get("decisions")),
                            MeetingList.text(body.get("actionItems")), now, meetingId));
            if (updated == 0) {
                ctx.db.insert(ctx.sql("project-board.meetingMinutes.insert"),
                        Arrays.asList(meetingId, MeetingList.text(body.get("content")),
                                MeetingList.text(body.get("decisions")), MeetingList.text(body.get("actionItems")), now));
            }
            return ctx.ok(Map.of("updateTime", now));
        }

        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.meetingMinutes.get"),
                Arrays.asList(meetingId));
        if (row == null) {
            return ctx.ok(Map.of("exists", false));
        }
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.put("exists", true);
        return ctx.ok(result);
    }
}
