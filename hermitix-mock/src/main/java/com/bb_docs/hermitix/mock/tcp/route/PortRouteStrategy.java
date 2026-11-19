package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 端口路由策略。
 * 不同监听端口对应不同的交易组/交易。
 * 适用于多端口部署场景。
 */
public class PortRouteStrategy implements RouteStrategy {

    private static final Logger log = LoggerFactory.getLogger(PortRouteStrategy.class);

    private final Map<Integer, String> portToGroup; // port -> groupName
    /** 已告警过的端口（组内多交易 ⇒ 端口路由有歧义），只告警一次，别按请求刷屏。 */
    private final Set<Integer> warnedAmbiguousPorts = ConcurrentHashMap.newKeySet();

    public PortRouteStrategy(Map<Integer, String> portToGroup) {
        this.portToGroup = portToGroup != null ? portToGroup : Collections.emptyMap();
    }

    @Override
    public String getName() {
        return "port";
    }

    @Override
    public MatchResult match(RequestContext request, TcpGroovyScriptEngine scriptEngine) {
        // 从属性中获取监听端口（由 Handler 设置）
        Integer localPort = (Integer) request.getAttribute("localPort");
        if (localPort == null) {
            return null;
        }

        String groupName = portToGroup.get(localPort);
        if (groupName == null) {
            return null;
        }

        // 该端口的组**可能**有多个交易。此前取「遍历到的第一个」——而 `getAllTcpTransactions` 来自
        // ConcurrentHashMap（**无序**）⇒ 命中的交易不确定（T-1）。改为**按交易名序取最小者**（确定），
        // 并在组内多交易时**告警一次**：端口路由本就该一对一，多交易请改用 cmdId/routeKey 策略。
        // 引擎已按名排序，直接取首（免去每请求遍历全量交易）。
        List<Transaction> groupTxs = scriptEngine.tcpTransactionsOfGroup(groupName);
        if (groupTxs.isEmpty()) {
            return null;
        }
        Transaction picked = groupTxs.get(0);
        int count = groupTxs.size();
        if (count > 1 && warnedAmbiguousPorts.add(localPort)) {
            log.warn("端口 {} 的组 '{}' 有 {} 个交易——按名字序取 '{}'（确定性）。端口路由应一对一，"
                    + "组内多交易请改用 cmdId / routeKey 路由策略（见《挡板运行时/02》T-1）",
                localPort, groupName, count, picked.getName());
        }
        return new MatchResult(picked, request.getPathParams());
    }
}
