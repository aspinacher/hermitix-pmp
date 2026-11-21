package com.bb_docs.hermitix.orbit.daily;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作汇报列表 / 新建（`GET` / `POST .../worklogs`，`daily:view` / `daily:manage`）。
 *
 * <p>汇报是**项目级**（`project_id` + `work_type`）：`kind` = DAILY / WEEKLY / MONTHLY，`period` 是周期标识
 * （日报 `2026-10-13` / 周报 `2026-W42` / 月报 `2026-10` / 季报 `2026-Q4` / 年报 `2026`）。正文由四段结构化文本组成：
 * 已完成 `done` / 计划 `plan` / 风险 `risk` / 其它 `content`。</p>
 */
public class DailyList implements ApiHandler {

    /** 内置汇报类型（候选项由基础配置 `daily.kinds` 维护，可增删）。 */
    static final String DEFAULT_KINDS = "DAILY:日报,WEEKLY:周报,MONTHLY:月报,QUARTERLY:季报,YEARLY:年报";

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String title = text(body.get("title"));
            if (title == null) {
                return ctx.error(1001, "请给出标题");
            }
            String period = text(body.get("period"));
            if (period == null) {
                return ctx.error(1001, "请给出周期");
            }
            String now = ctx.now();
            String author = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
            long id = ctx.db.insert(
                    ctx.sql("daily.list.insert"),
                    Arrays.asList(projectId, workType, kindOf(body.get("kind")), period, title,
                            text(body.get("done")), text(body.get("plan")), text(body.get("risk")),
                            text(body.get("content")), author, now, now));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Object> params = new ArrayList<>(Arrays.asList(projectId, workType));
        String where = ctx.sql("daily.list.where");
        String kind = text(ctx.request.param("kind"));
        if (kind != null) {
            where += ctx.sql("daily.list.whereKind");
            params.add(kindOf(kind));
        }
        String period = text(ctx.request.param("period"));
        if (period != null) {
            where += ctx.sql("daily.list.wherePeriod");
            params.add(period);
        }
        String author = text(ctx.request.param("author"));
        if (author != null) {
            where += ctx.sql("daily.list.whereAuthor");
            params.add(author);
        }
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("daily.list.list") + where + ctx.sql("daily.list.listOrder"),
                params);
        return ctx.ok(rows);
    }

    /**
     * 归一化汇报类型：**支持自定义**——大写去空白，非法字符（非 A-Z0-9_）直接回落 DAILY。
     *
     * <p>内置的是 DAILY / WEEKLY / MONTHLY / QUARTERLY / YEARLY，但候选项由基础配置 `daily.kinds`
     * 维护（可增删，如 `REVIEW:复盘`），所以这里**不做白名单**，只做「安全字符 + 大写」归一。</p>
     */
    static String kindOf(Object value) {
        String kind = value == null ? null : value.toString().trim().toUpperCase(java.util.Locale.ROOT);
        if (kind == null || kind.isEmpty()) {
            return "DAILY";
        }
        return kind.matches("[A-Z0-9_]{1,32}") ? kind : "DAILY";
    }

    /** 取字符串（空串按缺失处理返回 null）。 */
    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
