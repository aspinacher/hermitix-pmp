package com.bb_docs.hermitix.load.example;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.Script;

/**
 * Java 版示例脚本:每轮迭代打一次 mock 的 /health,包一个事务加一个检查点。
 *
 * <p>请求语义与 examples/lua/scenario.yaml 引用的 Lua 脚本一致
 * (同样的步骤、同样的事务与检查),这样阶段 3 的"同一场景、同一指标"
 * 比对有对照物——两版脚本不是同一门语言,但**语义相同"。
 *
 * <p>编译与打包见 tools/build/java.cmd 的 jar 子命令:
 * <pre>
 *   java -cp build;thirdparty\* -jar bin/demo.jar
 * </pre>
 */
public class DemoScript implements Script {

    /** 目标根地址:init 时从参数取,取不到用本机 mock 的默认值。 */
    private String base = "http://127.0.0.1:18080";

    @Override
    public void init(Context ctx, Api api) {
        String fromParam = ctx.param("baseUrl");
        if (fromParam != null && !fromParam.isEmpty()) {
            base = fromParam;
        }
        api.log("demo 脚本就绪, target=%s", base);
    }

    @Override
    public void action(Context ctx, Api api, int iteration) {
        // 事务只包"发请求到响应回来"这一段——事务耗时不含组装开销,
        // 与 Go 侧 pkg/api 的注释同一条理由。
        com.bb_docs.hermitix.load.api.Transaction tx = api.transaction("查询订单");
        Result res = api.http("查询订单", HttpRequest.of("GET", base + "/health"));
        api.transactionEnd(tx);
        // 检查点断言:状态码为 200。check 失败不计入 error 率(单独一类)。
        api.check("状态码为200", res.statusCode == 200,
                "实得 " + res.statusCode);
    }

    @Override
    public void end(Context ctx, Api api) {
        api.log("demo 脚本结束");
    }

    /** jar 入口发现用(与 Go 侧 script.name 对应)。 */
    public String name() {
        return "demo";
    }
}