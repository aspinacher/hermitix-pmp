package com.bb_docs.hermitix.orbit.diagnosis;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **分析**（`GET .../diag-cases/{id}/analysis`，`diag:view`）——把分析案的**现象 + 全部线索文本**汇总，
 * 逐条跑规则库：命中关键词即给出**建议 / 排查方向**。
 *
 * <p>这是本插件的核心：用户只要把 AWR 片段、火焰图文字导出、日志、指标**粘贴成线索**，
 * 点一下分析，就能拿到「按规则推导」的方向清单。规则由 {@link DiagRuleList} 维护（内置 AWR / 火焰图 /
 * 常见性能问题等），这里只做「聚合文本 → 关键词匹配」。</p>
 */
public class DiagAnalyze implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long caseId = ctx.pathId();
        Map<String, Object> row = ctx.db.one(
                ctx.sql("diagnosis.analyze.case"),
                Arrays.asList(caseId, ctx.requireProjectId(), ctx.requireWorkType()));
        if (row == null) {
            return ctx.error(1004, "分析案不存在");
        }
        DiagSupport.ensureRules(ctx);

        // 汇总文本：现象 + 每条线索的标题与正文
        StringBuilder text = new StringBuilder();
        text.append(row.get("title") == null ? "" : row.get("title")).append('\n');
        text.append(row.get("symptom") == null ? "" : row.get("symptom")).append('\n');
        List<Map<String, Object>> clues = ctx.db.list(
                ctx.sql("diagnosis.analyze.clues"), Arrays.asList(caseId));
        for (Map<String, Object> clue : clues) {
            text.append(clue.get("kind") == null ? "" : clue.get("kind")).append(' ');
            text.append(clue.get("title") == null ? "" : clue.get("title")).append('\n');
            text.append(clue.get("content") == null ? "" : clue.get("content")).append('\n');
        }
        String haystack = text.toString().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> rules = ctx.db.list(
                ctx.sql("diagnosis.analyze.rules"), List.of());
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Map<String, Object> rule : rules) {
            List<String> hits = hits((String) rule.get("keywords"), haystack);
            if (hits.isEmpty()) {
                continue;
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("ruleId", rule.get("id"));
            view.put("scope", rule.get("scope"));
            view.put("name", rule.get("name"));
            view.put("advice", rule.get("advice"));
            view.put("matchedKeywords", hits);
            matched.add(view);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("caseId", caseId);
        result.put("clueCount", clues.size());
        result.put("ruleCount", rules.size());
        result.put("matched", matched);
        return ctx.ok(result);
    }

    /** 命中的关键词（去重、保序）——`keywords` 逗号分隔，任一出现即算命中。 */
    private static List<String> hits(String keywords, String haystack) {
        List<String> hits = new ArrayList<>();
        if (keywords == null) {
            return hits;
        }
        for (String keyword : keywords.split(",")) {
            String token = keyword.trim();
            if (!token.isEmpty() && haystack.contains(token.toLowerCase(Locale.ROOT)) && !hits.contains(token)) {
                hits.add(token);
            }
        }
        return hits;
    }
}
