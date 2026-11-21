package com.bb_docs.hermitix.orbit.note;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 新建个人便签（`POST /api/v1/me/notes`，登录即可）。入参：content、color（调色板 token）、canvasId（个人画布，可选）。 */
public class NoteCreate implements ApiHandler {

    /** 默认便签颜色（前端调色板里的一个 token）。 */
    static final String DEFAULT_COLOR = "yellow";

    @Override
    public Object handle(ScriptContext ctx) {
        long userId = ((Number) ctx.user.get("userId")).longValue();
        Map<String, Object> body = ctx.request.body();
        String content = body.get("content") == null ? null : body.get("content").toString().trim();
        if (content == null || content.isEmpty()) {
            return ctx.error(1001, "便签内容不能为空");
        }
        String now = ctx.now();
        long id = ctx.db.insert(
                ctx.sql("note.insert"),
                Arrays.asList(userId, content, color(body.get("color")), now, now));
        // 画布坐标与大小（扩展表；缺省 0,0,220,140）
        ctx.db.insert(ctx.sql("note.pos.insert"),
                Arrays.asList(id, num(body.get("x")), num(body.get("y")),
                        body.get("w") instanceof Number ? ((Number) body.get("w")).doubleValue() : 220d,
                        body.get("h") instanceof Number ? ((Number) body.get("h")).doubleValue() : 140d));
        // 归属画布（可选）：给了 canvasId 且属于本人就记归属；没给 = 默认画布（无归属记录）
        Long canvasId = canvasId(body.get("canvasId"));
        if (canvasId != null && ctx.db.one(
                ctx.sql("note.canvas.existsById"),
                Arrays.asList(canvasId, userId)) != null) {
            ctx.db.insert(ctx.sql("note.noteCanvas.insert"),
                    Arrays.asList(id, canvasId));
        }
        return ctx.ok(Map.of("id", id));
    }

    /** 画布 id 归一化：非数字记 null（= 默认画布）。 */
    private static Long canvasId(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    /** 数字归一化：非数字/null 记为 0。 */
    static double num(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0d;
    }

    /**
     * 颜色 token 校验：**调色板可配置**（见基础配置 `note.colors`），后端不认识具体颜色，
     * 只做字符白名单（英数 / 下划线 / 连字符，≤24），非法回落默认色——这样加颜色只改前端配置。
     */
    static String color(Object raw) {
        String color = raw == null ? null : raw.toString().trim();
        return color != null && color.matches("[A-Za-z0-9_-]{1,24}") ? color : DEFAULT_COLOR;
    }
}
