package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;

/**
 * 消息类型路由策略 (CmdId 路由)。
 * 根据 TCP 包头中的 cmdId/msgType 字段路由到对应交易。
 * 配置文件 transaction.yaml 需包含 cmdId 字段。
 */
public class CmdIdRouteStrategy implements RouteStrategy {

    public static final String DEFAULT_CMD_ID_HEADER = "cmdId";
    public static final String DEFAULT_MSG_TYPE_HEADER = "msgType";

    private final String cmdIdHeaderName;
    private final String msgTypeHeaderName;

    public CmdIdRouteStrategy() {
        this(DEFAULT_CMD_ID_HEADER, DEFAULT_MSG_TYPE_HEADER);
    }

    public CmdIdRouteStrategy(String cmdIdHeaderName, String msgTypeHeaderName) {
        this.cmdIdHeaderName = cmdIdHeaderName;
        this.msgTypeHeaderName = msgTypeHeaderName;
    }

    @Override
    public String getName() {
        return "cmdId";
    }

    @Override
    public MatchResult match(RequestContext request, TcpGroovyScriptEngine scriptEngine) {
        // 1. 尝试从头部获取 cmdId
        String cmdIdStr = request.getHeader(cmdIdHeaderName);
        if (cmdIdStr == null) {
            cmdIdStr = request.getHeader(msgTypeHeaderName);
        }
        if (cmdIdStr == null) {
            // 尝试从 pathParams 获取（路由预解析）
            cmdIdStr = request.getPathParams().get("cmdId");
        }

        if (cmdIdStr == null) {
            return null;
        }

        int cmdId;
        try {
            cmdId = Integer.parseInt(cmdIdStr.trim());
        } catch (NumberFormatException e) {
            return null;
        }

        // 2. 使用脚本引擎的公共方法查找交易
        Transaction transaction = scriptEngine.matchByCmdId(cmdId);
        if (transaction != null) {
            return new MatchResult(transaction, request.getPathParams());
        }

        return null;
    }
}