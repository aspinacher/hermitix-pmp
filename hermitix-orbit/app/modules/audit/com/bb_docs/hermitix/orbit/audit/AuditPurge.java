package com.bb_docs.hermitix.orbit.audit;

import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审计日志**清理**（`POST /api/v1/audit-logs/purge`，需 `system:audit:purge`）：删除早于保留期的记录。
 *
 * <p>这是「保留策略」的落地——审计表只增不删会无限长（见《项目适配表》`<审计保留期>` = 6 个月）。
 * 保留天数取请求体 `days`，否则基础配置 `audit.retention.days`，再否则默认 **180 天**。</p>
 */
public class AuditPurge implements ApiHandler {

    private static final int DEFAULT_RETENTION_DAYS = 180;

    @Override
    public Object handle(ScriptContext ctx) {
        int days = retentionDays(ctx);
        if (days < 1) {
            return ctx.error(1001, "保留天数必须 ≥ 1");
        }
        // 截止时间与 create_time 必须同一时区/格式（走 Timestamps），否则字符串比大小会错
        String cutoff = Timestamps.plusMinutes(-1440L * days);
        int deleted = ctx.db.execute(ctx.sql("audit.auditPurge.delete"), Arrays.asList(cutoff));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", deleted);
        result.put("before", cutoff);
        return ctx.ok(result);
    }

    /** 保留天数：body.days → 基础配置 `audit.retention.days` → 默认 180。 */
    private static int retentionDays(ScriptContext ctx) {
        Integer fromBody = asInt(ctx.request.body().get("days"));
        if (fromBody != null) {
            return fromBody;
        }
        Map<String, Object> row = ctx.db.one(
                ctx.sql("audit.auditPurge.select"),
                Arrays.asList("audit.retention.days"));
        Integer fromConfig = row == null ? null : asInt(row.get("value"));
        return fromConfig == null ? DEFAULT_RETENTION_DAYS : fromConfig;
    }

    private static Integer asInt(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.matches("\\d+") ? Integer.parseInt(text) : null;
    }
}
