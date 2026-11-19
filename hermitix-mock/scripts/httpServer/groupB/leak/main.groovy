// 组 A 交易：验证本组 jar 内的类可正常加载，并输出类加载器标识以便观察隔离
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext
import com.demo.OnlyInA

void execute(HttpRequestContext request, HttpResponseContext response) {
    String onlyATag = new OnlyInA().tag()

    response.json([
            code: 0,
            group: "groupA",
            onlyInATag: onlyATag
    ])
}

execute(request,response)