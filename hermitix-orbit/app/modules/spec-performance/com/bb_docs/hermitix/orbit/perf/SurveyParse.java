package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 文档解析预览（S-109，27 册 §3.4：POST .../surveys/{id}/parse，需 scenario:manage）——
 *  <b>parse 与写入分开：解析只回预览、不落库</b>（人先看再采纳，规则抽错不污染产物）。
 *  docx=XWPFDocument（章节标题关键词定位块 + 表格抽取）；规则=perf_survey_rule 三段式
 *  （定位块→取值→简单后处理；不执行任意脚本——同 policy 白名单谓词口径）。 */
public class SurveyParse implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        long surveyId = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        String b64 = PerfSupport.text(body.get("fileContent"), null);
        if (b64 == null || b64.isBlank()) {
            return ctx.error(1001, "缺少文档内容（fileContent base64）");
        }

        // 载入启用的解析规则（项目 ∪ 平台，按 order_index）
        List<Map<String, Object>> rules = ctx.db.list(
                ctx.sql("spec-performance.surveyRule.listEnabled"), Arrays.asList(projectId, projectId));

        List<Map<String, Object>> previews = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Base64.getDecoder().decode(b64)))) {
            // 全文段落数组（含空段，保持顺序——章节定位靠它）
            List<String> paragraphs = new ArrayList<>();
            for (XWPFParagraph p : doc.getParagraphs()) {
                paragraphs.add(p.getText() == null ? "" : p.getText());
            }
            List<XWPFTable> tables = doc.getTables();

            for (Map<String, Object> rule : rules) {
                String matchKind = PerfSupport.text(rule.get("match_kind"), "regex");
                String matchExpr = PerfSupport.text(rule.get("match_expr"), null);
                String targetFieldKey = PerfSupport.text(rule.get("target_field_key"), null);
                String extract = PerfSupport.text(rule.get("extract"), "first_text");
                String transform = PerfSupport.text(rule.get("transform"), null);
                if (matchExpr == null || targetFieldKey == null) {
                    continue;
                }

                String raw = null;
                String originRef = null;
                if ("section".equals(matchKind)) {
                    // 定位标题关键词所在段 → 取其后到下一个潜在标题之间的文本块
                    int hit = -1;
                    for (int i = 0; i < paragraphs.size(); i++) {
                        if (paragraphs.get(i).contains(matchExpr)) { hit = i; break; }
                    }
                    if (hit >= 0) {
                        StringBuilder block = new StringBuilder();
                        for (int i = hit + 1; i < Math.min(paragraphs.size(), hit + 12); i++) {
                            String t = paragraphs.get(i).trim();
                            if (t.isEmpty()) continue;
                            block.append(t).append(' ');
                            if (block.length() > 400) break;
                        }
                        raw = block.toString().trim();
                        originRef = "文档「" + matchExpr + "」节";
                    }
                } else if ("table".equals(matchKind)) {
                    // 按表头列名找表 → 抽该列前几行值
                    for (XWPFTable table : tables) {
                        if (table.getRows().isEmpty()) continue;
                        XWPFTableRow head = table.getRow(0);
                        int col = -1;
                        for (int c = 0; c < head.getTableCells().size(); c++) {
                            if (head.getCell(c).getText().contains(matchExpr)) { col = c; break; }
                        }
                        if (col >= 0) {
                            StringBuilder vals = new StringBuilder();
                            for (int r = 1; r < Math.min(table.getRows().size(), 8); r++) {
                                XWPFTableRow row = table.getRow(r);
                                if (col < row.getTableCells().size()) {
                                    vals.append(row.getCell(col).getText().trim()).append(' ');
                                }
                            }
                            raw = vals.toString().trim();
                            originRef = "文档表格「" + matchExpr + "」列";
                            break;
                        }
                    }
                } else {
                    // regex：全文正则（捕获组 1 优先，无组取全匹配）
                    String joined = String.join("\n", paragraphs);
                    Matcher m = Pattern.compile(matchExpr).matcher(joined);
                    if (m.find()) {
                        raw = m.groupCount() >= 1 ? m.group(1) : m.group();
                        originRef = "文档正则命中";
                    }
                }

                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String value = applyTransform(raw, transform);
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("fieldKey", targetFieldKey);
                preview.put("valueText", value);
                preview.put("origin", "DOC");
                preview.put("originRef", originRef);
                previews.add(preview);
            }
        } catch (Exception e) {
            return ctx.error(1002, "文档解析失败：" + e.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("previews", previews);
        return ctx.ok(result);
    }

    /** 简单后处理链：trim / strip_unit（去常见单位）/ map:{A→B}——不做脚本（27 册 §3.4 边界）。 */
    private static String applyTransform(String raw, String transform) {
        String value = raw.trim();
        if (transform == null || transform.isBlank()) {
            return value;
        }
        for (String step : transform.split(";")) {
            String t = step.trim();
            if (t.isEmpty()) continue;
            if ("trim".equals(t)) {
                value = value.trim();
            } else if ("strip_unit".equals(t)) {
                value = value.replaceAll("(TPS|tps|ms|秒|个|条|万|亿|%|％)", "").trim();
            } else if (t.startsWith("map:{") && t.endsWith("}")) {
                String body = t.substring(5, t.length() - 1);
                for (String pair : body.split(",")) {
                    int idx = pair.indexOf("→");
                    if (idx > 0) {
                        String from = pair.substring(0, idx).trim();
                        String to = pair.substring(idx + 1).trim();
                        if (value.equals(from)) { value = to; }
                    }
                }
            }
        }
        return value;
    }
}
