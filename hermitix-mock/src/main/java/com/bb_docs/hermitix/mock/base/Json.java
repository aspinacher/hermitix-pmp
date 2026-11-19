package com.bb_docs.hermitix.mock.server.base;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * JSON 序列化单例：全平台共享的 ObjectMapper。
 *
 * <p>位于公共 base 包——各模式（http/tcp/mq/job/war）互不依赖，
 * JSON 工具不应归属任何单一协议模块。
 */
public final class Json {

    public static final ObjectMapper MAPPER = new ObjectMapper()
        .findAndRegisterModules()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);

    private Json() {
    }
}
