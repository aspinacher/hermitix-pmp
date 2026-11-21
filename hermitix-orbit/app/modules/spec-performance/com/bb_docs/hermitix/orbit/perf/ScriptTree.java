package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;

/**
 * JMeter 脚本的**步骤树**（`GET .../scenarios/{id}/script-tree`，需 `scenario:view`）。
 *
 * <p>把 `.jmx` 解析成树给前端左侧展示（JMeter 的元件树）：线程组 → 取样器 / 配置元件 / 逻辑控制器 …，
 * 每个节点带 `id`（地址）、`name`、`type`（元件类名）、`enabled`，以及 `attrs` / `props` /
 * `collections` 三类属性——「调试」里的 JMeter 风格脚本编辑器据此渲染与改回，
 * 读写细节见 {@link JmxElements}，回写见 {@link ScriptElementSave}。</p>
 */
public class ScriptTree implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        String xml = JmxSource.read(ctx, scenarioId, projectId, workType);
        if (xml == null) {
            return ctx.ok(List.of());
        }
        try {
            return ctx.ok(JmxElements.tree(xml));
        } catch (Exception ex) {
            return ctx.error(1006, "解析脚本失败：" + ex.getMessage());
        }
    }

    // 树与属性的读写都在 JmxElements（解析侧）；这里只负责取脚本与返回
}
