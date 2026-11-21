package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 立即执行（`POST .../scenarios/{id}/start`，需 `scenario:manage`）。
 *
 * <p>入参 `{groups, parallel, onError, note}`；不给 `groups` 时用**场景的压力配置**（没有则用脚本解析值）。
 * 只**登记执行**（PENDING，待执行机消费）——真正的压测由执行机拉起 jmeter 完成。</p>
 */
public class ScenarioStart implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> scenario = ctx.db.one(ctx.sql("spec-performance.scenario.idName"),
                Arrays.asList(scenarioId, projectId, workType));
        if (scenario == null) {
            return ctx.error(1004, "场景不存在");
        }
        String scenarioName = scenario.get("name") == null ? null : scenario.get("name").toString();

        Map<String, Object> body = ctx.request.body();
        List<?> groups = body.get("groups") instanceof List ? (List<?>) body.get("groups") : List.of();
        if (groups.isEmpty()) {
            groups = ctx.db.list(
                    ctx.sql("spec-performance.groupPressure.effective"),
                    Arrays.asList(scenarioId));
        }

        int totalUsers = 0;
        int maxDuration = 0;
        for (Object raw : groups) {
            @SuppressWarnings("unchecked")
            Map<String, Object> group = (Map<String, Object>) raw;
            Integer users = PerfSupport.asInt(group.get("users"));
            totalUsers += users == null ? 0 : users;
            Integer duration = PerfSupport.asInt(group.get("durationSec"));
            if (duration != null && duration > maxDuration) {
                maxDuration = duration;
            }
        }
        boolean parallel = body.get("parallel") == null || truthy(body.get("parallel"));
        Object onErrorValue = body.get("onError");
        String onError = (onErrorValue == null || onErrorValue.toString().isEmpty()
                ? "CONTINUE" : onErrorValue.toString().trim()).toUpperCase();

        String now = ctx.now();
        String username = ctx.user == null ? null : (String) ctx.user.get("username");
        Object note = body.get("note");
        final int usersTotal = totalUsers;
        final int durationMax = maxDuration;
        final List<?> effectiveGroups = groups;
        long[] executionId = {0};
        ctx.db.tx(() -> {
            executionId[0] = ctx.db.insert(
                    ctx.sql("spec-performance.execution.insert"),
                    // 直接执行脚本：无编排，plan_run_id 为空（记录归属编排，见 S-154）
                    Arrays.asList(projectId, workType, scenarioId, null, null, null, 0, null, usersTotal,
                            durationMax > 0 ? durationMax : null, note, username, now, now));
            for (Object raw : effectiveGroups) {
                @SuppressWarnings("unchecked")
                Map<String, Object> group = (Map<String, Object>) raw;
                Object groupName = group.get("groupName") != null ? group.get("groupName") : group.get("name");
                Object mode = group.get("mode");
                Object onErrorGroup = group.get("onError");
                ctx.db.insert(
                        ctx.sql("spec-performance.executionGroup.insert"),
                        Arrays.asList(executionId[0], groupName == null ? "线程组" : groupName,
                                PerfSupport.asInt(group.get("users")), PerfSupport.asInt(group.get("rampUpSec")),
                                PerfSupport.asInt(group.get("durationSec")),
                                (mode == null || mode.toString().isEmpty() ? "ITERATION" : mode.toString()).toUpperCase(),
                                PerfSupport.asInt(group.get("loops")), PerfSupport.asInt(group.get("delaySec")),
                                (onErrorGroup == null || onErrorGroup.toString().isEmpty()
                                        ? "CONTINUE" : onErrorGroup.toString()).toUpperCase()));
            }
            ctx.db.insert(ctx.sql("spec-performance.executionOption.insert"),
                    Arrays.asList(executionId[0], parallel ? 1 : 0, onError));
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", executionId[0]);
        result.put("status", "PENDING");
        result.put("groups", groups.size());
        result.put("users", totalUsers);
        result.put("parallel", parallel);
        result.put("onError", onError);

        // 广播「执行状态变化」：谁关心谁接。没人订阅就什么都不发生；订阅方出错也不影响本次登记。
        ctx.publish(PerfSupport.EVENT_EXECUTION_CHANGED, PerfSupport.payload(
                "executionId", executionId[0], "scenarioId", scenarioId, "scenarioName", scenarioName,
                "projectId", projectId, "workType", workType, "status", "PENDING",
                "users", totalUsers, "operator", ctx.user == null ? null : ctx.user.get("username")));
        return ctx.ok(result);
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        return Boolean.parseBoolean(value.toString());
    }
}
