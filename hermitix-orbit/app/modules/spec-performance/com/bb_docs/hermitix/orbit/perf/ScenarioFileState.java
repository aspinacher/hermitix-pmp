package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 设置场景文件的**启用状态**（`PUT .../scenarios/{id}/files/state`，需 `scenario:manage`）。
 *
 * <p>对应「已存在的文件」对话框里的勾选：请求体 `{ enabledFileIds: [1, 3] }`——列表里的文件置为启用，
 * 本场景其余文件置为停用（**只作用于本场景**，别的场景的文件一律不碰）。</p>
 */
public class ScenarioFileState implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Object value = ctx.request.body().get("enabledFileIds");
        List<Long> enabled = new ArrayList<>();
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                Long id = PerfSupport.asLong(item);
                if (id != null) {
                    enabled.add(id);
                }
            }
        }

        // 先把本场景的文件整体置为停用，再把选中的置为启用（只认本场景的文件，避免越权）
        for (Map<String, Object> row : ctx.db.list(
                ctx.sql("spec-performance.scenarioFile.idsInScenario"),
                Arrays.asList(scenarioId, projectId, workType))) {
            long fileId = ((Number) row.get("id")).longValue();
            int target = enabled.contains(fileId) ? 1 : 0;
            int updated = ctx.db.execute(ctx.sql("spec-performance.fileState.update"),
                    Arrays.asList(target, fileId));
            if (updated == 0) {
                ctx.db.insert(ctx.sql("spec-performance.fileState.insert"),
                        Arrays.asList(fileId, target));
            }
        }

        return ctx.ok(Map.of("enabled", enabled.size()));
    }
}
