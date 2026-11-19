package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LuaScriptSupport 单元探针（M13）：编译/顶层懒跑/入口函数取法/参数绑定/错误语义。
 */
class LuaScriptSupportTest {

    @Test
    @DisplayName("编译 + 顶层懒跑 + 全局函数桥：api:hbody()/api:htext() 全链")
    void invokePassesArgs() {
        LuaScriptSupport.CompiledLua compiled = LuaScriptSupport.compile(
            "function execute()\n"
                + "  local a = api:hbody()\n"
                + "  api:htext(a)\n"
                + "end\n", "probe");

        var req = new StubRequest("PAYLOAD-1".getBytes(StandardCharsets.UTF_8));
        var resp = new StubResponse();
        LuaScriptSupport.invoke(compiled, "execute", req, resp);
        assertEquals("PAYLOAD-1", resp.payloadText, "全局函数桥应取到 body 并回写");
    }

    @Test
    @DisplayName("语法错：compile 抛 IllegalStateException 且消息含 chunk 名")
    void syntaxErrorThrows() {
        var e = assertThrows(IllegalStateException.class,
            () -> LuaScriptSupport.compile("function broken( := ", "bad/broken.lua"));
        assertTrue(e.getMessage().contains("bad/broken.lua"), e.getMessage());
    }

    @Test
    @DisplayName("入口函数缺失：明确报错（指引定义 execute）")
    void missingEntryFails() {
        LuaScriptSupport.CompiledLua compiled = LuaScriptSupport.compile(
            "function other(request) end\n", "probe2");
        var e = assertThrows(IllegalStateException.class,
            () -> LuaScriptSupport.invoke(compiled, "execute",
                new StubRequest(new byte[0]), new StubResponse()));
        assertTrue(e.getMessage().contains("execute"), e.getMessage());
    }

    private static final class StubRequest extends AbstractRequestContext {
        StubRequest(byte[] payload) {
            super(payload, "probe");
        }

        @Override
        public String getProtocol() {
            return "http";
        }

        @Override
        public java.util.Map<String, java.util.List<String>> getHeaders() {
            return java.util.Map.of();
        }
    }

    private static final class StubResponse
        extends com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext {
        String payloadText;

        @Override
        public com.bb_docs.hermitix.mock.server.contract.ResponseContext setPayload(byte[] payload) {
            this.payloadText = new String(payload, StandardCharsets.UTF_8);
            return this;
        }

        @Override
        public byte[] getResponseBytes() {
            return payloadText == null ? new byte[0] : payloadText.getBytes(StandardCharsets.UTF_8);
        }
    }
}