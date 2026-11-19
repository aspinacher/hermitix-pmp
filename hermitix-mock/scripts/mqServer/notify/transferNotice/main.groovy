// MQ 交易示例：转账通知应答
// request.getPayloadText() 为消息体，getHeader() 取任意 STOMP 头
import com.bb_docs.hermitix.mock.server.mq.context.MqRequestContext
import com.bb_docs.hermitix.mock.server.mq.context.MqResponseContext

void execute(MqRequestContext request, MqResponseContext response) {
    response.setPayloadText('{"notify":"received","body":"' + request.getPayloadText() + '"}')
}
