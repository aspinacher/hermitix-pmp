package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 线索列表 / 新增（`GET` / `POST .../diag-cases/{id}/clues`，`diag:view` / `diag:manage`）。
 *
 * <p>线索是把排查材料**汇总到一起**：类型（文本 / 指标 / 日志 / AWR / 火焰图 / 其它）+ 标题 + 正文。
 * 正文可直接粘贴 AWR 片段、火焰图文字导出、日志等——分析时对这些文本跑规则。</p>
 */
public class DiagClueList implements ApiHandler {

    static final List<String> KINDS = List.of("TEXT", "METRIC", "LOG", "AWR", "FLAME", "OTHER");

    @Override
    public Object handle(ScriptContext ctx) {
        long caseId = ctx.pathId();
        if (!DiagSupport.caseExists(ctx, caseId)) {
            return ctx.error(1004, "分析案不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String content = DiagSupport.text(body.get("content"));
            if (content == null) {
                return ctx.error(1001, "线索内容不能为空");
            }
            String kind = body.get("kind") == null ? null
                    : body.get("kind").toString().trim().toUpperCase(Locale.ROOT);
            long id = ctx.db.insert(
                    ctx.sql("diagnosis.clueList.insert"),
                    Arrays.asList(caseId, kind != null && KINDS.contains(kind) ? kind : "TEXT",
                            DiagSupport.text(body.get("title")), content, ctx.now()));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }

        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("diagnosis.clueList.list"),
                Arrays.asList(caseId));
        return ctx.ok(rows);
    }
}
