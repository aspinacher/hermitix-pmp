// 组 B 交易：验证组 B 的同名 SharedHelper 加载的是本组 jar 的实现（而非组 A 的）
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext
import com.demo.SharedHelper

void execute(HttpRequestContext request, HttpResponseContext response) {
    String sharedTag = new SharedHelper().tag()

    response.json([
        code: 0,
        group: "groupB",
        sharedHelperTag: sharedTag,   // 期望 GROUP_B（组 B 私有 jar 的实现）
        sharedHelperLoader: SharedHelper.class.classLoader.toString()
    ])
}