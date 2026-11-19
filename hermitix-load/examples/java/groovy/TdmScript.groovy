/*
 * TDM 参数化示例脚本(Groovy):从测试数据管理引擎集中取数。
 *
 * 与本地通道的分工(docs/02 §6):
 *   - ctx.param("name")            → 本地 .dat/.csv(每用户独立游标)
 *   - ctx.param("tdm.setname")     → TDM 集中取数(租约制,预取队列)
 * 前缀不是约定俗成:Go 的 params.TDMPrefix 就是 "tdm.",Java 侧照抄
 * (Loader.TDM_PREFIX),两版同一份 yaml 才走得通。
 */
import com.bb_docs.hermitix.load.api.Api
import com.bb_docs.hermitix.load.api.Context
import com.bb_docs.hermitix.load.api.HttpRequest
import com.bb_docs.hermitix.load.api.Result
import com.bb_docs.hermitix.load.api.Script

class TdmDemo implements com.bb_docs.hermitix.load.api.Script {

    private String base = 'http://127.0.0.1:18080'
    /** 数据集名(不带 tdm. 前缀的部分)。 */
    private String set = 'phones'

    @Override
    void init(Context ctx, Api api) {
        def b = ctx.param('baseUrl')
        if (b != null && !b.isEmpty()) { base = b }
        api.log("tdm 脚本就绪, target=%s, set=%s", base, set)
    }

    @Override
    void action(Context ctx, Api api, int iteration) {
        Result res = api.http('查询订单', HttpRequest.of('GET', "${base}/health"))
        api.check('状态码为200', res.statusCode == 200)
        // 取一条集中管理的数据:降级时来自本地兜底文件(TDM 不可用)
        def phone = ctx.param('tdm.' + set)
        if (phone == null || phone.isEmpty()) {
            // 空值必须当失败:它意味着取数链路整个断了,
            // 而"参数为空"会让服务端收到一个难懂的错误
            api.check('TDM取数非空', false, "取到空值")
        } else {
            api.check('TDM取数非空', true, phone)
        }
    }

    @Override
    void end(Context ctx, Api api) {
        api.log('tdm 脚本结束')
    }
}

new TdmDemo()