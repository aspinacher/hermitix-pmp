// TCP 交易：载荷回显测试（大写转换）
// cmdId=500

import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    String upper = request.getPayloadText().toUpperCase()
    response.setPayloadText("ECHO_UPPER: " + upper)
}