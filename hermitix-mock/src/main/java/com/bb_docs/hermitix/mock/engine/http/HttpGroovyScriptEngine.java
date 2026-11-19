package com.bb_docs.hermitix.mock.server.engine.http;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.Group;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.http.FixedResponse;
import com.bb_docs.hermitix.mock.server.http.LineForm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP 专用 Groovy 脚本引擎。
 * 基于 path + method 的路由匹配。
 *
 * <p>path 支持三种写法（自动识别）：
 * <ul>
 *   <li>模板：{@code /api/users/{id}}（{param} 转命名捕获组，匹配单段）</li>
 *   <li>显式正则：{@code ^/api/v(?<ver>\d+)/users$}（^ 开头或 $ 结尾）</li>
 *   <li>自动识别正则：含正则元字符（{@code \d}、{@code | + * [ ( ?}）
 *       或非标识符花括号（如量词 {@code {2}}）时按正则处理，
 *       如 {@code /api/items/\d+}</li>
 * </ul>
 * 命名捕获组（{@code (?<name>...)}）自动提取为 pathParams，脚本经
 * {@code request.getPathParam("name")} 读取。
 */
public class HttpGroovyScriptEngine extends AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(HttpGroovyScriptEngine.class);

    /**
     * 路由索引（每次热扫描后重建，见 {@link #rebuildIndex()}）：把「每请求全量遍历 + 排序」降为查表。
     * 只读、构建后不再改动——volatile 写发布，事件线程读取无锁。
     * <ul>
     *   <li>{@code literalIndex}：method → 字面路径 → 已按优先级排序的交易（通常 1 个）</li>
     *   <li>{@code patternIndex}：method → 模板/正则交易（**已按优先级预排序**）</li>
     * </ul>
     */
    private volatile Map<String, Map<String, List<HttpTransaction>>> literalIndex = Map.of();
    private volatile Map<String, List<HttpTransaction>> patternIndex = Map.of();

    public HttpGroovyScriptEngine(String scriptRootDir) {
        super(scriptRootDir);
    }

    /** 每次扫描（含热加载）后重建路由索引（基类钩子，实现体见 {@link #rebuildIndex}）。 */
    @Override
    protected void rebuildIndexes() {
        rebuildIndex();
    }

    /** 由当前已注册交易重建两张索引（字面精确表 + 模板/正则有序表）。 */
    private void rebuildIndex() {
        Map<String, Map<String, List<HttpTransaction>>> literal = new HashMap<>();
        Map<String, List<HttpTransaction>> pattern = new HashMap<>();
        for (Group group : groups.values()) {
            for (Transaction transaction : group.transactions.values()) {
                HttpTransaction tx = (HttpTransaction) transaction;
                if (tx.isRegex() || tx.path.indexOf('{') >= 0) {
                    pattern.computeIfAbsent(tx.method, k -> new ArrayList<>()).add(tx);
                } else {
                    literal.computeIfAbsent(tx.method, k -> new HashMap<>())
                        .computeIfAbsent(tx.path, k -> new ArrayList<>()).add(tx);
                }
            }
        }
        // 预排序：模板/正则列表整体排；字面同路径的多条（重名路由）也排，取首即确定性命中
        pattern.values().forEach(list -> list.sort(ROUTE_PRECEDENCE));
        literal.values().forEach(byPath -> byPath.values().forEach(list -> list.sort(ROUTE_PRECEDENCE)));
        this.literalIndex = literal;
        this.patternIndex = pattern;
    }

    @Override
    protected boolean supportsDeclarativeResponse() {
        return true;
    }

    @Override
    protected Set<String> allowedConfigKeys() {
        return plus(Set.of("method", "path", "websocket", "sse"));   // HTTP 独有键 + 通用键（M10；websocket 见 M08；sse 见 M14）
    }

    @Override
    protected boolean supportsFaultInjection() {
        return true;   // HTTP：fault.http 节（M05）
    }

    @Override
    protected Transaction createTransaction(Group group, String txName, Path transactionDir,
                                            String mainFile, String entry, Integer cmdId,
                                            String routeKey, Integer port, Map<String, Object> config) {
        String method = (String) config.get("method");
        String path = (String) config.get("path");

        // 单行简写（§3.5）：`line: <METHOD> [/<path>] -> <status> [<body>]` —— 展开成 method(+path) + response。
        Map<String, Object> responseCfg = null;
        Object lineCfg = config.get("line");
        if (lineCfg != null) {
            if (config.containsKey("response")) {
                log.warn("交易同时声明 line 与 response（二选一），拒绝注册: {}/{}", group.name, txName);
                return null;
            }
            try {
                LineForm.Parsed parsed = LineForm.parse(lineCfg.toString());
                if (method == null) {
                    method = parsed.method();
                }
                if (path == null) {
                    path = parsed.path();
                }
                responseCfg = parsed.response();
            } catch (IllegalArgumentException e) {
                log.warn("line 解析失败: {}/{} — {}", group.name, txName, e.getMessage());
                return null;
            }
        }

        if (method == null || path == null) {
            log.warn("无效 HTTP 交易配置 (缺少 method/path): {}/{}", group.name, txName);
            return null;
        }

        // 声明式响应：`response:`（S1-S4）或 `line:`（§3.5）。
        if (responseCfg == null && config.get("response") instanceof Map<?, ?> rm) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) rm;
            responseCfg = m;
        } else if (responseCfg == null && config.containsKey("response")) {
            log.warn("response 配置非法（应为映射）: {}/{}", group.name, txName);
            return null;
        }
        FixedResponse fixed = responseCfg != null ? FixedResponse.fromConfig(responseCfg) : null;

        // WebSocket 交易（M08）：websocket: true——path 升级为 WS 会话，逐消息执行脚本；
        // 声明式固定响应与 WS 互斥（WS 的「响应」是逐消息的，固定响应无意义）
        boolean websocket = Boolean.TRUE.equals(config.get("websocket"))
            || "true".equalsIgnoreCase(String.valueOf(config.get("websocket")));
        if (websocket && fixed != null) {
            log.warn("websocket 交易不支持声明式 response:（逐消息语义），忽略 response 节: {}/{}", group.name, txName);
            fixed = null;
        }

        // SSE 交易（M14）：sse: true——GET 该 path 挂起长连接（text/event-stream），
        // 推送经组级 SSE 注册表；与 WS 互斥（两种长连接语义不同）
        boolean sse = Boolean.TRUE.equals(config.get("sse"))
            || "true".equalsIgnoreCase(String.valueOf(config.get("sse")));
        if (sse && websocket) {
            log.warn("sse 与 websocket 同交易互斥（两种长连接语义），忽略 sse: {}/{}", group.name, txName);
            sse = false;
        }
        if (sse && fixed != null) {
            log.warn("sse 交易不支持声明式 response:（长连接语义），忽略 response 节: {}/{}", group.name, txName);
            fixed = null;
        }

        return new HttpTransaction(group, txName, method.trim().toUpperCase(), path.trim(),
                transactionDir, mainFile, entry, cmdId, routeKey, port, fixed, websocket, sse);
    }

    @Override
    protected boolean isRouteConflict(Transaction existing, Transaction newTx) {
        // 本引擎创建的交易恒为 HttpTransaction，直接取 method/path 比对
        HttpTransaction e = (HttpTransaction) existing;
        HttpTransaction n = (HttpTransaction) newTx;
        return e.method.equals(n.method) && e.path.equals(n.path);
    }

    @Override
    protected String describeRoute(Transaction tx) {
        HttpTransaction ht = (HttpTransaction) tx;
        return ht.method + " " + ht.path;
    }

    /**
     * HTTP 协议路由匹配：按 method + path 匹配。
     * 支持路径变量 {param} 和正则。
     *
     * <p>确定性优先级：组/交易存于 {@code ConcurrentHashMap}（迭代无序），若只取「首个匹配」
     * 则重叠路由（如字面 {@code /api/items} 与模板 {@code /api/{id}}）命中不确定、重启即变。
     * 故这里收集全部候选后按固定优先级排序再取首：
     * <b>字面 &gt; 模板 &gt; 正则</b>；同类别内**更长路径优先**（更特化）；再按 路径 / 组名 / 交易名
     * 字典序兜底 —— 同一份配置下结果恒定。
     */
    public MatchResult matchTransaction(String uri, String method) {
        // 1) 字面路径：精确查表（与原实现「字面经 Pattern.quote + 全匹配」等价，且恒优先于模板/正则）
        Map<String, List<HttpTransaction>> byPath = literalIndex.get(method);
        if (byPath != null) {
            List<HttpTransaction> hits = byPath.get(uri);
            if (hits != null && !hits.isEmpty()) {
                HttpTransaction best = hits.get(0);
                return new MatchResult(best, best.extractPathParams(uri));
            }
        }
        // 2) 模板/正则：按**预排序**顺序扫，首个匹配即原实现的胜者（顺序与 ROUTE_PRECEDENCE 一致）
        List<HttpTransaction> patterns = patternIndex.get(method);
        if (patterns != null) {
            for (HttpTransaction tx : patterns) {
                Map<String, String> pathParams = tx.extractPathParams(uri);
                if (pathParams != null) {
                    return new MatchResult(tx, pathParams);
                }
            }
        }
        return null;
    }

    /** 路由优先级：字面(0) &gt; 模板(1) &gt; 正则(2)；同类内更长路径优先；末尾字典序兜底（确定性）。 */
    private static final Comparator<HttpTransaction> ROUTE_PRECEDENCE =
        Comparator
            .comparingInt((HttpTransaction t) -> t.isRegex ? 2 : (t.path.indexOf('{') >= 0 ? 1 : 0))
            .thenComparing(Comparator.comparingInt((HttpTransaction t) -> t.path.length()).reversed())
            .thenComparing(t -> t.path)
            .thenComparing(Transaction::getGroup)
            .thenComparing(Transaction::getName);

    /** HTTP 专用交易，包含 method/path 路由信息。 */
    public static class HttpTransaction extends Transaction {
        final String method;
        final String path;
        private final Pattern urlPattern;
        private final List<String> paramNames;
        private final boolean isRegex;
        /** 声明式固定响应；脚本交易为 null（《05-声明式交易》S1）。 */
        private final FixedResponse fixedResponse;
        /** WebSocket 交易（M08）：path 升级为 WS 会话，逐消息执行脚本。 */
        final boolean websocket;
        /** SSE 交易（M14）：GET 长连接挂起（text/event-stream），推送经组级 SSE 注册表。 */
        final boolean sse;

        public HttpTransaction(Group group, String name, String method, String path,
                        Path transactionDir, String mainFile, String entryMethod,
                        Integer cmdId, String routeKey, Integer port, FixedResponse fixedResponse) {
            this(group, name, method, path, transactionDir, mainFile, entryMethod,
                cmdId, routeKey, port, fixedResponse, false);
        }

        public HttpTransaction(Group group, String name, String method, String path,
                        Path transactionDir, String mainFile, String entryMethod,
                        Integer cmdId, String routeKey, Integer port, FixedResponse fixedResponse,
                        boolean websocket) {
            this(group, name, method, path, transactionDir, mainFile, entryMethod,
                cmdId, routeKey, port, fixedResponse, websocket, false);
        }

        /** 全参构造（M14 新增 sse 标志；旧签名保留——向后兼容）。 */
        public HttpTransaction(Group group, String name, String method, String path,
                        Path transactionDir, String mainFile, String entryMethod,
                        Integer cmdId, String routeKey, Integer port, FixedResponse fixedResponse,
                        boolean websocket, boolean sse) {
            super(group, name, transactionDir, mainFile, entryMethod, cmdId, routeKey, port, null, null);
            this.method = method;
            this.path = path;
            this.isRegex = isRegexPath(path);
            this.urlPattern = buildPattern(path, this.isRegex);
            this.paramNames = extractParamNames(path, this.isRegex);
            this.fixedResponse = fixedResponse;
            this.websocket = websocket;
            this.sse = sse;
        }

        /** 声明式固定响应；脚本交易为 null。 */
        public FixedResponse getFixedResponse() { return fixedResponse; }

        /** 是否为 WebSocket 交易（M08）：客户端 Upgrade 该 path 即进入 WS 会话。 */
        public boolean isWebSocket() { return websocket; }

        /** 是否为 SSE 交易（M14）：GET 该 path 即挂起长连接（text/event-stream）。 */
        public boolean isSse() { return sse; }

        /**
         * 判断是否为正则路径：
         * 显式（^ 开头或 $ 结尾），或含正则元字符 / 非模板花括号（量词等）。
         */
        public static boolean isRegexPath(String path) {
            if (path.startsWith("^") || path.endsWith("$")) {
                return true;
            }
            // 含正则元字符（排除模板花括号场景下合法出现的字符）
            for (int i = 0; i < path.length(); i++) {
                char c = path.charAt(i);
                if (c == '\\' || c == '|' || c == '+' || c == '[' || c == '(' || c == '?') {
                    return true;
                }
            }
            // 花括号内容不是合法模板参数名（字母数字下划线）则视为正则量词，如 {2,3}
            Matcher braces = Pattern.compile("\\{([^}]*)}").matcher(path);
            while (braces.find()) {
                String inner = braces.group(1);
                if (inner.isEmpty() || !inner.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
                    return true;
                }
            }
            return false;
        }

        private static Pattern buildPattern(String path, boolean isRegex) {
            if (isRegex) {
                // 正则模式：自动补全首尾锚点（写全量则不重复）
                String anchored = path;
                if (!anchored.startsWith("^")) {
                    anchored = "^" + anchored;
                }
                if (!anchored.endsWith("$")) {
                    anchored = anchored + "$";
                }
                return Pattern.compile(anchored);
            }
            // 模板模式：**字面部分按字面转义**（此前直接拼进正则 ⇒ '.' '*' 等被当元字符），
            // {param} 换成**匿名捕获组**（不能用命名组：Java 的组名不允许下划线，
            // 而模板参数名常含下划线如 {order_id} ⇒ PatternSyntaxException ⇒ 路由静默不注册）。
            StringBuilder sb = new StringBuilder("^");
            Matcher m = Pattern.compile("\\{([a-zA-Z_][a-zA-Z0-9_]*)}").matcher(path);
            int last = 0;
            while (m.find()) {
                sb.append(Pattern.quote(path.substring(last, m.start())));
                sb.append("([^/]+)");
                last = m.end();
            }
            sb.append(Pattern.quote(path.substring(last)));
            return Pattern.compile(sb.append('$').toString());
        }

        private static List<String> extractParamNames(String path, boolean isRegex) {
            List<String> names = new ArrayList<>();
            if (isRegex) {
                // 从正则中提取命名捕获组 (?<name>...)
                Matcher matcher = Pattern.compile("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>").matcher(path);
                while (matcher.find()) {
                    names.add(matcher.group(1));
                }
            } else {
                // 从模板中提取 {param}
                Matcher matcher = Pattern.compile("\\{([a-zA-Z_][a-zA-Z0-9_]*)}").matcher(path);
                while (matcher.find()) {
                    names.add(matcher.group(1));
                }
            }
            return names;
        }

        public Map<String, String> extractPathParams(String uri) {
            Matcher matcher = urlPattern.matcher(uri);
            if (!matcher.matches()) {
                return null;
            }
            Map<String, String> params = new HashMap<>();
            for (int i = 0; i < paramNames.size(); i++) {
                // 模板走匿名组（按出现次序对应 paramNames）；显式正则走命名组
                String value = isRegex ? matcher.group(paramNames.get(i)) : matcher.group(i + 1);
                if (value != null) {
                    params.put(paramNames.get(i), value);
                }
            }
            return params;
        }

        /** 是否为正则路径（调试/日志展示用）。 */
        public boolean isRegex() {
            return isRegex;
        }
    }
}
