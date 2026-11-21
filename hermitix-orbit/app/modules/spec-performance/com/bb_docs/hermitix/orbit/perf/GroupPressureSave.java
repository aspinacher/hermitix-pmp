package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 保存场景「压力配置」（`PUT .../scenarios/{id}/group-pressures`，需 `scenario:manage`）。
 *
 * <p>入参 `{items: [{groupName, users, mode, loops, durationSec, rampUpSec, delaySec, onError}]}`，整体替换。</p>
 */
public class GroupPressureSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> body = ctx.request.body();
        List<?> rawItems = body.get("items") instanceof List ? (List<?>) body.get("items") : List.of();
        List<String> allowedModes = List.of("ITERATION", "DURATION");
        List<String> allowedErrors = List.of("CONTINUE", "START_NEXT_LOOP", "STOP_THREAD", "STOP_TEST");

        String now = ctx.now();
        int[] saved = {0};
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("spec-performance.groupPressure.delete"), Arrays.asList(scenarioId));
            ctx.db.execute(ctx.sql("spec-performance.groupPressureExt.delete"), Arrays.asList(scenarioId));
            for (Object raw : rawItems) {
                @SuppressWarnings("unchecked")
                Map<String, Object> item = (Map<String, Object>) raw;
                String groupName = item.get("groupName") == null ? null : item.get("groupName").toString().trim();
                if (groupName == null || groupName.isEmpty()) {
                    continue;
                }
                Object modeValue = item.get("mode");
                String mode = (modeValue == null || modeValue.toString().isEmpty()
                        ? "ITERATION" : modeValue.toString().trim()).toUpperCase();
                if (!allowedModes.contains(mode)) {
                    mode = "ITERATION";
                }
                Object errorValue = item.get("onError");
                String onError = (errorValue == null || errorValue.toString().isEmpty()
                        ? "CONTINUE" : errorValue.toString().trim()).toUpperCase();
                if (!allowedErrors.contains(onError)) {
                    onError = "CONTINUE";
                }
                ctx.db.insert(
                        ctx.sql("spec-performance.groupPressure.insert"),
                        Arrays.asList(scenarioId, groupName, PerfSupport.asInt(item.get("users")), mode,
                                PerfSupport.asInt(item.get("loops")), PerfSupport.asInt(item.get("durationSec")),
                                PerfSupport.asInt(item.get("rampUpSec")), PerfSupport.asInt(item.get("delaySec")),
                                onError, now));
                // 扩展字段（step / RPS / 分配策略）——扩展表
                ctx.db.insert(
                        ctx.sql("spec-performance.groupPressureExt.insert"),
                        Arrays.asList(scenarioId, groupName, PerfSupport.asInt(item.get("stepSec")),
                                flag(item.get("rpsEnabled")), PerfSupport.asInt(item.get("rpsLimit")),
                                PerfSupport.text(item.get("allocStrategy"), "AUTO")));
                saved[0]++;
            }
            return null;
        });
        return ctx.ok(Map.of("saved", saved[0]));
    }

    /** 布尔 → 0/1（前端可能传 true / 1 / "1"）。 */
    private static int flag(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value ? 1 : 0;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0 ? 1 : 0;
        }
        return value != null && ("1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString())) ? 1 : 0;
    }
}
