package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 性能插件的工作空间级设置（`GET .../perf-settings`，需 `scenario:view`）。
 *
 * <p>目前有：**监听器白名单**（解析脚本时按它收敛监听器，见 {@link JmxFormat}）、
 * **执行引擎版本建议清单**、**监控拓扑层级标签建议清单**（S-198）。都存在平台的基础配置
 * （`sys_config`），所以运维侧也能看到。</p>
 *
 * <p><b>「测试目的」已移出本设置</b>（S-100）：它不再是平台级 `sys_config` 候选项，而是**项目维度的字典**
 * ——见 {@code /test-purposes} 与 {@link PerfTestPurposeHandler}。</p>
 */
public class PerfSettingsGet implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        ctx.requireWorkType();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("listenerWhitelist",
                PerfSupport.configText(ctx, JmxFormat.WHITELIST_KEY, JmxFormat.DEFAULT_WHITELIST));
        result.put("defaultListenerWhitelist", JmxFormat.DEFAULT_WHITELIST);
        result.put("configKey", JmxFormat.WHITELIST_KEY);
        // 执行引擎的版本建议清单（下拉候选项；场景仍可自由填）
        result.put("jmeterVersions",
                PerfSupport.configText(ctx, PerfSupport.JMETER_VERSIONS_KEY, PerfSupport.DEFAULT_JMETER_VERSIONS));
        result.put("jdkVersions",
                PerfSupport.configText(ctx, PerfSupport.JDK_VERSIONS_KEY, PerfSupport.DEFAULT_JDK_VERSIONS));
        // 监控拓扑层级标签的建议清单（S-198；层级自由文本，清单只是下拉候选）
        result.put("monitorLevels",
                PerfSupport.configText(ctx, PerfSupport.MONITOR_LEVELS_KEY, PerfSupport.DEFAULT_MONITOR_LEVELS));
        // 压测引擎清单（S-64，**数据驱动**，可自定义）：前端「压测引擎」下拉 + 编辑器按引擎能力分发
        result.put("engines", PerfSupport.engines(ctx));
        result.put("defaultEngines", PerfSupport.DEFAULT_ENGINES);
        // S-290 P1：**元件描述符覆盖**（sys_config `perf.elementDescriptors`，JSON 对象：类型 → Def）——
        // 前端查看器以内置描述符兜底、此处的条目按类型覆盖 ⇒ JMeter 出新插件元件时，
        // 管理员在这里加一条描述符即可集成，**平台不用改代码发版**。解析失败按空覆盖（内置仍兜底）。
        result.put("elementDescriptorOverrides", elementDescriptorOverrides(ctx));
        return ctx.ok(result);
    }

    /**
     * 读 sys_config 的 {@code perf.elementDescriptors}（JSON 对象：元件类型 → 面板描述符 Def）。
     *
     * <p>取不到 / 不是合法 JSON ⇒ 空对象（前端以内置描述符兜底——S-290 P1 的口径是
     * 「覆盖」不是「替换」，管理员的描述符写错不能把既有元件面板弄挂）。</p>
     */
    private static Map<String, Object> elementDescriptorOverrides(ScriptContext ctx) {
        String raw = PerfSupport.configText(ctx, "perf.elementDescriptors", "");
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return new ObjectMapper().readValue(raw,
                    new TypeReference<Map<String, Object>>() { });
        } catch (RuntimeException ignored) {
            // Jackson 3 的解析异常是非受检的——写错的 JSON 按空覆盖处理（内置仍兜底）
            return Map.of();
        }
    }
}
