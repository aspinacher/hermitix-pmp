package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;

import java.util.List;
import java.util.Map;

/**
 * **EngineInstall 调谐兜底**（S-309 R4，42 册 §4.2）——每 60s 扫全部装机声明逐条调谐：
 * Pending/Failed → 生成装机编排；Installing → 读 run 终态收敛 Installed/Failed。
 * 与手动的 POST /{id}/reconcile 走同一入口（{@link EngineInstallHandler#reconcile}），
 * 单条失败只记日志不拖垮整轮（ScheduledTaskHandler 契约）。
 */
public class EngineInstallScheduler implements ScheduledTaskHandler {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(EngineInstallScheduler.class);

    @Override
    public void handle(ScriptContext ctx) {
        for (Map<String, Object> row : ctx.db.list(ctx.sql("ops.resource.byKind"), List.of("EngineInstall"))) {
            try {
                EngineInstallHandler.reconcile(ctx, row, ctx.now());
            } catch (Exception e) {
                log.warn("EngineInstall 调谐失败：name={} err={}", row.get("name"), e.getMessage());
            }
        }
    }
}
