package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.ErrorCode;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.script.EventPublisher;
import com.bb_docs.hermitix.orbit.plugin.HookInvoker;
import com.bb_docs.hermitix.orbit.policy.PolicyEnforcer;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.JwtService;
import com.bb_docs.hermitix.orbit.security.ProjectResolver;
import com.bb_docs.hermitix.orbit.security.RoleAuthorities;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.SseHandler;
import com.nimbusds.jwt.JWTClaimsSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 请求处理器：`请求 → 认证 → 路由匹配 → 权限校验 → 调用处理函数 → 写回统一信封`。
 *
 * <p>页面类请求（非 `/api/**` 且未命中任何路由）交给 {@link StaticFiles}，带 SPA 回退——
 * 前端用 history 路由，`/cases`、`/defects/12` 在服务器上并没有对应文件，必须回退到 `index.html`，
 * 否则刷新即白屏。但**带扩展名却没命中的路径不回退**：否则拼错的资源会返回一坨 HTML，
 * 前端 `JSON.parse` 崩溃、404 语义也丢了。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class RequestHandler {

    private static final Logger log = LoggerFactory.getLogger(RequestHandler.class);

    private static final String BEARER = "Bearer ";

    private final Router router;
    private final Database database;
    private final ObjectMapper json;
    private final JwtService jwt;
    private final Authenticator authenticator;
    /** 角色 → 权限点：权限校验时用它把**项目角色**的额外权限点并进来 */
    private final RoleAuthorities authorities;
    private final StaticFiles staticFiles;
    private final HookInvoker hooks;
    /** 策略执行器：测试流程规范治理点（BLOCK/WARN + 违规留痕）。 */
    private final PolicyEnforcer policyEnforcer;
    /** 当前工作空间解析：URL 里的项目 / 工作类型 → 请求上下文 */
    private final ProjectResolver projectResolver;
    /** 脚本拿到的数据访问（由同一个连接池构造，全进程一份） */
    private final DataAccess dataAccess;
    /** 领域事件发布口：插件广播领域事件（事件名是插件间的约定） */
    private final EventPublisher events;
    /** 脚本拿到的文件存储（上传的大文件走磁盘）——**按项目解析**：项目配了自有对象存储就走项目，否则全局 */
    private final ScopedFileStores fileStore;
    /** 脚本拿到的缓存（热读的小结果，如权限表） */
    private final CacheStore cacheStore;
    /** SSE 广播中心：流式接口按其建立长连接，并把领域事件转发给在线连接 */
    private final SseHub sseHub;
    /** 访问日志：每个请求一条（失败不落、成功按采样），级别可配 */
    private final AccessLog accessLog;
    /** 跨源访问策略（S-232 P1：前后端分离部署）——预检在管线最前面应答 */
    private final CorsPolicy cors;
    /** 静态资源与页面托管（独立件：静态托管是另一件事，不与请求主线混在一起） */
    private final StaticResourceHandler staticHandler;

    public RequestHandler(Router router, Database database, ObjectMapper json, JwtService jwt,
                          Authenticator authenticator, RoleAuthorities authorities, StaticFiles staticFiles,
                          HookInvoker hooks, PolicyEnforcer policyEnforcer,
                          ProjectResolver projectResolver, ScopedFileStores fileStore,
                          EventPublisher events, CacheStore cacheStore, SseHub sseHub, AccessLog accessLog,
                          CorsPolicy cors) {
        this.router = router;
        this.database = database;
        this.json = json;
        this.jwt = jwt;
        this.authenticator = authenticator;
        this.authorities = authorities;
        this.staticFiles = staticFiles;
        this.hooks = hooks;
        this.policyEnforcer = policyEnforcer;
        this.projectResolver = projectResolver;
        this.fileStore = fileStore;
        this.events = events;
        this.cacheStore = cacheStore;
        this.sseHub = sseHub;
        this.accessLog = accessLog;
        this.cors = cors;
        this.staticHandler = new StaticResourceHandler(staticFiles);
        this.dataAccess = new DataAccess(database);
    }

    /**
     * 双引擎共用的业务管线入口：引擎适配层把原始请求包成 {@link RawHttp}、响应包成
     * {@link HttpResponseSink} 后调进来——本类不再感知容器类型。
     *
     * <p>每个请求先定一个追踪 ID（TID）：沿用入站头或就地生成，写进响应头与 MDC，
     * 出错时随信封回给页面——页面展示可复制的 TID，据此在日志里检索根因。</p>
     */
    public void serve(RawHttp raw, HttpResponseSink sink) {
        String traceId = TraceContext.start();
        sink.putHeader(TraceContext.HEADER, traceId);
        try {
            handleInternal(raw, sink);
        } finally {
            TraceContext.clear();
        }
    }

    private void handleInternal(RawHttp raw, HttpResponseSink sink) {
        long startedAt = System.currentTimeMillis();
        ServerRequest serverRequest;
        try {
            serverRequest = buildServerRequest(raw);
        } catch (ApiException ex) {
            // 请求体不是合法 UTF-8 这类「还没进业务就失败」的情况，也要回 JSON 信封——
            // 否则接口会吐出容器的 HTML 错误页，前端 JSON.parse 直接崩
            writeJson(sink, ex.getHttpStatus(), envelopeOf(ex));
            return;
        }
        // **跨源：预检在管线最前面应答**（S-232 P1）。
        // 预检（OPTIONS）不能进业务管线——路由表里没有这条路径，进管线只会 404，
        // 浏览器于是报「CORS 策略缺失」。实际请求则**继续走**（带上了 CORS 响应头）。
        if (cors != null && cors.handle(serverRequest, sink)) {
            return;
        }
        Map<String, Object> matched = router.match(serverRequest.method, serverRequest.path);

        // 非接口路径：交给静态资源（含 SPA 回退）
        if (matched == null && !serverRequest.path.startsWith("/api/")) {
            staticHandler.serve(serverRequest, sink);
            return;
        }

        ScriptContext context = new ScriptContext(dataAccess, fileStore, cacheStore);
        context.request = serverRequest;
        context.user = resolveUser(serverRequest);
        // 领域事件发布口：插件用它广播事件（如 perf.execution.changed），由订阅它的插件接
        context.events = events;

        Object result = null;
        int status = 200;
        boolean streamed = false;
        try {
            if (matched == null) {
                throw ApiException.notFound("接口不存在：" + serverRequest.method + " " + serverRequest.path);
            }
            serverRequest.pathVars = asStringMap(matched.get("pathVars"));
            // 项目级请求：把 URL 里的项目 / 工作类型解析进上下文（不存在 / 无权访问在此直接报错）
            ProjectResolver.Resolved resolved = projectResolver.resolve(serverRequest.path, context.user);
            if (resolved != null) {
                context.project = resolved.project;
                context.workType = resolved.workType;
                // 项目级对象存储：项目配了自有存储就走项目，否则回落全局；**惰性**解析，不碰文件就不查库
                context.files = fileStore.lazyForProject(longOf(resolved.project.get("id")));
            }
            // 权限在路由层声明、在这里统一校验，脚本里不写权限判断
            authorize(context, matched);
            // 测试流程规范治理：在处理脚本分派之前求值规则，BLOCK 即短路、WARN 放行并留痕
            if (matched.get("permission") != null && serverRequest.path.startsWith("/api/")) {
                String subject = entityFromPath(serverRequest.path);
                String subjectId = context.request.pathVar("id");
                String action = actionOf(serverRequest.method, serverRequest.path, subject);
                if (subject != null && action != null) {
                    policyEnforcer.enforce(context, action, subject + ":" + action, subject, subjectId);
                }
            }
            Object handler = matched.get("handler");
            if (handler instanceof SseHandler streamHandler) {
                // 流式（SSE）接口：建立长连接、把响应交给它——不能再写一次性信封
                if (context.project == null || context.workType == null) {
                    result = context.error(1001, "SSE 必须在「项目 × 工作类型」路径下调用");
                } else {
                    sseHub.open(context, sink, streamHandler);
                    streamed = true;
                }
            } else {
                result = ((ApiHandler) handler).handle(context);
            }
        } catch (ApiException ex) {
            status = ex.getHttpStatus();
            result = envelopeOf(ex);
        } catch (Exception ex) {
            // 未预期异常：连栈一起记（页面上的 TID 凭此在日志里检索到）
            log.warn("处理请求出错：{} {} -> {}", serverRequest.method, serverRequest.path, ex.getMessage(), ex);
            status = 500;
            result = context.error(ErrorCode.INTERNAL, ex.getMessage());
        }
        // 访问日志：每个请求一条（失败一条不落，成功按采样）。页面上的 TID 由后端生成（见 TraceContext），
        // **只有记进日志才能按它检索**，「复制 TID → 检索定位根因」闭环才成立。
        // 判定交给 AccessLog：未认证（1002）是预期噪音跳过；服务端错 WARN，其余失败 INFO；成功按配置采样。
        logAccess(serverRequest, context.user, status, result, System.currentTimeMillis() - startedAt);
        if (!streamed) {
            if (result instanceof com.bb_docs.hermitix.orbit.spi.RawResponse rawResponse) {
                writeRaw(sink, rawResponse);
            } else if (result instanceof com.bb_docs.hermitix.orbit.spi.RawBytes bytes) {
                writeBytes(sink, bytes);
            } else {
                writeJson(sink, status, result);
            }
        }

        // 请求后钩子（如审计留痕）：响应已经写出，钩子失败不影响它。
        // 只对**接口**路径触发：页面与静态资源不是「操作」；健康检查更会被探针刷屏；SSE 长连接也不记。
        if (!streamed && matched != null && serverRequest.path.startsWith("/api/") && hooks.hasAfterRequestHooks()) {
            Object code = result instanceof Map ? ((Map<?, ?>) result).get("code") : null;
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("status", status);
            summary.put("code", code);
            // 成功与否看**信封里的业务码**：登录失败也是 HTTP 200，
            // 只看状态码会把失败一律记成成功——那审计就白记了
            summary.put("success", status < 400 && Integer.valueOf(0).equals(code));
            summary.put("durationMs", System.currentTimeMillis() - startedAt);
            hooks.afterRequest(serverRequest, context.user, summary);
        }
    }

    /**
     * 校验登录态与权限（处理器的调用在 {@link #serve} 里分派：普通 / 流式）。
     *
     * <p>权限在**路由层**声明、在这里统一校验，脚本里不写权限判断——
     * 「哪些接口要什么权限」看清单即可。</p>
     */
    private void authorize(ScriptContext context, Map<String, Object> matched) {
        boolean anonymous = Boolean.TRUE.equals(matched.get("anonymous"));
        String permission = (String) matched.get("permission");
        if (!anonymous && context.user == null) {
            throw ApiException.unauthorized();
        }
        // 有效权限 = 系统角色的权限点 ∪ 当前项目里该项目角色的权限点（非项目请求只有前者）
        java.util.Set<String> projectPermissions = context.project == null
                ? java.util.Set.of()
                : authorities.projectPermissionsOf((String) context.project.get("role"));
        if (permission != null && !Authenticator.hasAuthority(context.user, permission, projectPermissions)) {
            throw ApiException.forbidden("缺少权限点：" + permission);
        }
    }

    /** 从 `Authorization: Bearer <token>` 解出当前用户；无令牌 / 令牌无效返回 null。 */
    private Map<String, Object> resolveUser(ServerRequest request) {
        String header = request.header("Authorization");
        if (header == null || !header.startsWith(BEARER)) {
            return null;
        }
        JWTClaimsSet claims = jwt.verify(header.substring(BEARER.length()).trim());
        if (claims == null) {
            return null;
        }
        try {
            // 带上签发时间：改密码后签发的令牌才有效（见 Authenticator#resolve）
            return authenticator.resolve(Long.parseLong(claims.getSubject()), claims.getIssueTime());
        } catch (Exception ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private ServerRequest buildServerRequest(RawHttp request) {
        ServerRequest serverRequest = new ServerRequest();
        serverRequest.method = request.method();
        serverRequest.path = request.path();
        serverRequest.params = parseQuery(request.query());
        serverRequest.remoteAddress = request.remoteAddress();
        serverRequest.headers.putAll(request.headers());

        // 先取原始字节再分流：multipart 里是**二进制**，一旦当成字符串解码就损坏了
        byte[] rawBody = request.body();
        String contentType = serverRequest.headers.get("content-type");
        if (MultiPartForm.isMultipart(contentType)) {
            MultiPartForm.Form form = MultiPartForm.parse(contentType, rawBody);
            serverRequest.fields = form.fields;
            serverRequest.files = form.files;
        } else if (contentType != null
                && contentType.toLowerCase(Locale.ROOT).contains("application/x-www-form-urlencoded")) {
            // 表单编码体（如 SAML 的 HTTP-POST 回包）——键值同查询串格式，复用 parseQuery 塞进 fields
            serverRequest.fields = parseQuery(decodeUtf8(rawBody));
        } else if (rawBody.length > 0) {
            String body = decodeUtf8(rawBody);
            if (!body.isBlank()) {
                try {
                    // 体可能是对象也可能是**数组**（如菜单配置的全量提交），故按 Object 解析后再分流
                    Object parsed = json.readValue(body, Object.class);
                    if (parsed instanceof Map) {
                        serverRequest.body = (Map<String, Object>) parsed;
                    } else if (parsed instanceof List) {
                        serverRequest.bodyList = (List<Object>) parsed;
                    }
                } catch (Exception ignored) {
                    serverRequest.body = new LinkedHashMap<>();
                }
            }
        }
        return serverRequest;
    }

    /** 严格 UTF-8 解码：非法字节要报 1001，而不是悄悄换成替换字符。 */
    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw ApiException.invalid("请求体不是合法的 UTF-8");
        }
    }

    /** 极简查询串解析（不依赖容器 API）。 */
    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return params;
    }

    /**
     * 记一条访问日志：判据与级别由 {@link AccessLog} 给（看信封里的业务码而非 HTTP 状态——平台把失败
     * 放在 `code != 0`，业务错多为 HTTP 200），正文补上耗时 / 用户 / 来源 / UA。5xx 已在 catch 里连栈记过，
     * 这里是**另一条**（同一请求的对账行），不替代栈。
     */
    private void logAccess(ServerRequest request, Map<String, Object> user, int status, Object result,
                           long durationMs) {
        Object raw = result instanceof Map<?, ?> map ? map.get("code") : null;
        Integer code = raw instanceof Number number ? number.intValue() : null;
        AccessLog.Decision decision = accessLog.decide(status, code);
        if (!decision.log()) {
            return;
        }
        String message = AccessLog.line(request, user, status, code, durationMs);
        switch (decision.level()) {
            case "TRACE" -> log.trace(message);
            case "DEBUG" -> log.debug(message);
            case "WARN" -> log.warn(message);
            case "ERROR" -> log.error(message);
            default -> log.info(message);
        }
    }

    private void writeJson(HttpResponseSink sink, int status, Object result) {
        // 错误信封补上 traceId：失败时页面得以展示可复制的 TID（成功信封不带，保持载荷干净）
        byte[] bytes = json.writeValueAsBytes(withTraceId(result));
        sink.setStatus(status);
        sink.putHeader("Content-Type", "application/json; charset=utf-8");
        sink.write(true, ByteBuffer.wrap(bytes), null, null);
    }

    /** 业务失败（`code != 0`）的信封补一个 `traceId` 字段；其余原样返回。 */
    private static Object withTraceId(Object result) {
        if (!(result instanceof Map<?, ?> map) || Integer.valueOf(0).equals(map.get("code"))) {
            return result;
        }
        String traceId = TraceContext.current();
        if (traceId == null) {
            return result;
        }
        Map<String, Object> enriched = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            enriched.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        enriched.put("traceId", traceId);
        return enriched;
    }

    /** 原样写回（不套信封）：需要返回**任意状态码与正文**的插件接口用，见 `spi.RawResponse`。 */
    private void writeRaw(HttpResponseSink sink, com.bb_docs.hermitix.orbit.spi.RawResponse raw) {
        byte[] bytes = (raw.body() == null ? "" : raw.body()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        sink.setStatus(raw.status());
        // 重定向（302）：额外写 Location 头（SSO 授权 / 回跳用）
        if (raw.location() != null) {
            sink.putHeader("Location", raw.location());
        }
        sink.putHeader("Content-Type",
                raw.contentType() == null ? "text/plain; charset=utf-8" : raw.contentType());
        sink.write(true, ByteBuffer.wrap(bytes), null, null);
    }

    /** 原样写回**二进制**（不套信封）：图片 / 任意格式附件下载用，见 `spi.RawBytes`。 */
    private void writeBytes(HttpResponseSink sink, com.bb_docs.hermitix.orbit.spi.RawBytes raw) {
        sink.setStatus(raw.status());
        sink.putHeader("Content-Type",
                raw.contentType() == null ? "application/octet-stream" : raw.contentType());
        sink.write(true, ByteBuffer.wrap(raw.body() == null ? new byte[0] : raw.body()), null, null);
    }

    /** 异常 → 统一信封。 */
    private static Map<String, Object> envelopeOf(ApiException ex) {
        Map<String, Object> item = envelope(ex.getCode(), ex.getMessage());
        if (ex.getErrorCode() != null) {
            item.put("errorCode", ex.getErrorCode());
        }
        return item;
    }

    private static Map<String, Object> envelope(int code, String message) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("code", code);
        item.put("message", message);
        item.put("data", null);
        return item;
    }

    /** 取数值字段的长整型（拿不到返回 0）。 */
    private static long longOf(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    /** 从路径推断被操作实体：/api/v1/projects/{slug}/{type}/defects/... → "defect"。匹配不到返回 null。 */
    private static String entityFromPath(String path) {
        if (path == null) {
            return null;
        }
        String[] segs = path.split("/");
        for (int i = 0; i < segs.length - 1; i++) {
            if ("defects".equals(segs[i])) {
                return "defect";
            }
        }
        return null;
    }

    /** 由 HTTP 方法 + 路径推断动作：POST→create，PUT/PATCH→update，DELETE→delete。 */
    private static String actionOf(String method, String path, String subject) {
        if (method == null) {
            return null;
        }
        return switch (method) {
            case "POST" -> "create";
            case "PUT", "PATCH" -> "update";
            case "DELETE" -> "delete";
            default -> null;
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> asStringMap(Object value) {
        if (!(value instanceof Map)) {
            return new LinkedHashMap<>();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : ((Map<String, String>) value).entrySet()) {
            // 路径变量按客户端编码过（中文资源名会被 %XX 转义）——这里统一解码，
            // 未编码的 ASCII 串解码是恒等操作，不受影响。
            try {
                out.put(e.getKey(), java.net.URLDecoder.decode(e.getValue(), java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }
}
