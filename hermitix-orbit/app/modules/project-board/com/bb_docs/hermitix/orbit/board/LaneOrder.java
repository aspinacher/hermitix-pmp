package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * **阶段排序**（`PUT .../lanes`，需 `project:configure`）——「管理阶段」弹窗的上移 / 下移 / 拖拽落点。
 *
 * <p>请求体 {@code {"ids": [...]}}：按数组顺序把各阶段的 {@code order_index} 重写为 0,1,2…
 * 校验**严格集合相等**——提交的 id 必须正好是当前工作空间这套阶段的全部、且不多不少。
 * 少一个就会留下两个同序（排序结果不再确定）、多一个就是往别的项目 / 工作类型的阶段上下手，
 * 故一律拒绝且**一条都不改**（先校验、后写入）。</p>
 *
 * <p><b>为什么单开一个端点而不是前端逐条 PUT</b>：逐条 PUT 是**非原子**的——中途失败会留下
 * 两个同序的阶段，且「提交的 id 是这套阶段的一个排列」这件事**没有地方可校验**（单条 PUT 只见一个 id）。</p>
 *
 * <p>路径取 {@code PUT .../lanes}（集合级——重排就是「替换这套阶段的顺序」），
 * 与 {@code PUT .../lanes/{laneId}}（单条）不撞。</p>
 */
public class LaneOrder implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Object raw = ctx.request.body().get("ids");
        if (!(raw instanceof List<?> submitted) || submitted.isEmpty()) {
            return ctx.error(1001, "请给出阶段顺序（ids）");
        }
        List<Long> ids = new ArrayList<>();
        for (Object item : submitted) {
            if (!(item instanceof Number number)) {
                return ctx.error(1001, "ids 只能是阶段 id");
            }
            ids.add(number.longValue());
        }
        Set<Long> submittedIds = new LinkedHashSet<>(ids);
        if (submittedIds.size() != ids.size()) {
            return ctx.error(1001, "阶段 id 有重复");
        }

        List<Map<String, Object>> lanes = ctx.db.list(
                ctx.sql("project-board.lane.list"), Arrays.asList(projectId, workType));
        Set<Long> existingIds = new LinkedHashSet<>();
        for (Map<String, Object> lane : lanes) {
            existingIds.add(((Number) lane.get("id")).longValue());
        }
        // 集合相等：不多不少正好是这套阶段（Set.equals 忽略顺序，只比内容）
        if (!submittedIds.equals(existingIds)) {
            return ctx.error(1001, "提交的阶段与当前看板不一致——必须是本工作空间全部阶段的重新排列");
        }

        String now = ctx.now();
        int order = 0;
        for (Long id : ids) {
            ctx.db.execute(ctx.sql("project-board.lane.order"),
                    Arrays.asList(order++, now, id, projectId, workType));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", ids.size());
        return ctx.ok(result);
    }
}
