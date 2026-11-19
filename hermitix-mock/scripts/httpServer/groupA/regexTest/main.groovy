// 正则路由测试示例
// 路由：GET /api/users/{userId}/posts/{postId}
// 匹配：/api/users/123/posts/456
// 命名捕获组：(?<userId>\d+), (?<postId>\d+)

import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext

void execute(HttpRequestContext request, HttpResponseContext response) {
    String userId = request.getPathParam("userId")
    String postId = request.getPathParam("postId")

    response.json([
        code: 0,
        message: "regex route matched",
        data: [
            userId: userId,
            postId: postId,
            method: request.getMethodName(),
            path: request.getUri()
        ]
    ])
}