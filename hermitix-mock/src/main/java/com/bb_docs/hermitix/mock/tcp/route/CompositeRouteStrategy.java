package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 组合路由策略。
 * 按顺序尝试多个路由策略，第一个匹配成功即返回。
 * 支持配置：cmdId -> port -> connection 等优先级链。
 */
public class CompositeRouteStrategy implements RouteStrategy {

    private static final Logger log = LoggerFactory.getLogger(CompositeRouteStrategy.class);

    private final List<RouteStrategy> strategies = new ArrayList<>();

    public CompositeRouteStrategy() {}

    public CompositeRouteStrategy addStrategy(RouteStrategy strategy) {
        if (strategy != null) {
            strategies.add(strategy);
        }
        return this;
    }

    @Override
    public String getName() {
        return "composite";
    }

    @Override
    public MatchResult match(RequestContext request, TcpGroovyScriptEngine scriptEngine) {
        for (RouteStrategy strategy : strategies) {
            try {
                MatchResult result = strategy.match(request, scriptEngine);
                if (result != null) {
                    return result;
                }
            } catch (Exception e) {
                // 记日志后继续尝试下一个策略——此前是空 catch，异常被彻底吞掉、无法定位
                log.warn("路由策略 {} 匹配异常，继续尝试下一个: {}", strategy.getName(), e.toString());
            }
        }
        return null;
    }

    @Override
    public void onConnectionClosed(String connectionId) {
        // 转发给子策略：连接级状态（如 connection 策略的绑定表）需要按连接清理，否则泄漏
        for (RouteStrategy strategy : strategies) {
            strategy.onConnectionClosed(connectionId);
        }
    }

    public List<RouteStrategy> getStrategies() {
        return strategies;
    }
}