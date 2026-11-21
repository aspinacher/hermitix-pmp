package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调研项注册表·写入（S-109，27 册 §3.3：PUT .../survey/fields，需 scenario:manage）。
 *
 * <p>写权限分层（27 册 L226）：<b>平台默认项</b>（project_id=0）走 {@code ctx.requireAdmin()}（403 拦截）；
 * <b>项目覆盖项</b>按 (project_id, field_key) 幂等 upsert（surveyField.upsert，无则 insert）。</p>
 *
 * <p>请求体：{@code { fields: [ { fieldKey, label, section, type, optionsJson, hint, placeholder,
 * required, orderIndex, enabled, projectScope } ] }}——{@code projectScope} 缺省 = 本项目覆盖；
 * {@code "platform"} = 平台默认（需平台管理员）。</p>
 */
public class SurveyFieldSave implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String now = ctx.now();

        Map<String, Object> body = ctx.request.body();
        List<Map<String, Object>> rows = PerfSupport.rows(body.get("fields"));
        int saved = 0;
        for (Map<String, Object> row : rows) {
            String fieldKey = PerfSupport.text(row.get("fieldKey"), null);
            if (fieldKey == null) {
                continue;
            }
            boolean platformScope = "platform".equals(PerfSupport.text(row.get("projectScope"), null));
            long scopeProjectId = platformScope ? 0 : projectId;
            if (platformScope) {
                ctx.requireAdmin();
            }
            List<Object> upd = Arrays.asList(
                    PerfSupport.text(row.get("label"), ""),
                    PerfSupport.text(row.get("section"), ""),
                    PerfSupport.text(row.get("type"), "text"),
                    row.get("optionsJson"),
                    row.get("hint"),
                    row.get("placeholder"),
                    PerfSupport.asInt(row.get("required")),
                    PerfSupport.asInt(row.get("orderIndex")),
                    PerfSupport.truthy(row.get("enabled"), true) ? 1 : 0,
                    now, scopeProjectId, fieldKey);
            int updated = ctx.db.execute(ctx.sql("spec-performance.surveyField.upsert"), upd);
            if (updated == 0) {
                ctx.db.insert(ctx.sql("spec-performance.surveyField.insert"),
                        Arrays.asList(scopeProjectId, fieldKey,
                                PerfSupport.text(row.get("label"), ""),
                                PerfSupport.text(row.get("section"), ""),
                                PerfSupport.text(row.get("type"), "text"),
                                row.get("optionsJson"),
                                row.get("hint"),
                                row.get("placeholder"),
                                PerfSupport.asInt(row.get("required")),
                                PerfSupport.asInt(row.get("orderIndex")),
                                PerfSupport.truthy(row.get("enabled"), true) ? 1 : 0,
                                now, now));
            }
            saved++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("saved", saved);
        return ctx.ok(result);
    }
}
