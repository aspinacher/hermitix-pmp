package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **项目流程概览**（S-114 P1）——工作台首页「项目流程」卡的数据来源：一条**阶段横条**。
 *
 * <p>答的是用户 S-114 那句「这个项目**走到哪一步**」：把 {@code pm_phase} 按顺序排开，
 * 前端据此画出「启动 ✓ ─ 规划 ◉ ─ 执行 ○ ─ 收尾 ○」的横条并高亮当前阶段。
 * 「下一步做什么」（阶段待办卡）= S-114 P2，不在本项。</p>
 *
 * <p><b>为什么要单开一个项目级端点</b>：既有的 {@code /projects/{slug}/{workType}/phases}
 * 要求路径里带工作类型，而工作台首页没有「当前工作类型」——且阶段本就是**项目级**数据
 * （{@code pm_phase} 只按 {@code project_id} 归属，任何工作类型下看到的是同一条）。
 * 故按既有 {@code GET /projects/{slug}/overview}（S-143）的同款做法，开一个**两段式**
 * 项目级端点，不往工作类型路径上硬凑。</p>
 *
 * <p>读取与种子复用 {@link PhaseSupport#listPhases}（与「项目阶段」页**同一份实现**）——
 * 故空项目第一次打开首页也能看到默认模板，与阶段页行为一致。</p>
 *
 * <p>接口：{@code GET /api/v1/projects/{slug}/process-overview}（需 {@code board:view}）。</p>
 */
public class ProcessOverview implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("projectId", projectId);
        result.put("phases", PhaseSupport.listPhases(ctx, projectId));
        return ctx.ok(result);
    }
}
