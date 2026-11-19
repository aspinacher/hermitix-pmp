/*
 * Groovy 脚本形态示例（docs/21 §4）。
 *
 * 与 jar 形态共享同一个 com.bb_docs.hermitix.load.api.Script 契约，差别只在编译时机：
 * 这份源码由引擎在启动期用 GroovyShell 解释执行（预热），
 * 而 jar 形态是用户本地 javac 的二进制产物。
 *
 * 跑法：
 *   tools\build\java.cmd jar examples/java/demo --o demo      # jar 形态
 *   java -cp build;thirdparty/* com.bb_docs.hermitix.load.agent.Runner <场景>  # type: lua → 本文件
 *
 * 注意：类名不能与文件名相同（Groovy 会为脚本文件生成同名类，
 * 撞名报 "duplicate class definition"）——所以这里是 Script.groovy + class Demo。
 *
 * 注意：写的是 Groovy，但三段生命周期语义与 jar 完全一致——
 * init 每用户一次、action 每轮一次、end 每用户一次且必跑。
 */
import com.bb_docs.hermitix.load.api.Api
import com.bb_docs.hermitix.load.api.Context
import com.bb_docs.hermitix.load.api.HttpRequest
import com.bb_docs.hermitix.load.api.Result
import com.bb_docs.hermitix.load.api.Script
import com.bb_docs.hermitix.load.api.Transaction

class Demo implements com.bb_docs.hermitix.load.api.Script {

    /** 目标地址；init 时从参数取。 */
    private String base = 'http://127.0.0.1:18080'

    @Override
    void init(Context ctx, Api api) {
        def fromParam = ctx.param('baseUrl')
        if (fromParam != null && !fromParam.isEmpty()) {
            base = fromParam
        }
        // 用 Groovy 的语言特性做点 jar 里要写好几行的事：
        // 这就是"快速写、随手改"的形态定位（docs/21 §1）。
        api.log("groovy 脚本就绪, target=${base}")
    }

    @Override
    void action(Context ctx, Api api, int iteration) {
        Transaction tx = api.transaction('查询订单')
        Result res = api.http('查询订单', HttpRequest.of('GET', "${base}/health"))
        api.transactionEnd(tx)
        // 注意 statusCode 是**公开字段**（ok() 才是方法）：Groovy 里写
        // res.statusCode 取字段，写成 res.statusCode() 会报
        // "No signature of method: statusCode"——实测踩到。
        api.check('状态码为200', res.statusCode == 200, "实得 ${res.statusCode}")
    }

    @Override
    void end(Context ctx, Api api) {
        api.log('groovy 脚本结束')
    }
}

// 入口约定：evaluate 的结果是要用的实例（GroovyLoader 也支持
// "定义与文件同名的类"这种写法，见 GroovyLoader.coerce）。
new Demo()
