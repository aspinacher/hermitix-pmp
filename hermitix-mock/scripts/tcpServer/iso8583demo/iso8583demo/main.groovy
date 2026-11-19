// ISO 8583 位图域解析示例：读取 0100 消息，回 0110 应答
import com.bb_docs.hermitix.mock.server.contract.RequestContext
import com.bb_docs.hermitix.mock.server.contract.ResponseContext

void execute(RequestContext request, ResponseContext response) {
    String msgType = request.getHeader("msgType")
    String account = request.getHeader("field2")
    String amount = request.getHeader("field4")

    response.setHeader("msgType", "0110")
    response.setHeader("tpdu", request.getHeader("tpdu"))
    response.setHeader("field39", "00")
    if (account != null) response.setHeader("field2", account)
    if (amount != null) response.setHeader("field4", amount)
    response.setPayloadText("8583-OK")
}
