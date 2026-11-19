package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 连接级路由策略。
 * 连接建立时通过首包握手指定交易，后续复用连接处理同一交易。
 * 适用于长连接、会话保持场景。
 *
 * <p>绑定记的是**路由标识（routeKey 或交易名）**，命中时按标识**重新解析**交易——热加载会重建
 * {@code Transaction}/{@code Group}，若缓存旧交易对象，长连接将一直跑旧脚本（且旧 Group 已关、
 * 可能 NoClassDefFoundError）。解析不到时才回退到绑定快照。
 */
public class ConnectionRouteStrategy implements RouteStrategy {

    /** 连接 ID -> 绑定交易（快照，解析不到时回退用）。 */
    private final Map<String, Transaction> connectionRoutes = new ConcurrentHashMap<>();
    /** 连接 ID -> 路由标识（routeKey 或交易名），命中时按它重新解析。 */
    private final Map<String, String> connectionKeys = new ConcurrentHashMap<>();

    @Override
    public String getName() {
        return "connection";
    }

    @Override
    public MatchResult match(RequestContext request, TcpGroovyScriptEngine scriptEngine) {
        // 从属性获取连接 ID
        String connectionId = (String) request.getAttribute("connectionId");
        if (connectionId == null) {
            return null;
        }

        // 已绑定：按标识**重新解析**（拿热加载后的新交易），解析不到再回退快照
        String key = connectionKeys.get(connectionId);
        if (key != null) {
            Transaction tx = scriptEngine != null ? scriptEngine.matchByRouteKey(key) : null;
            if (tx == null) {
                tx = connectionRoutes.get(connectionId);
            }
            return tx != null ? new MatchResult(tx, request.getPathParams()) : null;
        }

        // 首包：尝试从头部/载荷解析交易标识并绑定
        String routeKey = request.getHeader("routeKey");
        if (routeKey == null) {
            routeKey = request.getPathParams().get("routeKey");
        }

        if (routeKey != null) {
            Transaction transaction = scriptEngine.matchByRouteKey(routeKey);
            if (transaction != null) {
                connectionKeys.put(connectionId, routeKey);
                connectionRoutes.put(connectionId, transaction);
                return new MatchResult(transaction, request.getPathParams());
            }
        }

        return null;
    }

    /**
     * 手动绑定连接到交易（用于握手包处理后）。
     */
    public void bindConnection(String connectionId, Transaction transaction) {
        connectionRoutes.put(connectionId, transaction);
        connectionKeys.put(connectionId,
            transaction.getRouteKey() != null ? transaction.getRouteKey() : transaction.getName());
    }

    @Override
    public void onConnectionClosed(String connectionId) {
        connectionRoutes.remove(connectionId);
        connectionKeys.remove(connectionId);
    }
}
