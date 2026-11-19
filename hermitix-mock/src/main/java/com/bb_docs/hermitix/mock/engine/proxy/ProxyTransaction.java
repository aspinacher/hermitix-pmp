package com.bb_docs.hermitix.mock.server.engine.proxy;

import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;

import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * 代理挡板交易：method + path 路由（与 HTTP 挡板同构）+ 可选上游定义 + 记录开关 +
 * 可选的「拦截」入口（转发前运行，可改写目标下游或短路）。
 */
public class ProxyTransaction extends Transaction {

    public final String method;
    public final String path;
    /** 静态上游定义；null = 纯观测（不转发）。拦截脚本可用 setUpstream 覆盖。 */
    public final Upstream upstream;
    /** 交易级记录开关（false 表示该交易不落盘）。 */
    public final boolean recordEnabled;
    /** 交易级记录目录覆盖（null = 用全局默认）。 */
    public final String recordDir;
    /** 转发前拦截入口方法名（null = 无拦截，直接按 upstream 转发）。 */
    public final String interceptMethod;

    private final Pattern urlPattern;
    private final boolean isRegex;

    public ProxyTransaction(Group group, String name, Path transactionDir, String mainFile,
                            String entryMethod, String method, String path,
                            Upstream upstream, boolean recordEnabled, String recordDir,
                            String interceptMethod) {
        super(group, name, transactionDir, mainFile, entryMethod, null, null, null, null, null);
        this.method = method != null ? method.toUpperCase(java.util.Locale.ROOT) : "GET";
        this.path = path;
        this.upstream = upstream;
        this.recordEnabled = recordEnabled;
        this.recordDir = recordDir;
        this.interceptMethod = (interceptMethod != null && !interceptMethod.isBlank())
            ? interceptMethod : null;
        this.isRegex = path.contains("(") || path.contains("{");
        this.urlPattern = Pattern.compile("^" + path.replaceAll("\\{[^}]+\\}", "([^/]+)") + "$");
    }

    /** 是否有拦截入口（转发前是否要先跑脚本）。 */
    public boolean hasIntercept() {
        return interceptMethod != null;
    }

    /** 执行拦截脚本（转发前）。复用基类 hook（每次新实例，并发安全）。 */
    public void executeIntercept(RequestContext request, ResponseContext response) {
        invokeEntry(interceptMethod, request, response);
    }

    /** 路径是否命中本交易（字面相等或正则/模板匹配）。 */
    public boolean matchesPath(String requestPath) {
        if (requestPath == null) {
            return false;
        }
        if (!isRegex) {
            return path.equals(requestPath);
        }
        return urlPattern.matcher(requestPath).matches();
    }

    /** 记录配置是否存在交易级目录覆盖（与开关无关，只表示"显式配过"）。 */
    public boolean hasRecordOverride() {
        return recordDir != null && !recordDir.isBlank();
    }
}
