package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首页**数据看板**（原生报表，替代原来的 Grafana 内嵌）：把「内核内置 + 各插件清单声明」的
 * **报表小组件**聚合起来返回。
 *
 * <p><b>解耦</b>：内核**不硬编码任何业务表**——每个插件在自己的 `plugin.json` 里用 `dashboard` 段声明
 * 小组件（{@code {key, title, kind, sql, order?, days?}}），SQL 放在自己的 `sql/*.sql`（按 key 引用）。
 * 内核只做四件事：**遍历 → 执行 SQL → 按 {@code kind} 整形 → 排序返回**。这样「首页展示哪些维度」
 * 由各插件自己决定，内核与业务互不依赖（零插件时仍返回内核自己的两个维度）。</p>
 *
 * <p>取数失败（表不存在、key 未登记、SQL 报错）一律**跳过该小组件并记 warn**——半装 / 零插件状态下
 * 首页不该被一个坏 widget 搞挂（与 {@code SystemRoutes.metrics()} 的容错同口径）。</p>
 */
public class DashboardRoutes {

    private static final Logger log = LoggerFactory.getLogger(DashboardRoutes.class);

    /** 内核**内置**小组件（SQL 见 {@code kernel.sql} 的 `kernel.dashboard.*`）。 */
    private static final List<Map<String, Object>> KERNEL_WIDGETS = List.of(
            widget("resources", "平台资源总览", "stat", "kernel.dashboard.resources", 0, null),
            widget("newUsers", "近 30 天新增用户", "line", "kernel.dashboard.newUsers", 100, 30));

    private final PluginRegistry plugins;
    private final Database database;

    public DashboardRoutes(PluginRegistry plugins, Database database) {
        this.plugins = plugins;
        this.database = database;
    }

    public void register(Router router) {
        // 登录即可读：报表是平台级汇总，不含密钥；数据不按项目隔离（与指标端点同口径）
        router.add("GET", "/api/v1/system/dashboard", (ctx -> ctx.ok(report())));
        // 项目聚合看板（S-143 P1）：按项目聚合各插件声明的 `projectDashboard` 小组件；
        // 当前项目由 ProjectResolver 按 slug 解析（可见性已把关，PUBLIC/成员/ADMIN 各按规则）。
        router.add("GET", "/api/v1/projects/{slug}/overview",
                (ctx -> ctx.ok(reportProject(ctx))));
    }

    /** 聚合所有小组件：内核内置 + 各启用插件清单声明的；各自取数整形，再按 order 排序。 */
    private List<Map<String, Object>> report() {
        List<Map<String, Object>> specs = new ArrayList<>(KERNEL_WIDGETS);
        for (PluginLoader.LoadedPlugin plugin : plugins.active()) {
            PluginManifest manifest = plugin.manifest;
            List<Map<String, Object>> declared = manifest == null ? null : manifest.dashboard;
            if (manifest == null || manifest.id == null || declared == null) {
                continue;
            }
            for (Map<String, Object> spec : declared) {
                Map<String, Object> scoped = new LinkedHashMap<>(spec);
                scoped.put("plugin", manifest.id);
                specs.add(scoped);
            }
        }
        specs.sort(Comparator.comparingLong(spec -> asLong(spec.get("order"))));
        List<Map<String, Object>> widgets = new ArrayList<>();
        for (Map<String, Object> spec : specs) {
            Map<String, Object> widget = resolve(spec);
            if (widget != null) {
                widgets.add(widget);
            }
        }
        return widgets;
    }

    /** 聚合**当前项目**的小组件：各启用插件声明的 `projectDashboard` 段，SQL 带一个 {@code ?}＝项目 id。 */
    private Map<String, Object> reportProject(ScriptContext ctx) {
        if (ctx.project == null) {
            throw ApiException.business("未解析到当前项目");
        }
        long projectId = ((Number) ctx.project.get("id")).longValue();
        List<Map<String, Object>> specs = new ArrayList<>();
        // 内核自带一个示例组件（项目成员数），P1 即可独立验；其余由各插件在 plugin.json 声明。
        specs.add(widget("project.members", "项目成员", "stat", "kernel.projectDashboard.members", 0, null));
        for (PluginLoader.LoadedPlugin plugin : plugins.active()) {
            PluginManifest manifest = plugin.manifest;
            List<Map<String, Object>> declared = manifest == null ? null : manifest.projectDashboard;
            if (manifest == null || manifest.id == null || declared == null) {
                continue;
            }
            for (Map<String, Object> spec : declared) {
                Map<String, Object> scoped = new LinkedHashMap<>(spec);
                scoped.put("plugin", manifest.id);
                specs.add(scoped);
            }
        }
        specs.sort(Comparator.comparingLong(spec -> asLong(spec.get("order"))));
        List<Map<String, Object>> widgets = new ArrayList<>();
        for (Map<String, Object> spec : specs) {
            Map<String, Object> widget = resolveProject(spec, projectId);
            if (widget != null) {
                widgets.add(widget);
            }
        }
        return Map.of("projectId", projectId, "widgets", widgets);
    }

    /** 执行一个带项目参数的小组件 SQL 并整形；失败返回 null（跳过）。 */
    private Map<String, Object> resolveProject(Map<String, Object> spec, long projectId) {
        Object sqlKey = spec.get("sql");
        Object kind = spec.get("kind");
        if (sqlKey == null || kind == null) {
            return null;
        }
        try {
            String sql = SqlCatalog.sql(sqlKey.toString());
            List<Map<String, Object>> rows = database.query(sql, List.of(projectId));
            Map<String, Object> widget = new LinkedHashMap<>();
            widget.put("key", spec.get("key"));
            widget.put("plugin", spec.get("plugin"));
            widget.put("title", spec.get("title"));
            widget.put("kind", kind);
            widget.put("data", shape(kind.toString(), rows));
            return widget;
        } catch (RuntimeException error) {
            log.warn("项目看板小组件取数失败（跳过）：key={} sql={} 项目={} 原因={}",
                    spec.get("key"), sqlKey, projectId, error.getMessage());
            return null;
        }
    }

    /** 执行一个小组件的 SQL 并整形；失败返回 null（跳过）。 */
    private Map<String, Object> resolve(Map<String, Object> spec) {
        Object sqlKey = spec.get("sql");
        Object kind = spec.get("kind");
        if (sqlKey == null || kind == null) {
            return null;
        }
        try {
            String sql = SqlCatalog.sql(sqlKey.toString());
            Object days = spec.get("days");
            List<Map<String, Object>> rows = days instanceof Number
                    ? database.query(sql, List.<Object>of(cutoff(((Number) days).intValue())))
                    : database.query(sql);
            Map<String, Object> widget = new LinkedHashMap<>();
            widget.put("key", spec.get("key"));
            widget.put("plugin", spec.get("plugin"));
            widget.put("title", spec.get("title"));
            widget.put("kind", kind);
            widget.put("data", shape(kind.toString(), rows));
            return widget;
        } catch (RuntimeException error) {
            log.warn("报表小组件取数失败（跳过）：key={} sql={} 原因={}",
                    spec.get("key"), sqlKey, error.getMessage());
            return null;
        }
    }

    /** 「近 N 天」的截止日期（`yyyy-MM-dd`）：由调用方算出后作 `?` 传入，避开各方言 now() 差异。 */
    private static String cutoff(int days) {
        return LocalDate.now(java.time.ZoneId.of(Timestamps.zoneId())).minusDays(days).toString();
    }

    /**
     * SQL 列 → 前端形状。`table` 行透传；`line` 取 `(x, y[, series])`；`stat` / `bar` 取 `(label, value)`。
     * 列顺序即 `select` 顺序（{@code Database.row} 用 `LinkedHashMap` 保序）。
     */
    private static List<Map<String, Object>> shape(String kind, List<Map<String, Object>> rows) {
        if ("table".equals(kind)) {
            return rows;
        }
        boolean line = "line".equals(kind);
        boolean withSeries = line && !rows.isEmpty() && rows.get(0).size() >= 3;
        List<Map<String, Object>> shaped = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Iterator<Object> values = row.values().iterator();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put(line ? "x" : "label", values.hasNext() ? values.next() : null);
            item.put(line ? "y" : "value", values.hasNext() ? values.next() : null);
            if (withSeries) {
                item.put("series", values.hasNext() ? values.next() : null);
            }
            shaped.add(item);
        }
        return shaped;
    }

    private static Map<String, Object> widget(String key, String title, String kind, String sql,
                                              int order, Integer days) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("key", "kernel." + key);
        spec.put("plugin", "kernel");
        spec.put("title", title);
        spec.put("kind", kind);
        spec.put("sql", sql);
        spec.put("order", order);
        if (days != null) {
            spec.put("days", days);
        }
        return spec;
    }

    private static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(value.toString().trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
