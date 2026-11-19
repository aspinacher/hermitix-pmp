package com.bb_docs.hermitix.mock.server.engine.mq;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MQ 专用 Groovy 脚本引擎。
 * 基于 destination（消息目的地，如 /queue/service.transfer）路由：
 * transaction.yaml 的 {@code destination} 字段匹配 SEND 帧的目的地。
 */
public class MqGroovyScriptEngine extends AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(MqGroovyScriptEngine.class);

    /**
     * 路由索引（每次热扫描后重建）：destination → 交易，把「每条消息排序 + 线性查找」降为查表。
     * 同 destination 多条时取 (组名, 交易名) 序最小者（与原有的确定性口径一致）。只读、构建后不改动。
     */
    private volatile Map<String, MqTransaction> byDestination = Map.of();

    public MqGroovyScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    /** 每次扫描（含热加载）后重建路由索引（基类钩子，实现体见 {@link #rebuildIndex}）。 */
    @Override
    protected void rebuildIndexes() {
        rebuildIndex();
    }

    /** 由当前已注册交易重建 destination 索引。 */
    private void rebuildIndex() {
        Map<String, MqTransaction> map = new HashMap<>();
        List<Transaction> all = new ArrayList<>(getAllTransactions());
        all.sort(Comparator.comparing(Transaction::getGroup).thenComparing(Transaction::getName));
        for (Transaction t : all) {
            MqTransaction mq = (MqTransaction) t;
            if (mq.destination != null) {
                map.putIfAbsent(mq.destination, mq);
            }
        }
        this.byDestination = map;
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                            String mainFile, String entry, Integer cmdId,
                                            String routeKey, Integer port, Map<String, Object> config) {
        // destination 优先；未配置时回退 routeKey
        Object dest = config.get("destination");
        String destination = dest != null ? dest.toString().trim()
            : (routeKey != null ? routeKey : null);
        if (destination == null) {
            log.warn("无效 MQ 交易配置 (缺少 destination): {}/{}", group.name, txName);
            return null;
        }
        return new MqTransaction(group, txName, destination,
            transactionDir, mainFile, entry, cmdId, routeKey, port);
    }

    @Override
    protected java.util.Set<String> allowedConfigKeys() {
        return plus(java.util.Set.of("destination"));   // MQ 独有键 + 通用键（M10）
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        // 本引擎创建的交易恒为 MqTransaction，直接取 destination 比对
        return ((MqTransaction) existing).destination.equals(((MqTransaction) newTx).destination);
    }

    @Override
    protected String describeRoute(Transaction tx) {
        return "destination=" + ((MqTransaction) tx).destination;
    }

    /** 按消息目的地匹配交易（精确匹配）。索引在热扫描后重建；同目的地多条时取 (组名, 交易名) 序最小者（确定）。 */
    public MatchResult matchTransaction(String destination) {
        if (destination == null) {
            return null;
        }
        MqTransaction tx = byDestination.get(destination);
        return tx != null ? new MatchResult(tx, null) : null;
    }

    /** MQ 专用交易：destination 路由信息。 */
    public static class MqTransaction extends Transaction {
        final String destination;

        MqTransaction(Group group, String name, String destination,
                      Path transactionDir, String mainFile, String entryMethod,
                      Integer cmdId, String routeKey, Integer port) {
            super(group, name, transactionDir, mainFile, entryMethod, cmdId, routeKey, port,
                null, null);
            this.destination = destination;
        }

        public String getDestination() {
            return destination;
        }

        @Override
        public String getRouteKey() {
            return destination != null ? destination : super.getRouteKey();
        }
    }
}
