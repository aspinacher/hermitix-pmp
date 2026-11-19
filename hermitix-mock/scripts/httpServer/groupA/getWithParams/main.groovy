// GET 请求带路径参数示例
// 路由：GET /api/groupA/users/{userId}
// 可通过 request.getPathParam("userId") 获取路径参数
// 可通过 request.getQueryParam("name") 获取查询参数

import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext

void execute(HttpRequestContext request, HttpResponseContext response) {
    String userId = request.getPathParam("userId")
    String name = request.getQueryParam("name")

    response.json([
        code: 0,
        message: "success",
        data: [
            userId: userId,
            queryName: name,
            method: request.getMethodName(),
            path: request.getUri()
        ]
    ])
}