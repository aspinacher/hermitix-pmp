// TCP 交易：连接级路由测试
// 连接建立后绑定到该交易，后续请求直接路由

import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    String connId = request.getAttribute("connectionId")
    response.setPayloadText("CONNECTION_TEST: connId=" + connId + ", payload=" + request.getPayloadText())
}