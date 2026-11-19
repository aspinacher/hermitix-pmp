package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import groovy.lang.GroovyClassLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 会话跨请求共享集成测试（M04 黄金路径）：**真实 Groovy 编译 + 真实 Transaction 执行链**，
 * 两个交易（同一组）分两步跑——第一步写会话，第二步读会话。覆盖注入点
 * {@code Transaction.invokeEntry} → {@code Group.sessions()} 的整条生产路径。
 */
class SessionCrossRequestTest {

    /** 简化请求上下文：只用于测试执行链（载荷/来源随意）。 */
    private static RequestContext request() {
        return new AbstractRequestContext(new byte[0], "127.0.0.1") {
            @Override
            public String getProtocol() {
                return "http";
            }

            @Override
            public java.util.Map<String, java.util.List<String>> getHeaders() {
                return java.util.Map.of();
            }
        };
    }

    /** 简化响应上下文：脚本 setPayloadText 后读回。 */
    private static ResponseContext response() {
        return new AbstractResponseContext() { };
    }

    private static String body(ResponseContext resp) {
        return new String(resp.getResponseBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void 两步交易共享组级会话(@TempDir Path dir) throws Exception {
        // 第一步：把 token 写进会话；第二步：读回并回显
        Files.writeString(dir.resolve("step1.groovy"), """
            void execute(request, response) {
                request.session.put("token", "T-123")
                response.setPayloadText("ok1")
            }
            """);
        Files.writeString(dir.resolve("step2.groovy"), """
            void execute(request, response) {
                def t = request.session.get("token")
                response.setPayloadText("got=" + t)
            }
            """);

        Group group = new Group("g", new GroovyClassLoader(), dir);
        Transaction step1 = new Transaction(group, "step1", dir, "step1.groovy", "execute",
            null, null, null, null, null);
        Transaction step2 = new Transaction(group, "step2", dir, "step2.groovy", "execute",
            null, null, null, null, null);

        step1.execute(request(), response());
        ResponseContext resp2 = response();
        step2.execute(request(), resp2);

        assertEquals("got=T-123", body(resp2), "第二步必须读到第一步写入的会话值");
    }

    @Test
    void 未注入会话时脚本读到null不崩(@TempDir Path dir) throws Exception {
        // 契约：getSession() default null（测试替身路径）——脚本侧须按 null 容错
        Files.writeString(dir.resolve("noop.groovy"), """
            void execute(request, response) {
                def s = request.session
                response.setPayloadText(s == null ? "no-session" : "has-session")
            }
            """);
        Group group = new Group("g", new GroovyClassLoader(), dir);
        Transaction tx = new Transaction(group, "noop", dir, "noop.groovy", "execute",
            null, null, null, null, null);
        ResponseContext resp = response();
        tx.execute(new AbstractRequestContext(new byte[0], "127.0.0.1") {
            @Override
            public String getProtocol() {
                return "http";
            }

            @Override
            public java.util.Map<String, java.util.List<String>> getHeaders() {
                return java.util.Map.of();
            }
        }, resp);
        // 生产路径（本测试经由 Transaction.execute）恒注入 ⇒ 应为 has-session
        assertEquals("has-session", body(resp));
    }

    @Test
    void 组重建即会话重置(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("w.groovy"), """
            void execute(request, response) {
                request.session.put("k", "v")
                response.setPayloadText("ok")
            }
            """);
        // 模拟组热加载：旧组 close（会话清空）后建新组——新组读不到旧会话
        Group oldGroup = new Group("g", new GroovyClassLoader(), dir);
        new Transaction(oldGroup, "w", dir, "w.groovy", "execute",
            null, null, null, null, null).execute(request(), response());
        oldGroup.close();

        Group newGroup = new Group("g", new GroovyClassLoader(), dir);
        assertFalse(newGroup.sessions().has("k"), "新组的会话必须是空的（组隔离/重建重置语义）");
    }
}
