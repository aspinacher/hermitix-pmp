package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报告模板（`GET` / `POST` / `DELETE .../report-templates`，`view` / `manage`）。
 *
 * <p>按**作用域**（功能 / 性能 / 安全…）配报告正文模板，`{{占位符}}` 在生成正式报告时替换。
 * 生成取该作用域**最新一条**（`order by id desc`）；没有则用内置版式（见 {@link ExecutionReportDoc}）。
 * `POST` 带 `id` 即改、不带即新增。</p>
 */
public class ReportTemplates implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("DELETE".equals(method)) {
            Long id = PerfSupport.asLong(ctx.request.param("id"));
            if (id == null) {
                return ctx.error(1001, "请给出模板 id");
            }
            int deleted = ctx.db.execute(ctx.sql("spec-performance.reportTemplate.delete"), Arrays.asList(id));
            return ctx.ok(Map.of("deleted", deleted));
        }

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String name = PerfSupport.text(body.get("name"), null);
            if (name == null || name.trim().isEmpty()) {
                return ctx.error(1001, "请给出模板名称");
            }
            String scope = PerfSupport.text(body.get("scope"), "性能");
            String templateBody = PerfSupport.text(body.get("body"), "");
            String format = PerfSupport.text(body.get("format"), "MARKDOWN");
            String now = ctx.now();

            Long id = PerfSupport.asLong(body.get("id"));
            if (id != null) {
                int updated = ctx.db.execute(
                        ctx.sql("spec-performance.reportTemplate.update"),
                        Arrays.asList(name.trim(), scope, templateBody, format, now, id));
                if (updated == 0) {
                    id = null;   // 指定了不存在的 id：按新增处理
                }
            }
            if (id == null) {
                id = ctx.db.insert(
                        ctx.sql("spec-performance.reportTemplate.insert"),
                        Arrays.asList(name.trim(), scope, templateBody, format, now, now));
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        String scope = ctx.request.param("scope");
        List<Map<String, Object>> rows = scope == null || scope.isEmpty()
                ? ctx.db.list(ctx.sql("spec-performance.reportTemplate.listAll"), List.of())
                : ctx.db.list(ctx.sql("spec-performance.reportTemplate.listByScope"),
                        Arrays.asList(scope));
        return ctx.ok(rows);
    }
}
