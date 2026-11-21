package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 脚本调试 / 校验（`POST .../scenarios/{id}/debug-script`，需 `scenario:manage`）。
 *
 * <p>不启动压测，只对当前 `.jmx` 做**静态检查**并给出诊断：能否解析、有几个线程组、
 * 用到参数化文件却没有上传、用到 JSR223/BeanShell 却没有扩展包等。</p>
 */
public class DebugScript implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> current = ScriptDraft.current(ctx, scenarioId, projectId, workType);
        if (current == null) {
            return ctx.ok(diagnostic(false, null, List.of(
                    diagnosticItem("error", "还没有脚本：请先上传或保存 .jmx"))));
        }
        String sourceName = (String) current.get("filename");
        String xml = current.get("content").toString();

        List<Map<String, String>> diagnostics = new ArrayList<>();
        List<String> groupNames = new ArrayList<>();
        try {
            org.w3c.dom.NodeList found = Jmx.parse(xml).getElementsByTagName("ThreadGroup");
            for (int i = 0; i < found.getLength(); i++) {
                String name = Jmx.attr((Element) found.item(i), "testname");
                groupNames.add(name == null || name.trim().isEmpty() ? "线程组 " + (i + 1) : name.trim());
            }
        } catch (Exception ex) {
            return ctx.ok(diagnostic(false, sourceName, List.of(
                    diagnosticItem("error", "XML 解析失败：" + ex.getMessage()))));
        }

        if (groupNames.isEmpty()) {
            diagnostics.add(diagnosticItem("error", "没有找到任何线程组（ThreadGroup）——脚本无法压测"));
        } else {
            diagnostics.add(diagnosticItem("ok", "解析出 " + groupNames.size() + " 个线程组：" + String.join("、", groupNames)));
        }

        // 用到参数化却没有数据文件
        if (xml.contains("CSVDataSet") && ctx.db.count(
                ctx.sql("spec-performance.scenarioFile.countByKind"),
                Arrays.asList(scenarioId, "DATA")) == 0) {
            diagnostics.add(diagnosticItem("warn", "脚本里用了 CSV 数据文件（CSVDataSet），但场景里没有上传「参数化文件」"));
        }
        // 用到脚本元件却没有扩展包
        if ((xml.contains("JSR223") || xml.contains("BeanShell")) && ctx.db.count(
                ctx.sql("spec-performance.scenarioFile.countByKind"),
                Arrays.asList(scenarioId, "JAR")) == 0) {
            diagnostics.add(diagnosticItem("info", "脚本里用了 JSR223 / BeanShell，若依赖第三方库请上传「扩展包(.jar)」"));
        }
        // 多线程组但只勾选了一个
        int selected = (int) ctx.db.count(
                ctx.sql("spec-performance.threadGroup.countSelected"), Arrays.asList(scenarioId));
        if (groupNames.size() > 1 && selected > 0 && selected < groupNames.size()) {
            diagnostics.add(diagnosticItem("info",
                    "有 " + groupNames.size() + " 个线程组，本次只勾选 " + selected + " 个参与压测"));
        }

        boolean ok = diagnostics.stream().noneMatch(item -> "error".equals(item.get("level")));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", ok);
        result.put("source", sourceName);
        result.put("threadGroups", groupNames.size());
        result.put("diagnostics", diagnostics);
        return ctx.ok(result);
    }

    private static Map<String, String> diagnosticItem(String level, String message) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("level", level);
        item.put("message", message);
        return item;
    }

    private static Map<String, Object> diagnostic(boolean ok, String source, List<Map<String, String>> diagnostics) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", ok);
        result.put("source", source);
        result.put("diagnostics", diagnostics);
        return result;
    }
}
