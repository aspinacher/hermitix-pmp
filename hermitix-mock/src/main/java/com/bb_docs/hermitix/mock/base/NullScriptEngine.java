package com.bb_docs.hermitix.mock.server.base;

import java.nio.file.Path;
import java.util.Map;

/**
 * 空脚本引擎：无 Groovy 交易的模块（如 warServer）满足基类契约用。
 *
 * <p>不扫描、不注册路由、不启动热加载——避免该模块被迫加载
 * 其他协议引擎（如 HTTP 引擎）的全链类。
 */
public class NullScriptEngine extends AbstractGroovyScriptEngine {

    public NullScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    @Override
    public void startHotReload() {
        // 空实现：无交易可扫描
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                             String mainFile, String entry, Integer cmdId,
                                             String routeKey, Integer port, Map<String, Object> config) {
        throw new UnsupportedOperationException("NullScriptEngine 不注册交易");
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        return false;
    }

    @Override
    protected String describeRoute(Transaction tx) {
        return "null-engine";
    }
}
