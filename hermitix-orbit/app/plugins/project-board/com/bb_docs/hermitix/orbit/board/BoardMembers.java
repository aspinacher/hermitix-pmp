package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;

/**
 * 项目成员（`GET .../members`，需 `board:view`）。
 *
 * <p>给「把卡片指派给谁」用：**指派对象必须是项目成员**，所以从成员表取，而不是自由文本。</p>
 */
public class BoardMembers implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        return ctx.ok(ctx.db.list(
                ctx.sql("project-board.member.list"),
                Arrays.asList(projectId)));
    }
}
