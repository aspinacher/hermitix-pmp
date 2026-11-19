package com.bb_docs.hermitix.mock.server.mq.context;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MQ 请求上下文：封装 STOMP SEND 帧，供 Groovy 脚本使用。
 *
 * <p>脚本常用 API：getDestination()（消息目的地）、getPayloadText()（消息体）、
 * getHeader("correlation-id") 等任意 STOMP 头。
 */
public class MqRequestContext extends AbstractRequestContext {

    private final Map<String, List<String>> headers;
    private final String destination;

    public MqRequestContext(String destination, byte[] payload, Map<String, String> stompHeaders,
                            String clientIp) {
        super(payload, clientIp);
        this.destination = destination;

        Map<String, List<String>> mapped = new LinkedHashMap<>();
        if (stompHeaders != null) {
            stompHeaders.forEach((k, v) -> mapped.put(k, v != null ? List.of(v) : List.of()));
        }
        this.headers = Collections.unmodifiableMap(mapped);
    }

    /** 消息目的地（STOMP destination 头），如 /queue/transfer.notify。 */
    public String getDestination() {
        return destination;
    }

    @Override
    public Map<String, List<String>> getHeaders() {
        return headers;
    }

    @Override
    public String getProtocol() {
        return "mq";
    }
}
