package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 连接级路由的连接清理：单策略与**组合策略**下，连接关闭后绑定都应被移除
 * （此前 channelInactive 只处理顶层 ConnectionRouteStrategy，组合链里的绑定按连接泄漏）。
 */
class ConnectionRouteLifecycleTest {

    private static Transaction dummyTx() {
        return new Transaction(null, "t", null, "m", "e", null, null, null, null, null);
    }

    private static TcpRequestContext reqOn(String connectionId) {
        TcpRequestContext req = new TcpRequestContext(
            new byte[0], Map.of(), Map.of(), Map.of(), "127.0.0.1");
        req.setAttribute("connectionId", connectionId);
        return req;
    }

    @Test
    @DisplayName("连接级策略：关闭连接后绑定被清除")
    void connectionStrategy_clearsOnClose() {
        ConnectionRouteStrategy s = new ConnectionRouteStrategy();
        s.bindConnection("c1", dummyTx());

        assertNotNull(s.match(reqOn("c1"), null), "绑定后应命中");
        s.onConnectionClosed("c1");
        assertNull(s.match(reqOn("c1"), null), "关闭后绑定应被清除");
    }

    @Test
    @DisplayName("组合策略：关闭连接时把清理转发给子策略")
    void composite_forwardsClose() {
        ConnectionRouteStrategy inner = new ConnectionRouteStrategy();
        CompositeRouteStrategy composite = new CompositeRouteStrategy().addStrategy(inner);
        inner.bindConnection("c1", dummyTx());

        assertNotNull(composite.match(reqOn("c1"), null), "组合策略应命中连接绑定");
        composite.onConnectionClosed("c1");
        assertNull(inner.match(reqOn("c1"), null), "关闭应转发清理子策略的绑定");
    }

    @Test
    @DisplayName("无 connectionId / 未绑定且首包无 routeKey ⇒ null；名称为 connection")
    void unboundAndNoConnectionId() {
        ConnectionRouteStrategy s = new ConnectionRouteStrategy();
        assertEquals("connection", s.getName());

        TcpRequestContext noId = new TcpRequestContext(
            new byte[0], Map.of(), Map.of(), Map.of(), "127.0.0.1");
        assertNull(s.match(noId, null), "无 connectionId 属性应返回 null");

        assertNull(s.match(reqOn("cx"), null), "未绑定且首包无 routeKey 应返回 null");
    }

    @Test
    @DisplayName("绑定记 routeKey（优先）而非交易名")
    void bindUsesRouteKey() {
        ConnectionRouteStrategy s = new ConnectionRouteStrategy();
        Transaction tx = new Transaction(null, "tname", null, "m", "e", null, "RK", null, null, null);
        s.bindConnection("c2", tx);

        assertNotNull(s.match(reqOn("c2"), null), "绑定 routeKey 后应可命中");
        assertEquals("tname", s.match(reqOn("c2"), null).transaction().getName());
    }
}
