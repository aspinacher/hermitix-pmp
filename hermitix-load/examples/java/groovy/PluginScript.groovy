/*
 * 插件协议形态的示例脚本(Groovy):用 api.send 发**原始报文**。
 *
 * 与 HTTP 脚本的分工(与 Go 侧一致):
 *   - api.http(step, req)  → 内置 HTTP 驱动
 *   - api.send(step, msg)  → 协议插件(script.protocol.driver 指向的 DLL)
 * 所以这份脚本里**不能**再用 HttpRequest:插件要的是驱动自定义的
 * 报文(Map),不是 HTTP 请求对象。混用的话插件会收到一个
 * "com.bb_docs.hermitix.load.api.HttpRequest@xxxx" 字符串当 payload,发空 body。
 *
 * endpoint 来自 script.protocol.options(引擎转成驱动的 SessionConfig),
 * 脚本这里再读一次只是为了日志里能看到自己在打谁。
 */
import com.bb_docs.hermitix.load.api.Api
import com.bb_docs.hermitix.load.api.Context
import com.bb_docs.hermitix.load.api.Script

class PluginDemo implements com.bb_docs.hermitix.load.api.Script {

    private String endpoint = '127.0.0.1:19833'
    private String payload = 'PING-FROM-JAVA-PLUGIN'

    @Override
    void init(Context ctx, Api api) {
        def ep = ctx.param('endpoint')
        if (ep != null && !ep.isEmpty()) {
            endpoint = ep
        }
        api.log("插件脚本就绪, target=${endpoint}")
    }

    @Override
    void action(Context ctx, Api api, int iteration) {
        def tx = api.transaction('tcp往返')
        // 原始报文:payload 由插件的 req.payload 读(与 Go 侧的
        // protocols/tcp/tcp.c 逐字同一契约)
        def msg = [payload: payload, timeoutMs: 3000]
        def res = api.send('tcp往返', msg)
        api.transactionEnd(tx)
        if (System.getenv('PLUGIN_DEBUG') != null) {
            println "PLUGINDBG body=[" + res.body + "] err=[" + res.err + "] kind=[" + res.errKind + "]"
        }
        // 内容判据:echo 服务必须把我们发的东西原样回回来。
        // 只判 status 是不够的(空 payload 也"成功")——Go 侧栽过。
        api.check('回包含payload', res.body.contains(payload),
                "实得 body 长度 ${res.body.length()}")
    }

    @Override
    void end(Context ctx, Api api) {
        api.log('插件脚本结束')
    }
}

new PluginDemo()