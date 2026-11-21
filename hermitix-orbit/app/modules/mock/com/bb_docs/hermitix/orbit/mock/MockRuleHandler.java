package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 挡板**交易规则**（`/api/v1/mock-instances/{instanceId}/rules`，`mock:view` 读，`mock:manage` 写）——S-92。
 *
 * <p>一条规则 = 实例交易口上的一个「方法 + 路径 → 响应」映射：`GET /pay/query` →
 * 状态码 200 + 响应体 + 延时。规则按实例组织，打包（{@link MockTxnPackage}）后由
 * disguiser 执行——平台自己不模拟流量。</p>
 */
public class MockRuleHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long instanceId = Long.parseLong(String.valueOf(ctx.request.pathVars.get("instanceId")));
        if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(instanceId)) == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            return ctx.ok(ctx.db.list(ctx.sql("mock.rule.list"), Arrays.asList(instanceId)));
        }
        if ("DELETE".equals(method)) {
            if (ctx.db.one(ctx.sql("mock.rule.exists"), Arrays.asList(ctx.pathId())) == null) {
                return ctx.error(1004, "规则不存在");
            }
            ctx.db.execute(ctx.sql("mock.rule.delete"), Arrays.asList(ctx.now(), ctx.pathId()));
            return ctx.ok(Map.of("deleted", true));
        }
        Map<String, Object> body = ctx.request.body();
        String path = text(body.get("path"));
        if (path == null) {
            return ctx.error(1001, "规则路径不能为空");
        }
        String ruleMethod = text(body.get("method")) == null ? "ANY" : text(body.get("method")).toUpperCase();
        List<String> allowed = List.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "ANY");
        if (!allowed.contains(ruleMethod)) {
            return ctx.error(1001, "方法非法：" + ruleMethod);
        }
        Integer status = body.get("respStatus") instanceof Number ? ((Number) body.get("respStatus")).intValue() : 200;
        if (status < 100 || status > 599) {
            return ctx.error(1001, "状态码非法（100-599）");
        }
        Integer delay = body.get("delayMs") instanceof Number ? ((Number) body.get("delayMs")).intValue() : 0;
        if (delay < 0 || delay > 60_000) {
            return ctx.error(1001, "延时非法（0-60000ms）");
        }
        Integer orderIndex = body.get("orderIndex") instanceof Number
                ? ((Number) body.get("orderIndex")).intValue() : 0;
        // 脚本模式（S-93a）：1 = 脚本版——script_body 原样进 main.groovy（disguiser 执行）。
        // 平台**不执行脚本**，只做结构性自检：必须有 execute 定义（契约入口），否则打包出来必跑挂。
        int scriptMode = flag(body.get("scriptMode"));
        String scriptBody = scriptMode == 1 ? body.get("scriptBody") == null
                ? null : body.get("scriptBody").toString() : null;
        if (scriptMode == 1) {
            if (scriptBody == null || scriptBody.isBlank()) {
                return ctx.error(1001, "脚本版规则必须给 scriptBody");
            }
            // **合规闸门**（S-221，并入 S-183）：ERROR 级违规**拒绝保存**。
            //
            // 此前这里只有一条 `contains("def execute")` 的子串嗅探（无行号、无级别、
            // 无规则表）——注释里写一句就能过、死循环与危险 API 一概不管。
            // 现在走**规则集**（外置可覆盖）：ERROR 拦下、WARN 照存但在回包里带警告。
            // **闸门语言分发**（S-182 P1，40 册 §八）：按实例 runtime 的 script_language 传参——
            // 此前写死 "groovy"，OpenResty 的 lua 脚本会被契约规则误拦（根本存不了脚本）。
            // disguiser 实例（runtime_code 空）回落 groovy，行为不变。
            MockScriptCheck.Violation blocking = MockScriptCheck.check(scriptBody,
                            MockRuntimeHandler.scriptLanguageOfInstance(ctx, instanceId),
                            MockScriptCheck.rulesOf(key -> configValue(ctx, key)))
                    .stream()
                    .filter(MockScriptCheck.Violation::blocking)
                    .findFirst()
                    .orElse(null);
            if (blocking != null) {
                return ctx.error(1001, "脚本不合规（" + blocking.code + "）：" + blocking.reason
                        + "（第 " + blocking.line + " 行）");
            }
        }
        String now = ctx.now();
        if ("POST".equals(method)) {
            List<Object> params = new ArrayList<>();
            params.add(instanceId);
            params.add(text(body.get("name")));
            params.add(ruleMethod);
            params.add(path);
            params.add(status);
            params.add(text(body.get("respHeaders")));
            params.add(body.get("respBody"));
            params.add(delay);
            params.add(body.get("enabled") == null ? 1 : flag(body.get("enabled")));
            params.add(orderIndex);
            params.add(scriptMode);
            params.add(scriptBody);
            params.add(now);
            params.add(now);
            long id = ctx.db.insert(ctx.sql("mock.rule.insert"), params);
            return ctx.ok(Map.of("id", id));
        }
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("mock.rule.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "规则不存在");
        }
        ctx.db.execute(ctx.sql("mock.rule.update"), Arrays.asList(
                text(body.get("name")), ruleMethod, path, status, text(body.get("respHeaders")),
                body.get("respBody"), delay, flag(body.get("enabled")), orderIndex,
                scriptMode, scriptBody, now, id));
        return ctx.ok(Map.of("id", id));
    }

    private static int flag(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value ? 1 : 0;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0 ? 1 : 0;
        }
        return value != null && ("1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString())) ? 1 : 0;
    }

    /**
     * 读一个平台基础配置值（取不到回 null）。
     *
     * <p><b>为什么在此读而不是在检查器里读</b>：检查器是**纯函数**（给它文本它给结果），
     * 读配置是**上下文相关**的事——这样单测不必起库就能验规则集解析与各条规则。</p>
     *
     * <p><b>为什么 catch 住异常</b>：{@code sys_config} 是**内核的表**，插件的测试库里可能根本没有它
     * （插件单测只建自己的表）。取不到就该**回落内置规则**，
     * 而不是抛异常让整条链路挂掉——「配置读不到」不等于「配置为空」。</p>
     */
    private static String configValue(ScriptContext ctx, String key) {
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.config.value"), List.of(key));
            if (row == null || row.get("value") == null) {
                return null;
            }
            String value = row.get("value").toString().trim();
            return value.isEmpty() ? null : value;
        } catch (RuntimeException ignored) {
            // 取不到配置（含表不存在）→ 用内置兜底规则
            return null;
        }
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
