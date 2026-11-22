package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 运维值班（LC-08，设计册 09）：值班排班——一个 handler 按 method 分派。
 *
 * <p>路由（module.json）：GET/POST .../duties（全量列表/登记）。DELETE 本期未在
 * module.json 登记，不做——SQL 键 duty.delete（id+project_id）先就位，后续补路由即可用。</p>
 */
public class DutyHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        if ("GET".equals(method)) {
            return ctx.ok(ctx.db.list(ctx.sql("duty.list"), Arrays.asList(projectId)));
        }
        if ("POST".equals(method)) {
            return create(ctx, projectId, body(ctx));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String member = text(body.get("member"));
        if (member == null || member.isBlank()) {
            return ctx.error(1001, "缺少 member");
        }
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(member);
        params.add(text(body.get("contact")));
        // start_date/end_date 是 varchar(16) 日期列：超长输入截断到 16 字符，避免落库报错
        params.add(clipDate(body.get("startDate")));
        params.add(clipDate(body.get("endDate")));
        params.add(ctx.now());
        long id = ctx.db.insert(ctx.sql("duty.insert"), params);
        return ctx.ok(Map.of("id", id));
    }

    /** varchar(16) 日期列口径：trim 后截断到 16 字符；空白归 null。 */
    private static String clipDate(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s.substring(0, Math.min(s.length(), 16));
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
