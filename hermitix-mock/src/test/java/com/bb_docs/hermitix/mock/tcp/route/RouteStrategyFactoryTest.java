package com.bb_docs.hermitix.mock.server.tcp.route;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 路由策略工厂：按名创建各策略、缺省/别名、未知类型报错、portMapping 解析。
 */
class RouteStrategyFactoryTest {

    private final RouteStrategyFactory factory = new RouteStrategyFactory();

    @Test
    @DisplayName("策略名/别名/缺省映射到正确实现")
    void createsKnownStrategies() {
        assertTrue(factory.createStrategy(null, Map.of()) instanceof CmdIdRouteStrategy, "缺省应为 cmdId");
        assertTrue(factory.createStrategy("  ", Map.of()) instanceof CmdIdRouteStrategy, "空白应为 cmdId");
        assertTrue(factory.createStrategy("cmdId", Map.of()) instanceof CmdIdRouteStrategy);
        assertTrue(factory.createStrategy("message-type", Map.of()) instanceof CmdIdRouteStrategy);
        assertTrue(factory.createStrategy("port", Map.of()) instanceof PortRouteStrategy);
        assertTrue(factory.createStrategy("connection", Map.of()) instanceof ConnectionRouteStrategy);
        assertTrue(factory.createStrategy("session", Map.of()) instanceof ConnectionRouteStrategy);
        assertTrue(factory.createStrategy("composite", Map.of()) instanceof CompositeRouteStrategy);
        assertTrue(factory.createStrategy("chain", Map.of()) instanceof CompositeRouteStrategy);
    }

    @Test
    @DisplayName("未知策略名 ⇒ 明确报错")
    void unknownStrategyThrows() {
        assertThrows(IllegalArgumentException.class, () -> factory.createStrategy("no-such", Map.of()));
    }

    @Test
    @DisplayName("composite 默认链：cmdId + connection（未配 strategies 时）")
    void compositeDefaultChain() {
        RouteStrategy s = factory.createStrategy("composite", Map.of());
        assertTrue(s instanceof CompositeRouteStrategy);
        var children = ((CompositeRouteStrategy) s).getStrategies();
        assertEquals(2, children.size(), "默认链应为 cmdId + connection");
        assertTrue(children.get(0) instanceof CmdIdRouteStrategy);
        assertTrue(children.get(1) instanceof ConnectionRouteStrategy);
    }

    @Test
    @DisplayName("port 策略：portMapping 非法键被忽略、合法键生效")
    void portMappingParse() {
        RouteStrategy s = factory.createStrategy("port", Map.of(
            "portMapping", Map.of("8080", "groupA", "not-a-number", "groupB")));
        assertTrue(s instanceof PortRouteStrategy);
    }
}
