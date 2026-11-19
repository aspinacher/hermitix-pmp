// TCP 交易：routeKey 路由测试
// 通过 connection 路由策略匹配 routeKey
// 客户端首包发送 routeKey=testRouteKey 后，后续复用连接

import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    response.setPayloadText("ROUTE_KEY_TEST: " + request.getPayloadText())
}