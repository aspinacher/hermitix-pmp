package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **项目阶段**（PMP 五大过程组的载体，T-8）——列表 / 新建，以及**首次进入时种默认模板**。
 *
 * <p>一个项目按过程组切成若干阶段：启动 / 规划 / 执行 / 收尾。监控在 PMP 里贯穿
 * 全生命周期，因此**不单列一段**——它作为常驻模块挂在阶段条外侧（P3 的偏差、
 * 变更、风险都归它管）。</p>
 *
 * <p><b>为什么默认模板要在这里种</b>：阶段是**容器**而非数据录入负担，新人点进
 * 「阶段」页就该看到一条能直接读懂的横向阶段条；若给空列表让人「先建四个阶段」，
 * 就把 PMP 的降门槛目标反过来了。种子幂等——已有阶段（项目自定义过）就不动。</p>
 *
 * <p>接口：{@code GET /projects/{slug}/phases} 列表（顺带种子）、
 * {@code POST} 新建。</p>
 */
public class PhaseList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("POST".equals(method)) {
            return create(ctx, projectId);
        }
        return list(ctx, projectId);
    }

    /** 列表（顺带幂等种子）——读取与种子同一份实现在 {@link PhaseSupport#listPhases}。 */
    private Object list(ScriptContext ctx, long projectId) {
        return ctx.ok(PhaseSupport.listPhases(ctx, projectId));
    }

    private Object create(ScriptContext ctx, long projectId) {
        Map<String, Object> body = ctx.request.body();
        String name = MeetingList.text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "请给出阶段名称");
        }
        // existsName 是 count 查询，**总有结果行**——判「非空」等于恒真。
        // 必须读 count 值：c > 0 才叫同名已存在。
        Map<String, Object> dup = ctx.db.one(ctx.sql("project-board.phase.existsName"),
                Arrays.asList(projectId, name));
        if (dup != null && ((Number) dup.get("c")).intValue() > 0) {
            return ctx.error(1005, "同名阶段已存在");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("project-board.phase.insert"), Arrays.asList(
                projectId, name, PhaseSupport.nextOrder(ctx, projectId), "PENDING",
                MeetingList.text(body.get("plannedStart")), MeetingList.text(body.get("plannedEnd")),
                MeetingList.text(body.get("owner")), MeetingList.text(body.get("note")),
                now, now));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        return ctx.ok(result);
    }
}
