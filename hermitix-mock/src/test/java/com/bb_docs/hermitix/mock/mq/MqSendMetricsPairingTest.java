package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrame;
import io.netty.channel.DefaultChannelId;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SEND 路径的**埋点配对**不变式：`metrics.begin()` 之后无论哪个出口，`end` 必须被调用一次
 * ——否则 `hermitix_requests_in_flight` 只增不减（静默泄漏，`/metrics` 的 gauge 越走越高）。
 *
 * <p>为何值得单测：MQ handler 原先只 catch {@code RejectedExecutionException}，没有通用兜底；
 * begin 之后、submit 之前的任何意外会一路抛到 {@code exceptionCaught}，而那里**只 log+close、
 * 不 end**。TCP handler 早有同样的通用兜底，MQ 漏了（本轮补齐并对齐）。
 *
 * <p>注入方式：继承真实的 {@link MqGroovyScriptEngine} 覆盖 {@code matchTransaction} 抛异常
 * （不使用 Mockito——项目无此依赖）。这正好是"提交前意外"那一类。
 */
class MqSendMetricsPairingTest {

    private static final Path DUMMY_DIR = Path.of(".");

    /** begin 之后才抛错的引擎：模拟"路由查询这一步本身出错"。 */
    private static final class ExplodingEngine extends MqGroovyScriptEngine {
        ExplodingEngine() {
            super(DUMMY_DIR.toString());
        }

        @Override
        public com.bb_docs.hermitix.mock.server.base.MatchResult matchTransaction(String destination) {
            throw new IllegalStateException("模拟 submit 之前的意外");
        }
    }

    /** 正常匹配的引擎（构造开销大，故只做这一种用途；匹配结果带一个空壳交易）。 */
    private static final class StubEngine extends MqGroovyScriptEngine {
        private final String dest;

        StubEngine(String dest) {
            super(DUMMY_DIR.toString());
            this.dest = dest;
        }

        @Override
        public com.bb_docs.hermitix.mock.server.base.MatchResult matchTransaction(String destination) {
            if (!dest.equals(destination)) {
                return null;
            }
            Transaction tx = new Transaction(null, "t", DUMMY_DIR, "main.groovy", "execute",
                null, null, null, null, null);
            return new com.bb_docs.hermitix.mock.server.base.MatchResult(tx, Map.of());
        }
    }

    private static StompFrame sendFrame(String destination) {
        StompFrame f = new StompFrame("SEND");
        f.setHeader("destination", destination);
        f.setBody("ping".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return f;
    }

    private static EmbeddedChannel channel(MqGroovyScriptEngine engine, Metrics metrics) {
        MqServerHandler handler = new MqServerHandler(engine, new ConcurrentHashMap<>(),
            new ScriptExecutor(), metrics);
        return new EmbeddedChannel(DefaultChannelId.newInstance(), handler);
    }

    @Test
    @DisplayName("submit 前意外（matchTransaction 抛错）：end 必须配对、回 ERROR 帧、在途归零")
    void unexpectedExceptionStillEndsMetric() {
        Metrics metrics = new Metrics("mqServer", "test", "0");
        EmbeddedChannel ch = channel(new ExplodingEngine(), metrics);
        try {
            assertEquals(0, metrics.inFlight(), "请求前在途应为 0");
            ch.writeInbound(sendFrame("/queue/x"));

            assertEquals(0, metrics.inFlight(),
                "异常路径也必须 end——否则 inFlight 只增不减，/metrics 的 gauge 越走越高");
            Object out = ch.outboundMessages().poll();
            assertTrue(out instanceof StompFrame, "应有响应帧，实际: " + out);
            assertEquals("ERROR", ((StompFrame) out).getCommand(),
                "意外异常应回 ERROR 帧（而不是把连接静默关掉）");
        } finally {
            ch.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("正常路径：在途数同样归零（配对不只对异常路径成立）")
    void happyPathAlsoEndsMetric() {
        Metrics metrics = new Metrics("mqServer", "test", "0");
        EmbeddedChannel ch = channel(new StubEngine("/queue/y"), metrics);
        try {
            ch.writeInbound(sendFrame("/queue/y"));
            ch.runPendingTasks();
            assertEquals(0, metrics.inFlight(), "正常路径 end 后也应归零");
        } finally {
            ch.finishAndReleaseAll();
        }
    }
}
