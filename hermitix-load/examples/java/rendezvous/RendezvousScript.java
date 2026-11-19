package com.bb_docs.hermitix.load.example;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.Script;

/**
 * 集合点示例脚本：每轮先会齐，再一起发请求。
 *
 * <p>约定人数从参数 {@code rendUsers} 取（取不到用 {@code 默认人数} 常量）。
 * 用它可以让脚本"约定人数 ≠ 场景并发数"——那是验证集合点真的在等的
 * 决定性办法：约定人数超过并发数时必然超时放行。
 *
 * <p>与 Go 侧 examples 的 rendezvous 场景同一语义（对齐 LoadRunner 的
 * Rendezvous：让 N 个用户在同一点会齐后同时放行，制造瞬时并发峰值）。
 */
public class RendezvousScript implements Script {

    /** 目标地址；init 时从参数取。 */
    private String base = "http://127.0.0.1:18080";
    /** 约定会齐人数；默认 4。 */
    private int rendUsers = 4;

    @Override
    public void init(Context ctx, Api api) {
        String fromParam = ctx.param("baseUrl");
        if (fromParam != null && !fromParam.isEmpty()) {
            base = fromParam;
        }
        String fromRend = ctx.param("rendUsers");
        if (fromRend != null && !fromRend.isEmpty()) {
            try {
                rendUsers = Integer.parseInt(fromRend.trim());
            } catch (NumberFormatException ignored) {
                // 参数写坏了就用默认值:集合点人数不是关键路径,
                // 为它让整个压测起不来不值得。
            }
        }
        api.log("rendezvous 脚本就绪, target=%s, 约定 %d 人", base, rendUsers);
    }

    @Override
    public void action(Context ctx, Api api, int iteration) {
        // 会齐点:等到约定人数都到了才一起往下走。
        api.rendezvous(rendUsers, java.time.Duration.ofSeconds(5));

        com.bb_docs.hermitix.load.api.Transaction tx = api.transaction("会齐后请求");
        Result res = api.http("会齐后请求", HttpRequest.of("GET", base + "/health"));
        api.transactionEnd(tx);
        api.check("状态码为200", res.statusCode == 200, "实得 " + res.statusCode);
    }

    @Override
    public void end(Context ctx, Api api) {
        api.log("rendezvous 脚本结束");
    }

    /** jar 入口发现用。 */
    public String name() {
        return "rendezvous";
    }
}