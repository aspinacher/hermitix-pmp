// TCP 交易示例：cmdId=200，回显载荷（大写转换）
import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    response.setPayloadText(request.getPayloadText().toUpperCase())
}
