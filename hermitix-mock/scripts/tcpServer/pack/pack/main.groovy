// TCP 交易示例：cmdId=100，回显载荷
import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    response.setPayloadText("ECHO:" + request.getPayloadText())
}
