package com.bb_docs.hermitix.orbit.openintegration;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 签发 API 客户端密钥（{@code POST /api/v1/open/api-keys}，需 {@code open:api-key:manage}）。
 *
 * <p><b>明文 secret 只在这一次响应里出现</b>：落库的是 SHA-256 哈希（{@code key_hash}），
 * 库里不存明文，故此后任何接口都取不回原文——这是「泄漏即失钥」的前提，也让调用方必须妥善保存。
 * 响应同时带 {@code secretPrefix} 与 {@code maskedSecret}，便于之后在列表里认出这一把。</p>
 *
 * <p><b>名称全局唯一</b>：名称是人读的标识，重复会让「吊销了哪一把」变得不可判定，故建唯一键并先查重。</p>
 *
 * <p><b>「权限范围」（scopes）不落库</b>：冻结契约的 {@code m05_api_key} 只列了名称/哈希/状态/最近调用
 * 四项，没有范围列；而给密钥划权限范围要动鉴权链路（谁在什么时候用什么密钥），不是本模块一张表能定的。
 * 故请求体里带了 {@code scopes} 也**照收不误**（不报错），并在响应里回一句「未生效」，
 * 让调用方看得见「填了但没被采纳」，而不是以为限制已生效。</p>
 */
public class ApiKeyIssue implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = OpenSupport.trimmedOrNull(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "密钥名称不能为空");
        }
        if (name.length() > 128) {
            return ctx.error(1001, "密钥名称最长 128 字符");
        }
        // 名称唯一：先查重，给出可读报错（否则撞唯一键会变成 500）
        if (OpenSupport.countApiKeyName(ctx, name) > 0) {
            return ctx.error(1005, "已存在同名密钥：" + name + "（换个名字）");
        }

        String secret = OpenSupport.newSecret("hbx");
        String id = OpenIds.next();
        String now = ctx.now();
        ctx.db.execute(
                ctx.sql("open.apiKey.insert"),
                Arrays.asList(id, name, OpenSupport.hashSecret(secret), OpenSupport.secretPrefix(secret), "active", now, now));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        // 明文只此一次：调用方必须当场保存，之后取不回
        result.put("secret", secret);
        result.put("secretPrefix", OpenSupport.secretPrefix(secret));
        result.put("maskedSecret", OpenSupport.maskedSecret(OpenSupport.secretPrefix(secret)));
        result.put("status", "active");
        result.put("createTime", now);
        // 填了 scopes 但没落库 ⇒ 明说，别让调用方误以为限制已生效
        if (OpenSupport.trimmedOrNull(body.get("scopes")) != null) {
            result.put("scopesApplied", false);
            result.put("scopesNotice", "权限范围暂未落库（当前契约的密钥表未含范围列），本次签发的密钥暂不附加范围限制");
        }
        return ctx.ok(result);
    }
}
