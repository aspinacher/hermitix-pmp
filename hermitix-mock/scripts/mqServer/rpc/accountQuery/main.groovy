// MQ 交易示例：账户查询应答（回发 reply-to）
import com.bb_docs.hermitix.mock.server.mq.context.MqRequestContext
import com.bb_docs.hermitix.mock.server.mq.context.MqResponseContext

void execute(MqRequestContext request, MqResponseContext response) {
    def correlation = request.getHeader("correlation-id") ?: "none"
    response.setHeader("correlation-id", correlation)
    response.setPayloadText('{"account":"6222000011112222","balance":"1000.00","correlation":"' + correlation + '"}')
}
