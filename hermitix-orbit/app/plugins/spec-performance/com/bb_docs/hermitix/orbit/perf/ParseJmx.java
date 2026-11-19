package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析场景的 JMeter 脚本（`POST .../scenarios/{id}/parse-jmx`，需 `scenario:manage`）。
 *
 * <p>抽出**全部线程组**存进 `perf_thread_group`；重复解析会**保留原有的勾选状态**（按线程组名匹配）。</p>
 */
public class ParseJmx implements ApiHandler {

    private static final Logger log = LoggerFactory.getLogger(ParseJmx.class);

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        String xml = JmxSource.read(ctx, scenarioId, projectId, workType);
        if (xml == null) {
            return ctx.error(1004, "请先上传或保存 JMeter 脚本（.jmx）");
        }

        // **自动格式化监听器**（加载/解析时执行，不需要单独按钮）：
        // 白名单以外的监听器移除；没有「查看结果树」就补一个。改动了就存成一版新脚本，
        // 之后一切都基于这一版（脚本版本链是「当前脚本」的唯一事实来源）。
        List<String> removedListeners = List.of();
        boolean addedTree = false;
        try {
            JmxFormat.Result formatted = JmxFormat.normalize(xml, listenerWhitelist(ctx));
            if (formatted.changed()) {
                Map<String, Object> current = ScriptDraft.current(ctx, scenarioId, projectId, workType);
                String filename = current == null || current.get("filename") == null
                        ? "scenario.jmx" : current.get("filename").toString();
                PerfSupport.saveScriptVersion(ctx, scenarioId, filename, formatted.xml(), "格式化监听器");
                xml = formatted.xml();
                removedListeners = formatted.removed();
                addedTree = formatted.addedViewResultsTree();
            }
        } catch (Exception ex) {
            // 格式化失败不该挡住解析：按原脚本继续，记一条警告
            log.warn("格式化监听器失败（按原脚本解析）：{}", ex.getMessage());
        }

        List<Map<String, Object>> groups;
        try {
            groups = parseGroups(xml);
        } catch (Exception ex) {
            return ctx.error(1006, "解析 JMeter 脚本失败：" + ex.getMessage());
        }
        if (groups.isEmpty()) {
            return ctx.error(1006, "没在脚本里找到线程组（ThreadGroup），请确认是有效的 .jmx");
        }

        // 保留原有勾选：同名线程组沿用之前的 selected
        Map<String, Integer> selectedByName = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(
                ctx.sql("spec-performance.threadGroup.nameSelected"), Arrays.asList(scenarioId))) {
            selectedByName.put((String) row.get("name"), ((Number) row.get("selected")).intValue());
        }

        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("spec-performance.threadGroup.delete"), Arrays.asList(scenarioId));
            int index = 0;
            for (Map<String, Object> group : groups) {
                String name = (String) group.get("name");
                int selected = selectedByName.containsKey(name) ? selectedByName.get(name) : 1;
                ctx.db.insert(
                        ctx.sql("spec-performance.threadGroup.insert"),
                        Arrays.asList(scenarioId, name, group.get("numThreads"), group.get("rampUpSec"),
                                group.get("durationSec"), selected, index));
                index++;
            }
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("groups", ctx.db.list(
                ctx.sql("spec-performance.threadGroup.list"),
                Arrays.asList(scenarioId)));
        // 格式化结果一并返回，界面据此提示「移除了 N 个监听器 / 补了查看结果树」
        result.put("removedListeners", removedListeners);
        result.put("addedViewResultsTree", addedTree);
        return ctx.ok(result);
    }

    /** 监听器白名单：基础配置 `perf.listener.whitelist`（逗号分隔的 guiclass/标签名），缺省只留查看结果树。 */
    private static List<String> listenerWhitelist(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.config.value"),
                Arrays.asList(JmxFormat.WHITELIST_KEY));
        String raw = row == null || row.get("value") == null ? "" : row.get("value").toString().trim();
        if (raw.isEmpty()) {
            raw = JmxFormat.DEFAULT_WHITELIST;
        }
        List<String> whitelist = new ArrayList<>();
        for (String item : raw.split(",")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                whitelist.add(trimmed);
            }
        }
        return whitelist;
    }

    /**
     * 从 .jmx 文本里抽出全部线程组的关键参数。
     *
     * <p>按**标签含 `ThreadGroup`** 匹配——除了标准 `ThreadGroup`，还认 `SetupThreadGroup` /
     * `PostThreadGroup` / `ConcurrencyThreadGroup`（并发线程组插件）等；
     * 非标准线程组的 `num_threads` 之类属性名不同、取不到值就留空，由「压力配置」里手工填。</p>
     */
    static List<Map<String, Object>> parseGroups(String xml) throws Exception {
        List<Map<String, Object>> groups = new ArrayList<>();
        org.w3c.dom.NodeList all = Jmx.parse(xml).getElementsByTagName("*");
        int order = 0;
        for (int i = 0; i < all.getLength(); i++) {
            Element group = (Element) all.item(i);
            if (!group.getTagName().contains("ThreadGroup")) {
                continue;
            }
            order++;
            String name = Jmx.attr(group, "testname");
            name = name == null ? null : name.trim();
            if (name == null || name.isEmpty()) {
                name = "线程组 " + order;
            }
            boolean scheduler = Jmx.boolProp(group, "ThreadGroup.scheduler");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("type", group.getTagName());
            item.put("numThreads", Jmx.intProp(group, "ThreadGroup.num_threads"));
            item.put("rampUpSec", Jmx.intProp(group, "ThreadGroup.ramp_time"));
            item.put("durationSec", scheduler ? Jmx.intProp(group, "ThreadGroup.duration") : null);
            groups.add(item);
        }
        return groups;
    }
}
