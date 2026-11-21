package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 改**一个元件**的属性（`POST .../scenarios/{id}/script/element`，需 `scenario:manage`）。
 *
 * <p>给「调试」里的 **JMeter 风格脚本编辑器**用：按**地址**（`script-tree` 给的 `id`，如 `0/1/2`）
 * 找到元件，改它的 XML 属性（`testname` / `enabled` / `guiclass`…）与**标量属性**
 * （`stringProp` / `boolProp` / `intProp`…），然后存成一版**新脚本**——等价于在 JMeter 里改元件，
 * 只是从网页改；历史仍在（可回滚）。</p>
 *
 * <p>请求体：`{path, attrs: {...}, props: [{tag, name, value}]}`。
 * 地址对不上（脚本被别处改过）时返回 1004，让界面刷新重试——**不做"猜"**。</p>
 */
public class ScriptElementSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        String path = PerfSupport.text(ctx.request.body().get("path"), null);
        if (path == null) {
            return ctx.error(1001, "缺少元件地址 path");
        }

        Map<String, Object> current = ScriptDraft.current(ctx, scenarioId, projectId, workType);
        if (current == null) {
            return ctx.error(1004, "还没有脚本：请先上传或保存 .jmx");
        }
        String filename = current.get("filename") == null ? "scenario.jmx" : current.get("filename").toString();
        String xml = current.get("content").toString();

        Document doc;
        Element element;
        try {
            doc = Jmx.parse(xml);
            element = JmxElements.at(doc, path);
        } catch (Exception ex) {
            return ctx.error(1006, "解析脚本失败：" + ex.getMessage());
        }
        if (element == null) {
            return ctx.error(1004, "找不到该元件（地址 " + path + "）：脚本可能已变化，请刷新后重试");
        }

        Object rawAttrs = ctx.request.body().get("attrs");
        @SuppressWarnings("unchecked")
        Map<String, Object> attrs = rawAttrs instanceof Map ? (Map<String, Object>) rawAttrs : Map.of();
        JmxElements.apply(doc, element, attrs, PerfSupport.rows(ctx.request.body().get("props")));

        try {
            // S-103：落工作副本（不产生版本）；点「保存」才提交
            ScriptDraft.write(ctx, scenarioId, filename, Jmx.serialize(doc));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("draft", true);
            result.put("path", path);
            return ctx.ok(result);
        } catch (Exception ex) {
            return ctx.error(1006, "暂存脚本失败：" + ex.getMessage());
        }
    }
}
