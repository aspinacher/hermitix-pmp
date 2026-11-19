// 组 A 交易：验证本组 jar 内的类可正常加载，并输出类加载器标识以便观察隔离
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext
import com.demo.SharedHelper
import com.demo.OnlyInA

void execute(HttpRequestContext request, HttpResponseContext response) {
    String sharedTag = new SharedHelper().tag()
    String onlyATag = new OnlyInA().tag()

    response.json([
        code: 0,
        group: "groupA",
        sharedHelperTag: sharedTag,   // 期望 GROUP_A（组 A 私有 jar 的实现）
        onlyInATag: onlyATag,         // 期望 ONLY_IN_A（仅组 A 有此类）
        onlyInALoader: OnlyInA.class.classLoader.toString()
    ])
}