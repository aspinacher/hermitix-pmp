// 请求头测试示例
// 路由：GET /api/headers
// 可通过 request.getHeader("Header-Name") 获取单个头
// 可通过 request.getHeaders() 获取所有头

import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext

void execute(HttpRequestContext request, HttpResponseContext response) {
    Map headers = [:]
    request.getHeaders().each { k, v -> headers[k] = v.join(",") }

    response.json([
        code: 0,
        message: "headers received",
        data: [
            clientIp: request.getClientIp(),
            timestamp: request.getTimestamp(),
            headers: headers,
            contentType: request.getHeader("Content-Type"),
            userAgent: request.getHeader("User-Agent"),
            customHeader: request.getHeader("X-Custom-Header")
        ]
    ])
}