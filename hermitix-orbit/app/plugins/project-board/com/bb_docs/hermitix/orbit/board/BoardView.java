package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 看板（`GET .../board`，需 `board:view`）——一次返回阶段与其卡片。
 *
 * <p>工作空间隔离：project_id + work_type 取自 `ctx`。卡片 key 形如 `PAY-128`。</p>
 */
public class BoardView implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String prefix = (String) ctx.project.get("slug");

        List<Map<String, Object>> lanes = ctx.db.list(
                ctx.sql("project-board.lane.list"),
                Arrays.asList(projectId, workType));

        // 还没有阶段就先把默认阶段建出来：新建项目 / 新工作类型打开看板即可用
        if (lanes.isEmpty()) {
            lanes = ensureDefaultLanes(ctx, projectId, workType);
        }

        // 默认只看未归档；`?archived=1` 时连归档的一起给（前端「显示已归档」开关）
        boolean includeArchived = "1".equals(ctx.request.param("archived"));
        List<Map<String, Object>> todos = ctx.db.list(
                ctx.sql("project-board.todo.viewList")
                        + (includeArchived ? "" : ctx.sql("project-board.todo.viewList.archived"))
                        + ctx.sql("project-board.todo.viewList.order"),
                Arrays.asList(projectId, workType));

        // 阶段 id → 卡片桶；阶段顺序即 order_index 顺序
        Map<Long, List<Map<String, Object>>> byLane = new LinkedHashMap<>();
        for (Map<String, Object> lane : lanes) {
            lane.put("isDone", BoardSupport.toBool(lane.get("isDone")));
            List<Map<String, Object>> bucket = new ArrayList<>();
            lane.put("todos", bucket);
            byLane.put(((Number) lane.get("id")).longValue(), bucket);
        }
        for (Map<String, Object> todo : todos) {
            todo.put("key", BoardSupport.key(prefix, todo.get("id")));
            todo.put("tags", BoardSupport.tagsToList(todo.get("tags")));
            List<Map<String, Object>> bucket = byLane.get(((Number) todo.get("laneId")).longValue());
            if (bucket != null) {
                bucket.add(todo);
            }
        }
        return ctx.ok(Map.of("lanes", lanes));
    }

    /**
     * 工作空间还没有阶段时建一套默认阶段。
     *
     * <p>阶段名可在**基础配置**里改（`sys_config` 的 `board.default.lanes`，逗号分隔；**最后一个是 Done 阶段**），
     * 未配置则用内置默认「待处理, 处理中, 待验证, 已完成」。惰性创建：阶段表归本插件所有。</p>
     */
    private static List<Map<String, Object>> ensureDefaultLanes(ScriptContext ctx, long projectId, String workType) {
        Map<String, Object> configuredRow = ctx.db.one(
                ctx.sql("project-board.config.defaultLanes"));
        Object configured = configuredRow == null ? null : configuredRow.get("config_value");
        List<String> names = new ArrayList<>();
        for (String part : (configured == null ? "待处理,处理中,待验证,已完成" : configured.toString()).split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                names.add(trimmed);
            }
        }
        if (names.isEmpty()) {
            names = List.of("待处理", "处理中", "待验证", "已完成");
        }
        List<String> palette = List.of("#8c8c8c", "#1890ff", "#52c41a", "#faad14", "#eb2f96", "#722ed1");
        String now = ctx.now();
        for (int index = 0; index < names.size(); index++) {
            // 最后一个阶段是 Done（完成态）
            boolean isDone = index == names.size() - 1;
            ctx.db.insert(
                    ctx.sql("project-board.lane.insertBasic"),
                    Arrays.asList(projectId, workType, names.get(index), isDone ? 1 : 0, index,
                            palette.get(index % palette.size()), now, now));
        }
        return ctx.db.list(
                ctx.sql("project-board.lane.list"),
                Arrays.asList(projectId, workType));
    }

}
