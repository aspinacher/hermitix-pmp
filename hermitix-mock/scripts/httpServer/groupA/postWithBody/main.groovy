// POST 请求带 JSON 请求体示例
// 路由：POST /api/orders
// 请求体：{"productId": "P001", "quantity": 2}
// 可通过 request.getBody() 获取原始请求体字符串

import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext
import groovy.json.JsonSlurper

void execute(HttpRequestContext request, HttpResponseContext response) {
    String body = request.getBody()
    def json = new JsonSlurper().parseText(body)
    String productId = json.productId
    int quantity = json.quantity

    response.json([
        code: 0,
        message: "order created",
        data: [
            orderId: "ORD-" + System.currentTimeMillis(),
            productId: productId,
            quantity: quantity,
            total: quantity * 99.99
        ]
    ])
}