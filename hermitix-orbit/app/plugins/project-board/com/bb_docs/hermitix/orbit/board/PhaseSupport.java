package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 项目阶段（T-8）的共享小工具：状态归一 + **读取与幂等种子**。
 *
 * <p>阶段条的读取有两处调用方——「项目阶段」页（{@link PhaseList}）与工作台概览
 * 「项目流程」卡（{@link ProcessOverview}）。**种子逻辑只留一份**：两处都要「首 open
 * 就能看到一条能读懂的阶段条」，若各写一遍，哪天模板改了就会两处不一致。</p>
 *
 * <p>阶段是**项目级**数据（{@code pm_phase} 只按 {@code project_id} 归属，不按工作类型）——
 * 故这里的读取**不收 workType 参数**，同一项目在任何工作空间下看到的是同一条阶段条。</p>
 */
final class PhaseSupport {

    private PhaseSupport() {
    }

    /** PMP 五大过程组中**单列成段**的四个（监控横跨，不单列）。 */
    static final List<String> DEFAULT_PHASES = List.of("启动", "规划", "执行", "收尾");

    /** 合法阶段状态。其余（含 null）一律归 {@code PENDING}——不让脏值进库。 */
    static final List<String> STATUSES = List.of("PENDING", "ACTIVE", "DONE", "SKIPPED");

    static String statusOf(Object value) {
        String status = value == null ? null : value.toString().trim().toUpperCase(Locale.ROOT);
        return STATUSES.contains(status) ? status : "PENDING";
    }

    /**
     * 读一个项目的阶段条（按 {@code order_index}），**库中一个阶段都没有才种默认模板**。
     *
     * <p>种子幂等：项目自己建过 / 删光过都不再种——删光可能是刻意为之（想完全自定义），
     * 自动补回来反而违背意愿。</p>
     */
    static List<Map<String, Object>> listPhases(ScriptContext ctx, long projectId) {
        if (count(ctx, projectId) == 0) {
            seed(ctx, projectId);
        }
        return ctx.db.list(ctx.sql("project-board.phase.listByProject"), Arrays.asList(projectId));
    }

    /** 下一个排序位（追加到末尾）。 */
    static int nextOrder(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("project-board.phase.maxOrder"),
                Arrays.asList(projectId));
        return row == null ? 0 : ((Number) row.get("m")).intValue() + 1;
    }

    private static void seed(ScriptContext ctx, long projectId) {
        int order = nextOrder(ctx, projectId);
        String now = ctx.now();
        for (String name : DEFAULT_PHASES) {
            ctx.db.execute(ctx.sql("project-board.phase.seedDefaults"),
                    Arrays.asList(projectId, name, order++, now, now));
        }
    }

    private static int count(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("project-board.phase.countByProject"),
                Arrays.asList(projectId));
        return row == null ? 0 : ((Number) row.get("c")).intValue();
    }
}
