package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Map;

/**
 * 外部连接器列表（{@code GET /api/v1/open/connectors}，需 {@code open:connector:manage}）。
 *
 * <p>配置里的敏感键（token / secret / password 等）以 {@code ******} 回显——
 * 连接配置常含外部系统的凭据，回显明文等于把它抄进前端日志与截图。</p>
 *
 * <p><b>回裸数组且取全量</b>（同 notification 渠道列表口径）：页面在客户端做本地检索与分页
 * （DataTable 的 {@code localFields}），故服务端若只回一页，页面的「搜索」就只搜得到那一页。</p>
 */
public class ConnectorList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("open.connector.list"));
        for (Map<String, Object> row : rows) {
            Object config = row.get("config");
            row.put("config", OpenSupport.maskConfig(
                    OpenSupport.fromJson(config == null ? null : config.toString())));
            row.put("enabled", OpenSupport.truthy(row.get("enabled")));
        }
        return ctx.ok(rows);
    }
}
