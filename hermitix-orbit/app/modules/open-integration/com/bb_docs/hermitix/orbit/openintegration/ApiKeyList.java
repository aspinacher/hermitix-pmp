package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Map;

/**
 * API 客户端密钥列表（{@code GET /api/v1/open/api-keys}，需 {@code open:api-key:manage}）。
 *
 * <p><b>只回显前缀与掩码，不回显密钥本体</b>：列表里给的是 {@code maskedSecret}（认得出是哪一把）
 * 与遮罩串；明文密钥只在签发那一次出现，之后任何接口都取不回来。</p>
 *
 * <p><b>回裸数组且取全量</b>（同 notification 渠道列表口径）：页面在客户端做本地检索与分页
 * （DataTable 的 {@code localFields}），故服务端若只回一页，页面的「搜索」就只搜得到那一页。
 * 密钥条数是配置量级（人工签发、非高频写入），全量返回无压力。</p>
 */
public class ApiKeyList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("open.apiKey.list"));
        for (Map<String, Object> row : rows) {
            Object prefix = row.get("keyPrefix");
            row.put("maskedSecret", OpenSupport.maskedSecret(prefix == null ? null : prefix.toString()));
        }
        return ctx.ok(rows);
    }
}
