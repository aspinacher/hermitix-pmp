package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 看板**导入**（`POST .../board/import`，需 `project:configure`）——导入 {@link BoardExport} 产出的 JSON。
 *
 * <p>入参 `{ mode: MERGE|REPLACE, lanes: [{name, isDone, color, todos: [...]}] }`：
 * - **MERGE**（默认）：阶段按名字复用 / 新建，卡片追加；**忽略**导入的 `isDone`（避免出现第二个 Done 阶段）；
 * - **REPLACE**：先软删本工作空间的卡片、删掉全部阶段，再导入（`isDone` 生效）。</p>
 */
public class BoardImport implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        List<Map<String, Object>> lanes = rows(body.get("lanes"));
        if (lanes.isEmpty()) {
            return ctx.error(1001, "没有可导入的阶段（lanes 为空）");
        }
        String mode = body.get("mode") == null ? "MERGE" : body.get("mode").toString().trim().toUpperCase();
        boolean replace = "REPLACE".equals(mode);

        Map<String, Object> result = importBoard(ctx, projectId, workType, lanes, replace);
        result.put("mode", replace ? "REPLACE" : "MERGE");
        return ctx.ok(result);
    }

    /**
     * 把一批阶段 / 卡片导入某个工作空间（项目 × 工作类型），返回 `{lanes, todos}` 计数。
     * 项目级导入（{@link ProjectBoardImport}）按工作类型逐个调它。
     *
     * <p>S-53：**全程一个事务**，卡片**分块多行插入**。原来是逐条 `insert`（每条一次往返、且各自提交），
     * 4400+ 卡片时把请求超时撑爆。块大小见 {@link #CHUNK}。</p>
     */
    static Map<String, Object> importBoard(ScriptContext ctx, long projectId, String workType,
                                           List<Map<String, Object>> lanes, boolean replace) {
        return ctx.db.tx(() -> importInTx(ctx, projectId, workType, lanes, replace));
    }

    private static Map<String, Object> importInTx(ScriptContext ctx, long projectId, String workType,
                                                  List<Map<String, Object>> lanes, boolean replace) {
        String now = ctx.now();

        if (replace) {
            ctx.db.execute(ctx.sql("project-board.todo.softDeleteByScope"),
                    Arrays.asList(projectId, workType));
            ctx.db.execute(ctx.sql("project-board.lane.deleteByScope"),
                    Arrays.asList(projectId, workType));
        }

        int nextOrder = nextOrder(ctx, projectId, workType);
        int laneCount = 0;
        int todoCount = 0;
        for (Map<String, Object> lane : lanes) {
            String name = text(lane.get("name"));
            if (name == null) {
                continue;
            }
            long laneId = laneId(ctx, projectId, workType, name, lane, replace, nextOrder++, now);
            laneCount++;
            double rank = 0;
            // 攒多行插入：每块一条 `INSERT ... VALUES (?…),(?…)`。
            // 参数用可变列表——`List.of` 不收 null（指派/说明等字段常为空）。
            StringBuilder values = new StringBuilder();
            List<Object> batch = new ArrayList<>();
            int pending = 0;
            for (Map<String, Object> todo : rows(lane.get("todos"))) {
                String title = text(todo.get("title"));
                if (title == null) {
                    continue;
                }
                rank += 1024;
                if (pending > 0) {
                    values.append(',');
                }
                values.append(TUPLE);
                batch.addAll(Arrays.asList(projectId, workType, laneId, title, text(todo.get("description")),
                        text(todo.get("priority")) == null ? "MEDIUM" : text(todo.get("priority")),
                        text(todo.get("assignee")), BoardSupport.joinTags(todo.get("tags")), rank, 1,
                        ctx.user == null ? null : ctx.user.get("username"), now, now, 0));
                pending++;
                todoCount++;
                if (pending >= CHUNK) {
                    flushTodos(ctx, values, batch);
                    values.setLength(0);
                    batch.clear();
                    pending = 0;
                }
            }
            if (pending > 0) {
                flushTodos(ctx, values, batch);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lanes", laneCount);
        result.put("todos", todoCount);
        return result;
    }

    /**
     * 多行插入的**一行占位元组** = 14 个 `?`（与 `project-board.todo.insertMulti` 的列一一对应）。
     * 含 `version` / `is_deleted` 也走参数（不写字面量）——源码里因此**不含任何 SQL 文本**，只拼占位符。
     */
    private static final String TUPLE = " (" + "?,".repeat(13) + "?)";

    /** 每块攒多少行：14 列 × 50 = 700 个参数，稳在 SQLite 老版本 999 个变量上限之内。 */
    private static final int CHUNK = 50;

    private static void flushTodos(ScriptContext ctx, StringBuilder values, List<Object> params) {
        ctx.db.execute(ctx.sql("project-board.todo.insertMulti") + values, params);
    }

    /** 阶段按名字复用；没有就新建（MERGE 模式下 isDone 一律 false，避免第二个 Done 阶段）。 */
    private static long laneId(ScriptContext ctx, long projectId, String workType, String name,
                               Map<String, Object> lane, boolean replace, int order, String now) {
        Map<String, Object> existing = ctx.db.one(
                ctx.sql("project-board.lane.idByName"),
                Arrays.asList(projectId, workType, name));
        if (existing != null) {
            return ((Number) existing.get("id")).longValue();
        }
        boolean isDone = replace && BoardSupport.toBool(lane.get("isDone"));
        return ctx.db.insert(ctx.sql("project-board.lane.insertBasic"),
                Arrays.asList(projectId, workType, name, isDone ? 1 : 0, order, text(lane.get("color")), now, now));
    }

    private static int nextOrder(ScriptContext ctx, long projectId, String workType) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("project-board.lane.maxOrder"),
                Arrays.asList(projectId, workType));
        return ((Number) row.get("maxOrder")).intValue() + 1;
    }

    /** 请求体里的数组字段 → 对象列表（非数组 / 缺失即空）。 */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rows(Object value) {
        if (!(value instanceof List)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : (List<Object>) value) {
            if (item instanceof Map) {
                result.add((Map<String, Object>) item);
            }
        }
        return result;
    }

    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
