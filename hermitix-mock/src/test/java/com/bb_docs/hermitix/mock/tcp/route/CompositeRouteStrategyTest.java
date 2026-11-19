package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 组合路由策略：顺序链首个命中返回；策略抛异常被吞后**继续**下一个（不因单个子策略异常整链失败）。
 */
class CompositeRouteStrategyTest {

    private static RouteStrategy strategy(String name, MatchResult result, boolean boom) {
        return new RouteStrategy() {
            @Override public String getName() { return name; }
            @Override public MatchResult match(RequestContext request, TcpGroovyScriptEngine engine) {
                if (boom) {
                    throw new RuntimeException(name + "-boom");
                }
                return result;
            }
        };
    }

    @Test
    @DisplayName("addStrategy(null) 被忽略；名称为 composite")
    void nullStrategyIgnored() {
        CompositeRouteStrategy cs = new CompositeRouteStrategy().addStrategy(null);
        assertTrue(cs.getStrategies().isEmpty(), "null 策略不应加入链");
        assertEquals("composite", cs.getName());
    }

    @Test
    @DisplayName("链式：抛异常的策略被吞、继续下一个；首个非 null 结果胜出")
    void skipsExceptionThenFirstHit() {
        MatchResult hit = new MatchResult(null, Map.of());
        CompositeRouteStrategy cs = new CompositeRouteStrategy()
            .addStrategy(strategy("boom", null, true))   // 抛异常 ⇒ 吞、继续
            .addStrategy(strategy("miss", null, false))  // 未命中 ⇒ 继续
            .addStrategy(strategy("hit", hit, false));   // 命中
        assertSame(hit, cs.match(null, null), "应跳过异常与未命中，取第一个命中");
    }

    @Test
    @DisplayName("链式：全不命中 ⇒ null")
    void noneMatch() {
        CompositeRouteStrategy cs = new CompositeRouteStrategy()
            .addStrategy(strategy("a", null, false))
            .addStrategy(strategy("b", null, false));
        assertNull(cs.match(null, null));
    }
}
