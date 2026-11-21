package com.bb_docs.hermitix.orbit.audit;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.HookHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 请求后钩子：给接口调用留痕——谁、什么时候、打了什么、结果如何。
 *
 * <p>由 `plugin.json` 的 `hookHandlers.afterRequest` 声明，宿主在**每条接口请求**处理完成后调用一次
 * （响应已写出，钩子失败只记警告）。匿名请求也会走到这里——登录失败恰恰是最需要留痕的。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public class AfterRequestHook implements HookHandler {

    @Override
    public void handle(ScriptContext ctx) {
        Map<String, Object> summary = ctx.response == null ? Map.of() : ctx.response;
        boolean success = Boolean.TRUE.equals(summary.get("success"));
        ctx.db.execute(
                ctx.sql("audit.afterRequestHook.insert"),
                Arrays.asList(
                        ctx.user == null ? null : ctx.user.get("username"),
                        AuditSupport.moduleOf(ctx.request.path),
                        AuditSupport.actionOf(ctx.request.method),
                        ctx.request.method,
                        ctx.request.path,
                        ctx.request.remoteAddress,
                        success ? 1 : 0,
                        summary.get("durationMs"),
                        success ? null : "code=" + summary.get("code"),
                        ctx.now()));
    }
}
