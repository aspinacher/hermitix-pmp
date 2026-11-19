// 正则路由示例：按 ID 查询用户
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext

void execute(HttpRequestContext request, HttpResponseContext response) {
    String id = request.getPathParam("id")
    response.json([
        id   : id,
        name : "user-" + id,
        from : "regex-route"
    ])
}
