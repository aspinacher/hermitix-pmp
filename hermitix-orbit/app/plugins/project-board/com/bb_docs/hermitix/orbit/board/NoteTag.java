package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 给项目便签打**分组标签**（`PUT .../notes/{id}/tag`，需 `todo:edit`）——便签墙按标签分组、可折叠（H-2）。
 *
 * <p>标签落**扩展表** `pm_note_tag`（有行 = 已分组）。标签为空即删行（回到「未分组」）。
 * 便签必须属于**本作用域**且未删（与 {@link NotePosition} 同口径）。</p>
 */
public class NoteTag implements ApiHandler {

    /** 标签长度上限（与扩展表 `varchar(64)` 对齐）。 */
    private static final int MAX_TAG = 64;

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> note = ctx.db.one(
                ctx.sql("project-board.note.idExists"),
                Arrays.asList(id, projectId, workType));
        if (note == null) {
            return ctx.error(1004, "便签不存在");
        }

        String tag = normalize(ctx.request.body().get("tag"));
        if (tag.isEmpty()) {
            ctx.db.execute(ctx.sql("project-board.noteTag.delete"), Arrays.asList(id));
        } else {
            int updated = ctx.db.execute(ctx.sql("project-board.noteTag.update"),
                    Arrays.asList(tag, ctx.now(), id));
            if (updated == 0) {
                ctx.db.insert(ctx.sql("project-board.noteTag.insert"),
                        Arrays.asList(id, tag, ctx.now()));
            }
        }
        return ctx.ok(Map.of("tagged", true));
    }

    /** 标签归一：去首尾空白并截到上限；null / 空白 → 空串（未分组）。 */
    private static String normalize(Object raw) {
        String tag = raw == null ? "" : raw.toString().trim();
        return tag.length() > MAX_TAG ? tag.substring(0, MAX_TAG) : tag;
    }
}
