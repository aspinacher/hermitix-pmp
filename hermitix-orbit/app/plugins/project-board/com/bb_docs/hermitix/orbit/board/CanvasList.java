package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 便签墙画布列表（`GET .../canvases?scope=type|project`，需 `board:view`）。
 *
 * <p>**作用域**由**路径**决定：`/project-canvases` 列**项目级**（整个项目共享、跨工作类型）；
 * `/canvases` 列**工作类型级**（本项目 × 工作类型）。两者的**权限点也不同**（见清单）。
 * 一个都没有时返回空数组（界面显示「还没有便签墙，点新建」）——不自动建，免得用户删掉后又被建回来。</p>
 *
 * <p>每行带 **noteCount**（该墙里的便签数，软删的不算）——便签墙入口是**列表页**
 * （名称 / 便签数 / 更新时间，可搜索），点一个墙才进它的画布；1000+ 墙时**页面只渲染列表**，
 * 不再一次性铺所有墙的页签（见 wall_scale 实测与 NoteWall 的两级视图）。</p>
 */
public class CanvasList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        if (BoardSupport.projectScope(ctx)) {
            // 「当前项目」是**只读查看方式**：把本项目**各工作类型**下的便签墙聚合列出
            return ctx.ok(ctx.db.list(
                    ctx.sql("project-board.canvas.listProject"),
                    Arrays.asList(projectId)));
        }
        return ctx.ok(ctx.db.list(
                ctx.sql("project-board.canvas.list"),
                Arrays.asList(projectId, ctx.requireWorkType())));
    }
}
