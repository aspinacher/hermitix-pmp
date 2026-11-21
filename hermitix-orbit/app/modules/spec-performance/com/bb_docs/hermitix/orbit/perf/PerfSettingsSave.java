package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 保存性能插件的工作空间级设置（`PUT .../perf-settings`，需 `scenario:manage`）。
 *
 * <p>请求体 `{listenerWhitelist: "ViewResultsFullVisualizer,BackendListener"}`——逗号分隔的
 * **guiclass 或标签名**；写进平台基础配置的 `perf.listener.whitelist`，解析脚本时立即生效。</p>
 */
public class PerfSettingsSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        ctx.requireWorkType();

        String whitelist = PerfSupport.text(ctx.request.body().get("listenerWhitelist"),
                JmxFormat.DEFAULT_WHITELIST);
        upsert(ctx, JmxFormat.WHITELIST_KEY, whitelist);
        // 执行引擎版本清单：**给了才写**（运维也可只在「基础配置」页维护这两项）
        Object jmeterVersions = ctx.request.body().get("jmeterVersions");
        if (jmeterVersions != null) {
            upsert(ctx, PerfSupport.JMETER_VERSIONS_KEY, jmeterVersions.toString().trim());
        }
        Object jdkVersions = ctx.request.body().get("jdkVersions");
        if (jdkVersions != null) {
            upsert(ctx, PerfSupport.JDK_VERSIONS_KEY, jdkVersions.toString().trim());
        }
        // 监控拓扑层级标签建议清单（S-198）：同样「给了才写」
        Object monitorLevels = ctx.request.body().get("monitorLevels");
        if (monitorLevels != null) {
            upsert(ctx, PerfSupport.MONITOR_LEVELS_KEY, monitorLevels.toString().trim());
        }
        return ctx.ok(Map.of("listenerWhitelist", whitelist));
    }

    /** 有则更新、无则插入一条 `sys_config`。 */
    private static void upsert(ScriptContext ctx, String key, String value) {
        int updated = ctx.db.execute(ctx.sql("spec-performance.config.update"),
                Arrays.asList(value, key));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.config.insert"),
                    Arrays.asList(key, value));
        }
    }
}
