package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.SseHandler;
import com.bb_docs.hermitix.orbit.spi.SseSink;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 看板实时流（`GET .../board/stream`，需 `board:view`）——**SSE** 长连接。
 *
 * <p>连接建立后，本工作空间（**项目 × 工作类型**）的卡片变更事件（`board.todo.changed`，载荷带
 * `event` / `todoId` / `key` / `title` / `operator` 等）由宿主按作用域**自动转发**给这条连接——
 * 处理器不必自己订阅，前端据事件名做增量合并或拉全量刷新。</p>
 *
 * <p>连接建立即回一帧 `ready`（可选的心跳/建连回执）；退订清理由宿主负责，这里无需返回回调。</p>
 */
public class BoardStream implements SseHandler {

    @Override
    public Runnable stream(ScriptContext ctx, SseSink sink) {
        Map<String, Object> ready = new LinkedHashMap<>();
        ready.put("projectId", ctx.requireProjectId());
        ready.put("workType", ctx.requireWorkType());
        ready.put("operator", ctx.user == null ? null : ctx.user.get("username"));
        sink.send("ready", ready);
        return null;
    }
}
