package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;

/**
 * 路由策略接口。
 * 根据请求上下文决定路由到哪个交易脚本。
 */
public interface RouteStrategy {
    /**
     * 策略名称，用于配置标识。
     */
    String getName();

    /**
     * 匹配路由。
     *
     * @param request      请求上下文
     * @param scriptEngine 脚本引擎（用于查询已注册的交易）
     * @return 匹配结果，null 表示未匹配
     */
    MatchResult match(RequestContext request, TcpGroovyScriptEngine scriptEngine);

    /**
     * 连接关闭回调：有连接级状态的策略（如 {@link ConnectionRouteStrategy}）在此清理，
     * 避免按连接累积。组合策略应把本回调**转发**给其子策略。默认无操作。
     */
    default void onConnectionClosed(String connectionId) {
    }
}