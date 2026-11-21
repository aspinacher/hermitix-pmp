package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 勾选参与压测的线程组（`PUT .../scenarios/{id}/thread-groups`，需 `scenario:manage`）。
 *
 * <p>入参 `{selected: ["线程组A", ...]}`：名单里的置为参与，其余置为不参与。</p>
 */
public class ThreadGroupSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        Object selectedValue = body.get("selected");
        List<?> selected = selectedValue instanceof List ? (List<?>) selectedValue : List.of();
        Set<String> names = new LinkedHashSet<>();
        for (Object name : selected) {
            if (name != null && !name.toString().isEmpty()) {
                names.add(name.toString());
            }
        }

        List<Map<String, Object>> groups = ctx.db.list(
                ctx.sql("spec-performance.threadGroup.idNameScoped"),
                Arrays.asList(scenarioId, projectId, workType));
        if (groups.isEmpty()) {
            return ctx.error(1004, "还没有解析出线程组");
        }
        ctx.db.tx(() -> {
            for (Map<String, Object> group : groups) {
                ctx.db.execute(ctx.sql("spec-performance.threadGroup.updateSelected"),
                        Arrays.asList(names.contains((String) group.get("name")) ? 1 : 0, group.get("id")));
            }
            return null;
        });
        return ctx.ok(Map.of("selected", new ArrayList<>(names)));
    }
}
