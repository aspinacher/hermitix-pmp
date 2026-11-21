package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.artifact.ArtifactAvailability;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;

import java.util.Arrays;
import java.util.Map;

/**
 * 制品**匿名下载口**（`GET /api/v1/public/artifacts/{token}`，匿名路由，S-92b）——
 * 按上传时发的 32 位令牌**原始字节**直下，不套 JSON 信封。
 *
 * <p>给谁用：编排命令在目标机上 {@code curl} 拉包（如 disguiser 部署
 * {@code curl http://app:8080/api/v1/public/artifacts/{token} -o disguiser.jar}）。
 * 目标机上没有平台的 JWT，也不该有——令牌本身就是授权（拿得到即下得了）。</p>
 *
 * <p>与登录态下载口（{@code /artifacts/{id}/download}，Base64 信封给前端转 Blob）分开：
 * 二进制经 JSON 转 Base64 再解码既绕又易踩字符集坑，{@link RawBytes} 直写才是对的。</p>
 *
 * <p><b>读的是制品库插件的表</b>（{@code artifact.*} SQL key；制品 2026-11-06 退出内核）。
 * 令牌在**上传时生成**，这里只认令牌不认人——与制品本身同一处、同一套生成规则。</p>
 *
 * <p><b>⚠️ 这条路径一个字都不能改</b>（S-226 决策）：ops 的内置动作模板
 * （{@code OpsActionHandler.seedBuiltinActions} 的「挡板部署」「挡板部署(容器)」两条）
 * <b>写死了</b> {@code curl -sf "$PLATFORM_URL/api/v1/public/artifacts/{token}"}——
 * 目标机上正在跑的编排靠它拉包。改路径＝打断正在跑的东西。</p>
 *
 * <p><b>为什么它留在 ops 而不搬进制品库</b>：制品合并（S-226）只合并**登录态的制品管理**
 * （列表 / 单体读 / 上传 / 下载 / 删除），<b>匿名下载口留在 ops</b>——它是 ops 的内置动作
 * 模板在用的路径，搬走＝打断目标机上的编排。</p>
 */
public class ArtifactPublicDownload implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // 制品库插件没启用 → 匿名下载口直接报错（**不牵连 ops 的其它能力**，见 S-209）
        // 判据由**制品库插件自己**给（公共组件插件的用法，S-233）
        Map<String, Object> unavailable = ArtifactAvailability.unavailable(ctx);
        if (unavailable != null) {
            return unavailable;
        }
        String token = ctx.request.pathVar("token");
        if (token == null || !token.matches("[0-9a-f]{32}")) {
            return ctx.error(1001, "令牌非法");
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.byToken"), Arrays.asList(token));
        if (row == null) {
            return ctx.error(1004, "制品不存在或令牌已失效");
        }
        byte[] content;
        try {
            content = ctx.files.read(String.valueOf(row.get("storeKey")));
        } catch (Exception error) {
            return ctx.error(1006, "文件内容不可读：" + error.getMessage());
        }
        if (content == null) {
            return ctx.error(1004, "制品内容缺失");
        }
        String mime = row.get("mime") == null ? "application/octet-stream" : String.valueOf(row.get("mime"));
        return new RawBytes(200, mime, content);
    }
}
