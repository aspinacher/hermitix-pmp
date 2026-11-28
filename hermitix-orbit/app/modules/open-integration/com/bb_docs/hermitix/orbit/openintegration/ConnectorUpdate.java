package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 更新外部连接器（{@code PUT /api/v1/open/connectors/{id}}，需 {@code open:connector:manage}）。
 *
 * <p><b>只更新请求体里出现的字段</b>；{@code config} 的语义与 notification 模块一致：
 * <b>带了（含 {@code {}}）＝整体替换，不带＝保留原值</b>——因为回显的配置里密钥已被遮罩成星号，
 * 原样回传会把真密钥写成星号，故「不带」才是保留的默认路径。</p>
 */
public class ConnectorUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的连接器标识");
        }
        Map<String, Object> existing = ctx.db.one(ctx.sql("open.connector.selectById"), Arrays.asList(id));
        if (existing == null) {
            return ctx.error(1004, "连接器不存在");
        }

        Map<String, Object> body = ctx.request.body();
        List<String> sets = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (body.containsKey("type")) {
            String type = OpenSupport.trimmedOrNull(body.get("type"));
            if (type == null) {
                return ctx.error(1001, "连接器类型不能为空");
            }
            sets.add(ctx.sql("open.connector.setType"));
            params.add(type);
        }
        if (body.containsKey("name")) {
            String name = OpenSupport.trimmedOrNull(body.get("name"));
            if (name == null) {
                return ctx.error(1001, "连接器名称不能为空");
            }
            sets.add(ctx.sql("open.connector.setName"));
            params.add(name);
        }
        if (body.containsKey("endpoint")) {
            String endpoint = OpenSupport.trimmedOrNull(body.get("endpoint"));
            if (endpoint == null) {
                return ctx.error(1001, "端点地址不能为空");
            }
            if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
                return ctx.error(1001, "端点地址必须以 http:// 或 https:// 开头");
            }
            sets.add(ctx.sql("open.connector.setEndpointUrl"));
            params.add(endpoint);
        }
        if (body.containsKey("config")) {
            // 带 config 即整体替换（含 {} 表示清空）；不带则保留原配置
            sets.add(ctx.sql("open.connector.setConfig"));
            params.add(OpenSupport.toJson(body.get("config") == null ? Map.of() : body.get("config")));
        }
        if (body.containsKey("enabled")) {
            sets.add(ctx.sql("open.connector.setEnabled"));
            params.add(OpenSupport.truthy(body.get("enabled")) ? 1 : 0);
        }
        if (sets.isEmpty()) {
            return ctx.error(1001, "没有可更新的字段（type / name / endpoint / config / enabled）");
        }

        // 改类型后要重新查重：唯一键是「类型」一列（契约 uk_类型）
        String type = body.containsKey("type")
                ? OpenSupport.trimmedOrNull(body.get("type"))
                : str(existing.get("type"));
        if (type != null && !type.equals(str(existing.get("type"))) && OpenSupport.countConnectorType(ctx, type) > 0) {
            return ctx.error(1005, "已存在该类型的连接器：" + type + "（同类型只允许一条连接配置）");
        }

        sets.add(ctx.sql("open.connector.setUpdateTime"));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("open.connector.updateHead") + String.join(", ", sets)
                + ctx.sql("open.connector.updateTail"), params);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("type", type);
        result.put("name", body.containsKey("name")
                ? OpenSupport.trimmedOrNull(body.get("name"))
                : str(existing.get("name")));
        result.put("endpoint", body.containsKey("endpoint")
                ? body.get("endpoint")
                : existing.get("endpoint"));
        result.put("enabled", body.containsKey("enabled")
                ? OpenSupport.truthy(body.get("enabled"))
                : OpenSupport.truthy(existing.get("enabled")));
        return ctx.ok(result);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}
