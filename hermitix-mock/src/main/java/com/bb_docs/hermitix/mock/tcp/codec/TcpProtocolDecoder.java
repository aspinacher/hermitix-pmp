package com.bb_docs.hermitix.mock.server.tcp.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * TCP 协议解码器接口。
 * 负责将字节流解码为完整的消息对象（含头部、载荷等元数据）。
 */
public interface TcpProtocolDecoder {
    /**
     * 解码器名称，用于配置标识。
     */
    String getName();

    /**
     * 从 ByteBuf 解码一个完整消息。
     *
     * @param ctx   ChannelHandlerContext
     * @param in    输入缓冲区
     * @return      解码结果，包含头部 Map、载荷字节数组；返回 null 表示需要更多数据
     * @throws Exception 解码异常
     */
    DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) throws Exception;

    /**
     * 解码结果封装。
     */
    class DecodeResult {
        private final Map<String, List<String>> headers;
        private final byte[] payload;
        private final boolean success;
        private final boolean needMoreData;
        private final String errorMessage;

        private DecodeResult(Map<String, List<String>> headers, byte[] payload,
                             boolean success, boolean needMoreData, String errorMessage) {
            this.headers = headers != null ? headers : Collections.emptyMap();
            this.payload = payload != null ? payload : new byte[0];
            this.success = success;
            this.needMoreData = needMoreData;
            this.errorMessage = errorMessage;
        }

        public static DecodeResult success(Map<String, List<String>> headers, byte[] payload) {
            return new DecodeResult(headers, payload, true, false, null);
        }

        /** 数据不足、需更多字节（不消费缓冲区，等后续字节到达再拼接）。 */
        public static DecodeResult needMoreData() {
            return new DecodeResult(null, null, false, true, null);
        }

        public static DecodeResult error(String message) {
            return new DecodeResult(null, null, false, false, message);
        }

        public Map<String, List<String>> getHeaders() {
            return headers;
        }

        public byte[] getPayload() {
            return payload;
        }

        public boolean isSuccess() {
            return success;
        }

        /** 是否「数据不足、需更多字节」——适配器据**显式标志**判断（别靠 errorMessage 的字符串字面量）。 */
        public boolean isNeedMoreData() {
            return needMoreData;
        }

        public String getErrorMessage() {
            return errorMessage;
        }
    }
}