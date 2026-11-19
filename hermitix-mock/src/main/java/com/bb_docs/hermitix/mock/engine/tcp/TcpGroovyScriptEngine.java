package com.bb_docs.hermitix.mock.server.engine.tcp;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.tcp.TcpFixedResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * TCP 专用 Groovy 脚本引擎。
 * 基于 cmdId / routeKey / connection 的协议路由匹配。
 */
public class TcpGroovyScriptEngine extends AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(TcpGroovyScriptEngine.class);

    /**
     * 路由索引（每次热扫描后重建）：把「每包线性遍历 / 每包排序」降为查表。
     * 只读、构建后不再改动——volatile 写发布，事件线程读取无锁。同键多条时取
     * (组名, 交易名) 序最小者，与原有的确定性口径一致。
     */
    private volatile Map<Integer, Transaction> byCmdId = Map.of();
    private volatile Map<String, Transaction> byRouteKey = Map.of();
    private volatile Map<String, Transaction> byName = Map.of();
    private volatile Map<Integer, Transaction> byPort = Map.of();
    private volatile Map<String, List<Transaction>> byGroup = Map.of();

    public TcpGroovyScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    @Override
    protected boolean supportsFaultInjection() {
        return true;   // TCP：fault.tcp 节（M05）
    }

    /** 每次扫描（含热加载）后重建路由索引（基类钩子，实现体见 {@link #rebuildIndex}）。 */
    @Override
    protected void rebuildIndexes() {
        rebuildIndex();
    }

    /** 由当前已注册交易重建索引。 */
    private void rebuildIndex() {
        Map<Integer, Transaction> cmd = new HashMap<>();
        Map<String, Transaction> rk = new HashMap<>();
        Map<String, Transaction> nm = new HashMap<>();
        Map<Integer, Transaction> port = new HashMap<>();
        Map<String, List<Transaction>> group = new HashMap<>();

        List<Transaction> all = new ArrayList<>(getAllTransactions());
        all.sort(Comparator.comparing(Transaction::getGroup).thenComparing(Transaction::getName));
        for (Transaction t : all) {
            if (t.getCmdId() != null) {
                cmd.putIfAbsent(t.getCmdId(), t);
            }
            if (t.getRouteKey() != null) {
                rk.putIfAbsent(t.getRouteKey(), t);
            }
            nm.putIfAbsent(t.getName(), t);
            if (t.getPort() != null) {
                port.putIfAbsent(t.getPort(), t);
            }
            group.computeIfAbsent(t.getGroup(), k -> new ArrayList<>()).add(t);
        }
        this.byCmdId = cmd;
        this.byRouteKey = rk;
        this.byName = nm;
        this.byPort = port;
        this.byGroup = group;
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                            String mainFile, String entry, Integer cmdId,
                                            String routeKey, Integer port, Map<String, Object> config) {
        // 编解码器配置（组维度）：codec.type + codec.config
        String codecType = null;
        Map<String, Object> codecConfig = null;
        Object codecNode = config.get("codec");
        if (codecNode instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> codec = (Map<String, Object>) codecNode;
            codecType = codec.get("type") != null ? codec.get("type").toString().trim() : null;
            Object cfg = codec.get("config");
            if (cfg instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> cfgMap = (Map<String, Object>) cfg;
                codecConfig = new HashMap<>(cfgMap);
            }
        }

        // 声明式字段级响应（M09）：response: 节，**仅 iso8583**（fields 语义）——
        // 其它 codec 配了 response 显式告警（不静默无效，K10 教训）。
        TcpFixedResponse fixedResponse = null;
        if (config.get("response") instanceof Map<?, ?> rm) {
            if ("iso8583".equals(codecType)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> responseCfg = (Map<String, Object>) rm;
                fixedResponse = TcpFixedResponse.fromConfig(responseCfg, txName);
                if (fixedResponse == null) {
                    log.warn("response: 节渲染不出任何头，忽略声明式（交易: {}/{}）", group.name, txName);
                }
            } else {
                log.warn("本交易的 codec={} 暂不支持 response: 声明式（当前仅 iso8583），拒绝注册: {}/{}",
                    codecType, group.name, txName);
                return null;   // 无 main（脚本）又无声明式 ⇒ 无可执行的交易，注册即无效
            }
        }

        return new TcpTransaction(group, txName, transactionDir, mainFile, entry, cmdId, routeKey, port, codecType, codecConfig, fixedResponse);
    }

    @Override
    protected boolean supportsDeclarativeResponse() {
        return true;   // TCP：response: 节（M09，仅 iso8583 codec 生效）
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        // 本引擎创建的交易恒为 TcpTransaction，直接取字段比对
        TcpTransaction e = (TcpTransaction) existing;
        TcpTransaction n = (TcpTransaction) newTx;
        // cmdId 冲突
        if (e.cmdId != null && n.cmdId != null && e.cmdId.equals(n.cmdId)) {
            return true;
        }
        // routeKey 冲突
        if (e.routeKey != null && n.routeKey != null && e.routeKey.equals(n.routeKey)) {
            return true;
        }
        // 端口：TCP 是「一组一个端口」，组内各交易**应当同端口**——故冲突判**不同**端口（配置不一致），
        // 而非相同端口（相同是正常情形，此前写反了 → 每次重载对正常配置刷「路由冲突」警告）。
        if (e.port != null && n.port != null && !e.port.equals(n.port)) {
            return true;
        }
        return false;
    }

    @Override
    protected String describeRoute(Transaction tx) {
        TcpTransaction tt = (TcpTransaction) tx;
        if (tt.port != null) return "port=" + tt.port;
        if (tt.cmdId != null) return "cmdId=" + tt.cmdId;
        if (tt.routeKey != null) return "routeKey=" + tt.routeKey;
        return tt.getName();
    }

    /**
     * TCP 协议路由匹配：优先按 cmdId，其次按 routeKey。
     * 实际路由由 RouteStrategy 实现，此处提供基础查找。
     */
    public Transaction matchByCmdId(int cmdId) {
        return byCmdId.get(cmdId);
    }

    /** 按 routeKey 查；查不到再按交易名查（与原「routeKey 精确优先于交易名」一致）。 */
    public Transaction matchByRouteKey(String routeKey) {
        if (routeKey == null) {
            return null;
        }
        Transaction tx = byRouteKey.get(routeKey);
        return tx != null ? tx : byName.get(routeKey);
    }

    public Transaction matchByPort(int port) {
        return byPort.get(port);
    }

    /** 获取所有 TCP 交易（供路由策略遍历；保持返回快照列表的旧语义）。 */
    public Collection<Transaction> getAllTcpTransactions() {
        return getAllTransactions();
    }

    /** 某组内的交易（按交易名排序，确定性）——端口路由据此取名序最小者，免去每请求遍历全量。 */
    public List<Transaction> tcpTransactionsOfGroup(String groupName) {
        List<Transaction> list = byGroup.get(groupName);
        return list != null ? list : List.of();
    }

    /** TCP 专用交易，包含 cmdId/routeKey/port/编解码器配置。 */
    public static class TcpTransaction extends Transaction {
        final Integer cmdId;
        final String routeKey;
        final Integer port;
        /** 声明式字段级响应（M09）：response: 节（仅 iso8583）；脚本交易为 null。 */
        final TcpFixedResponse fixedResponse;

        TcpTransaction(Group group, String name, Path transactionDir, String mainFile,
                       String entryMethod, Integer cmdId, String routeKey, Integer port,
                       String codecType, Map<String, Object> codecConfig, TcpFixedResponse fixedResponse) {
            super(group, name, transactionDir, mainFile, entryMethod, cmdId, routeKey, port, codecType, codecConfig);
            this.cmdId = cmdId;
            this.routeKey = routeKey;
            this.port = port;
            this.fixedResponse = fixedResponse;
        }

        @Override
        public Integer getCmdId() { return cmdId; }
        @Override
        public String getRouteKey() { return routeKey; }
        public Integer getPort() { return port; }
        /** 声明式字段级响应；脚本交易为 null（与 HTTP 的 {@code HttpTransaction.getFixedResponse} 对称）。 */
        public TcpFixedResponse getFixedResponse() { return fixedResponse; }
    }
}
