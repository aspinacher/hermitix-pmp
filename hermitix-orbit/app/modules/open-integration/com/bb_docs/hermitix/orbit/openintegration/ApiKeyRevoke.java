package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 吊销 / 轮换 API 客户端密钥（{@code DELETE /api/v1/open/api-keys/{id}}，需 {@code open:api-key:manage}）。
 *
 * <p><b>两种模式</b>（由 {@code rotate} 参数切换，查询串与请求体皆可）：
 * <ul>
 *   <li><b>默认＝吊销</b>：状态置 {@code revoked}，<b>不删行</b>——留着是为了「这把钥匙存在过、
 *       什么时候吊销的」可查，也保住名称唯一键（名字不回收，避免同名两把钥匙并存）。</li>
 *   <li><b>{@code rotate=true}＝轮换</b>：签发一把新密钥（旧键置 {@code deprecated} 让位但仍可查），
 *       新密钥的明文 secret 在响应里<b>同样只出现这一次</b>。</li>
 * </ul></p>
 *
 * <p><b>轮换时新密钥的名字</b>：调用方可显式给 {@code name}；不给则按 {@code <旧名>-r2}、{@code -r3}…
 * 递增派生——因为名称是全局唯一的（唯一键在表上），沿用旧名会直接撞键。新旧两把钥匙名字不同，
 * 才不会在列表里看着同名两行而分不清哪把有效。</p>
 */
public class ApiKeyRevoke implements ApiHandler {

    /** 派生轮换名字时的最大尝试次数（防止极端情况下无限循环）。 */
    private static final int MAX_DERIVED_NAMES = 100;

    @Override
    public Object handle(ScriptContext ctx) {
        String id = OpenSupport.pathId(ctx);
        if (id == null) {
            return ctx.error(1001, "路径参数 id 不是合法的密钥标识");
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("open.apiKey.selectById"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "密钥不存在");
        }
        String name = row.get("name") == null ? "" : row.get("name").toString();
        String status = row.get("status") == null ? "" : row.get("status").toString();

        boolean rotate = rotateFlag(ctx);
        if (!rotate) {
            if ("revoked".equals(status)) {
                return ctx.error(1006, "该密钥已吊销，无需重复操作");
            }
            ctx.db.execute(ctx.sql("open.apiKey.updateStatus"), Arrays.asList("revoked", ctx.now(), id));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("name", name);
            result.put("status", "revoked");
            return ctx.ok(result);
        }

        // 轮换：只有 active 的钥匙谈得上「让位」
        if (!"active".equals(status)) {
            return ctx.error(1006, "仅可轮换状态为 active 的密钥（当前：" + status + "）");
        }
        // 显式指定的名字：被占用即冲突（1005），与签发时的同名处理一致
        String explicit = explicitRotatedName(ctx);
        if (explicit != null && OpenSupport.countApiKeyName(ctx, explicit) > 0) {
            return ctx.error(1005, "新密钥名称已被占用：" + explicit);
        }
        String newName = explicit != null ? explicit : deriveRotatedName(ctx, name);
        if (newName == null) {
            return ctx.error(1001, "轮换需要给出一个未被占用的新密钥名称");
        }

        String secret = OpenSupport.newSecret("hbx");
        String newId = OpenIds.next();
        String now = ctx.now();
        // 旧键让位 + 新键签发必须一起成功：放进一个事务，避免「旧键已废、新键没发」的中间态
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("open.apiKey.updateStatus"), Arrays.asList("deprecated", now, id));
            ctx.db.execute(ctx.sql("open.apiKey.insert"),
                    Arrays.asList(newId, newName, OpenSupport.hashSecret(secret),
                            OpenSupport.secretPrefix(secret), "active", now, now));
            return null;
        });

        Map<String, Object> newKey = new LinkedHashMap<>();
        newKey.put("id", newId);
        newKey.put("name", newName);
        // 明文同样只此一次
        newKey.put("secret", secret);
        newKey.put("secretPrefix", OpenSupport.secretPrefix(secret));
        newKey.put("maskedSecret", OpenSupport.maskedSecret(OpenSupport.secretPrefix(secret)));
        newKey.put("status", "active");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("status", "deprecated");
        // 新密钥的明文 secret 提到顶层（前端读 issued.secret / issued.newKey.secret 两种形状都认），
        // 同时用 newKey 给出完整的新密钥信息。
        result.put("secret", secret);
        result.put("newKey", newKey);
        return ctx.ok(result);
    }

    /**
     * 轮换标志：查询串 {@code rotate} 优先，其次请求体 {@code rotate}。
     *
     * <p><b>为什么自己解析而不用 {@code OpenSupport.truthy}</b>：那个助手按「库里的 0/1 与布尔」口径，
     * 而查询串给的是<b>字符串</b>（{@code "true"} / {@code "1"}）——布尔与数字都要认，
     * 否则 {@code ?rotate=true} 会被当成假，轮换静默不生效。</p>
     */
    private static boolean rotateFlag(ScriptContext ctx) {
        String param = ctx.request.param("rotate");
        if (param != null && !param.isEmpty()) {
            return isTrue(param);
        }
        Object body = ctx.request.body().get("rotate");
        return body instanceof Boolean b ? b : body != null && isTrue(body.toString());
    }

    /** 字符串真值：{@code true} / {@code 1} / {@code yes}（大小写不敏感）。 */
    private static boolean isTrue(String value) {
        String text = value.trim().toLowerCase(java.util.Locale.ROOT);
        return "true".equals(text) || "1".equals(text) || "yes".equals(text);
    }

    /**
     * 轮换时显式指定的新密钥名称（请求体优先，其次查询串）；没指定返回 {@code null}。
     */
    private static String explicitRotatedName(ScriptContext ctx) {
        String explicit = OpenSupport.trimmedOrNull(ctx.request.body().get("name"));
        if (explicit == null) {
            explicit = OpenSupport.trimmedOrNull(ctx.request.param("name"));
        }
        return explicit != null && explicit.length() <= 128 ? explicit : null;
    }

    /**
     * 未指定名字时派生一个：按 {@code <旧名>-r2}、{@code -r3}… 取第一个未被占用的。
     *
     * <p>为什么必须派生而不能沿用旧名：名称是全局唯一键（表上有唯一约束），
     * 沿用旧名会直接撞键——新旧两把钥匙同名，列表里看着同名两行也分不清哪把有效。</p>
     *
     * @return 派生出的新名称；派生不出来（极端情况下名字全被占满）返回 {@code null}
     */
    private static String deriveRotatedName(ScriptContext ctx, String oldName) {
        for (int i = 2; i < MAX_DERIVED_NAMES; i++) {
            String candidate = oldName + "-r" + i;
            if (OpenSupport.countApiKeyName(ctx, candidate) == 0) {
                return candidate;
            }
        }
        return null;
    }
}
