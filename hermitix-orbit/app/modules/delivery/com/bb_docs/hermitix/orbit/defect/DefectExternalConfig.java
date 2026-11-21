package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 外部缺陷系统连接配置（`GET` / `PUT /api/v1/defect-external-config`，**平台级单行**，需 `defect:manage`）。
 *
 * <p>当前支持 **GitHub Issues**：`apiBase`（默认 `https://api.github.com`，可指向测试桩）、`repo`（`owner/name`）、
 * `token`（PAT）、`enabled`。**`token` 是密钥**——读取一律掩码成 `******`，写入「留空 / 掩码值」= **保留原值**；
 * 起因是 `GET /api/v1/system/config` 对任意登录用户回全部配置，密钥绝不能落那儿（见「登录方式」的同类处理）。</p>
 */
public class DefectExternalConfig implements ApiHandler {

    /** 密钥掩码（与渠道 / 登录方式的密钥处理同口径）。 */
    static final String MASK = "******";

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        Map<String, Object> existing = ctx.db.one(ctx.sql("defect.externalConfig.get"));
        if ("PUT".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String token = text(body.get("token"));
            if (token == null || MASK.equals(token)) {
                token = existing == null || existing.get("token") == null ? null : existing.get("token").toString();
            }
            String system = text(body.get("system"));
            if (system == null) {
                system = "GITHUB";
            }
            String now = ctx.now();
            Object[] values = {
                    system, text(body.get("apiBase")), text(body.get("repo")), token,
                    toBool(body.get("enabled")) ? 1 : 0, now,
            };
            if (existing == null) {
                ctx.db.insert(ctx.sql("defect.externalConfig.insert"), Arrays.asList(values));
            } else {
                ctx.db.execute(ctx.sql("defect.externalConfig.update"), Arrays.asList(values));
            }
            existing = ctx.db.one(ctx.sql("defect.externalConfig.get"));
        }
        return ctx.ok(masked(existing));
    }

    /** 掩码后的配置：`token` 有值就给 `******`，不泄露密钥。 */
    static Map<String, Object> masked(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", row != null && toBool(row.get("enabled")));
        result.put("system", row == null || row.get("system") == null ? "GITHUB" : row.get("system"));
        result.put("apiBase", row == null || row.get("apiBase") == null ? "" : row.get("apiBase"));
        result.put("repo", row == null || row.get("repo") == null ? "" : row.get("repo"));
        Object token = row == null ? null : row.get("token");
        result.put("token", token == null || token.toString().isEmpty() ? null : MASK);
        return result;
    }

    /** 0/1 / 布尔 / 字符串统一成布尔。 */
    static boolean toBool(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        return Boolean.parseBoolean(value.toString());
    }

    /** 取字符串（空串按缺失处理返回 null）。 */
    static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
