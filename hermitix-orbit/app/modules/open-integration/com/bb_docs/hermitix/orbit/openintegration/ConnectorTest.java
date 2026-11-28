package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 连接器连通性测试（{@code POST /api/v1/open/connectors/{id}/test}，需 {@code open:connector:manage}）。
 *
 * <p><b>只做本地校验与探测结果回显，不发起任何真实外呼</b>：M05 是平台级管理域，
 * 「点一下测试」就由平台去连任意外部地址，等于给任何有该权限的人开一个任意地址探测器
 * （可探内网端口、可把平台变成 SSRF 跳板）。故本端点做的是
 * <b>「这份配置能不能用」的离线体检</b>：端点地址形态、必填配置项是否齐、URL 里该带的占位符是否还在。</p>
 *
 * <p>回显里给出<b>将要发起</b>的请求形态（方法 / 地址 / 头），让运维能自己复制到外部去试——
 * 这既给出了真实反馈，又不替平台越权发请求。</p>
 */
public class ConnectorTest implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的连接器标识");
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("open.connector.selectById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "连接器不存在");
        }

        String type = row.get("type") == null ? "" : row.get("type").toString();
        String name = row.get("name") == null ? "" : row.get("name").toString();
        String endpoint = row.get("endpoint") == null ? "" : row.get("endpoint").toString();
        Map<String, Object> config = OpenSupport.fromJson(row.get("config") == null ? null : row.get("config").toString());

        List<Map<String, Object>> checks = new ArrayList<>();
        boolean urlOk = endpoint.startsWith("http://") || endpoint.startsWith("https://");
        checks.add(check("端点地址格式", urlOk,
                urlOk ? endpoint : "端点地址必须以 http:// 或 https:// 开头"));
        checks.add(check("配置非空", !config.isEmpty(),
                config.isEmpty() ? "未配置任何连接参数" : "已配置 " + config.size() + " 项"));
        // 占位符没替换的连接配置发出去必然失败：能在本地就看出来的事，不必真发一次
        List<String> unresolved = new ArrayList<>();
        for (Map.Entry<String, Object> entry : config.entrySet()) {
            String value = entry.getValue() == null ? "" : entry.getValue().toString();
            if (value.contains("{{") || value.contains("${")) {
                unresolved.add(entry.getKey());
            }
        }
        checks.add(check("占位符已替换", unresolved.isEmpty(),
                unresolved.isEmpty() ? "无未替换的占位符" : "未替换：" + String.join("、", unresolved)));

        boolean passed = true;
        for (Map<String, Object> item : checks) {
            passed = passed && Boolean.TRUE.equals(item.get("ok"));
        }

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("method", "GET");
        request.put("url", endpoint);
        request.put("headers", List.of("Accept: application/json"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("type", type);
        result.put("name", name);
        result.put("ok", passed);
        result.put("message", passed ? "本地配置体检通过（未发起真实请求）" : "本地配置体检未通过（未发起真实请求）");
        result.put("checks", checks);
        result.put("request", request);
        // 明确说清没发出去：省得运维以为「测过了、连上了」
        result.put("probed", false);
        result.put("note", "本端点只做本地配置体检，不发起真实外部请求；需要实际连通性请用上面的请求形态自行发起");
        return ctx.ok(result);
    }

    /** 一条检查结果。 */
    private static Map<String, Object> check(String name, boolean ok, String detail) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("ok", ok);
        item.put("detail", detail);
        return item;
    }
}
