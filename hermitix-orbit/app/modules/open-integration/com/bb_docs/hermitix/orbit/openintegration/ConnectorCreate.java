package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 创建外部连接器（{@code POST /api/v1/open/connectors}，需 {@code open:connector:manage}）。
 *
 * <p><b>唯一键是「类型」一列</b>（契约 {@code uk_类型}）：一个外部系统类型只允许一条连接配置——
 * 同类型再配一条，要么改这一条，要么换类型。故创建时先按类型查重，给出可读的 1005。</p>
 */
public class ConnectorCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String type = OpenSupport.trimmedOrNull(body.get("type"));
        if (type == null) {
            return ctx.error(1001, "连接器类型不能为空");
        }
        if (type.length() > 32) {
            return ctx.error(1001, "连接器类型最长 32 字符");
        }
        String name = OpenSupport.trimmedOrNull(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "连接器名称不能为空");
        }
        if (name.length() > 128) {
            return ctx.error(1001, "连接器名称最长 128 字符");
        }
        String endpoint = OpenSupport.trimmedOrNull(body.get("endpoint"));
        if (endpoint == null) {
            return ctx.error(1001, "端点地址不能为空");
        }
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            return ctx.error(1001, "端点地址必须以 http:// 或 https:// 开头");
        }
        if (endpoint.length() > 512) {
            return ctx.error(1001, "端点地址最长 512 字符");
        }
        if (OpenSupport.countConnectorType(ctx, type) > 0) {
            return ctx.error(1005, "已存在该类型的连接器：" + type + "（同类型只允许一条连接配置）");
        }

        String id = OpenIds.next();
        String now = ctx.now();
        // enabled 缺省＝启用（连接配置建出来默认就该是启用的；要停用请显式传 enabled=false）
        boolean enabled = body.containsKey("enabled") ? OpenSupport.truthy(body.get("enabled")) : true;
        ctx.db.execute(
                ctx.sql("open.connector.insert"),
                Arrays.asList(id, type, name, endpoint,
                        OpenSupport.toJson(body.get("config") == null ? Map.of() : body.get("config")),
                        enabled ? 1 : 0, now, now));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("type", type);
        result.put("name", name);
        result.put("endpoint", endpoint);
        result.put("enabled", enabled);
        result.put("createTime", now);
        return ctx.ok(result);
    }
}
