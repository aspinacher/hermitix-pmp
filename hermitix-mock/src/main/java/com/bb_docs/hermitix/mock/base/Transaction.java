package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import groovy.lang.GroovyObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 交易：持有路由元数据，脚本实例在首次访问时才经由所属组加载器编译。
 *
 * <p>公共字段（main/entry/cmdId/routeKey/port/codec）由 transaction.yaml 解析而来，
 * 协议子类（HttpTransaction / TcpTransaction）补充各自的路由字段。
 */
public class Transaction {
    private static final Logger log = LoggerFactory.getLogger(Transaction.class);

    private final Group group;
    private final String name;
    private final Path transactionDir;
    private final String mainFile;
    /** 入口方法名，可为 null（null 表示执行脚本 run() 顶层代码）。 */
    private final String entryMethod;
    /** TCP 路由标识（transaction.yaml 的 cmdId 字段），可为 null。 */
    private final Integer cmdId;
    /** 路由键（用于连接级路由），可为 null。 */
    private final String routeKey;
    /** 监听端口（TCP 专用，每组一个端口），可为 null。 */
    private final Integer port;
    /** 编解码器类型（组维度配置，transaction.yaml 的 codec.type），可为 null（协议默认）。 */
    private final String codecType;
    /** 编解码器参数（transaction.yaml 的 codec.config），可为 null。 */
    private final Map<String, Object> codecConfig;
    /** 交易脚本语言（M13）：transaction.yaml 的 scriptType；缺省 groovy（向后兼容）。
     * 非 final：注册期由基类 registerRoute 单点设置（之后只读——5 个协议引擎共用的
     * 统一注入点，比逐个改子类构造器轻且不会漏）。 */
    private volatile String scriptType = "groovy";

    private volatile GroovyObject scriptInstance;
    /** Lua 交易（scriptType=lua）的编译产物缓存（luaj；首次访问编译）。 */
    private volatile LuaScriptSupport.CompiledLua luaCompiled;
    /** 编译产物的**无参构造器缓存**：省去每请求 `getDeclaredConstructor()`（含安全检查与数组扫描）。 */
    private volatile java.lang.reflect.Constructor<?> scriptCtor;
    // 编译失败信息缓存：同一脚本未变更时不再重复编译，直接快速失败
    private volatile String failureMessage;
    private volatile long failedAtMtime;
    /** 交易级故障注入（M05）：registerRoute 解析 {@code fault:} 节；null = 未配置。 */
    private volatile FaultSpec faultSpec;

    public Transaction(Group group, String name, Path transactionDir, String mainFile,
                       String entryMethod, Integer cmdId, String routeKey, Integer port,
                       String codecType, Map<String, Object> codecConfig) {
        this(group, name, transactionDir, mainFile, entryMethod, cmdId, routeKey, port,
            codecType, codecConfig, "groovy");
    }

    /** M13：全参构造（scriptType = groovy|lua）。 */
    public Transaction(Group group, String name, Path transactionDir, String mainFile,
                       String entryMethod, Integer cmdId, String routeKey, Integer port,
                       String codecType, Map<String, Object> codecConfig, String scriptType) {
        this.group = group;
        this.name = name;
        this.transactionDir = transactionDir;
        this.mainFile = mainFile;
        this.entryMethod = entryMethod;
        this.cmdId = cmdId;
        this.routeKey = routeKey;
        this.port = port;
        this.codecType = codecType;
        this.codecConfig = codecConfig;
        this.scriptType = (scriptType == null || scriptType.isBlank()) ? "groovy" : scriptType;
    }

    public String getScriptType() { return scriptType; }

    /** M13：注册期设置脚本语言（仅基类 registerRoute 调；之后只读）。 */
    public void setScriptType(String scriptType) {
        this.scriptType = (scriptType == null || scriptType.isBlank()) ? "groovy" : scriptType;
    }

    public String getGroup() { return group.name; }
    public String getName() { return name; }
    public Integer getCmdId() { return cmdId; }
    public String getRouteKey() { return routeKey; }
    public Integer getPort() { return port; }
    public String getCodecType() { return codecType; }
    public Map<String, Object> getCodecConfig() { return codecConfig; }

    /** 交易级故障注入规格（M05）；null = 未配置。 */
    public FaultSpec getFaultSpec() { return faultSpec; }

    /** 注册时由引擎设置（组重扫重建交易实例，规格随之更新）。 */
    public void setFaultSpec(FaultSpec faultSpec) { this.faultSpec = faultSpec; }
    /** 所属组（仅供子类解析协议路由用）。
     *  <p>要拿组做别的事（如组级在途闸）请用 {@link #groupOrNull()}——它 tolerates null。 */
    protected Group group() { return group; }

    /** 所属组；**可能为 null**（只有测试替身才会传 null，生产路径恒非空）。 */
    public Group groupOrNull() { return group; }

    /** 执行交易（首次调用时编译初始化）。有入口方法则调用之；否则执行脚本顶层代码。 */
    public void execute(RequestContext request, ResponseContext response) {
        invokeEntry(entryMethod, request, response);
    }

    /**
     * 用**新实例**调用指定入口方法（供需要额外阶段的协议复用，如代理的「拦截」）。
     *
     * <p>与 {@link #execute} 同样每次编译缓存 + 每次新实例（并发安全）；入口方法为 null 时
     * 执行脚本顶层代码并注入 request/response 属性。
     */
    protected void invokeEntry(String method, RequestContext request, ResponseContext response) {
        // M04/M01/M08/M14 注入：执行前把组级会话/文件/WS、SSE 广播挂到请求上下文（与脚本语言无关）。
        if (group != null && request instanceof AbstractRequestContext arc) {
            arc.setSession(group.sessions());
            arc.setFiles(group.fileStore());
            arc.setWsBroadcast(group.wsSessions());
            arc.setSseBroadcast(group.sseSessions());
            arc.setTools(group.tools());   // 《13》脚本工具库（组级实例，含缓存/连接池）
        }
        if ("lua".equals(scriptType)) {
            invokeLua(method, request, response);
            return;
        }
        ensureCompiled();   // 首次触发编译（并缓存构造器）
        try {
            // **每次执行都用新实例**：脚本实例被所有请求共享，业务池并发执行时，实例字段 /
            // 未声明变量（Groovy 里 `x = ...` 落到脚本 binding）会互相覆盖 → 交易层数据串号。
            // 类已编译、构造器已缓存，这里只是实例化，开销小。
            GroovyObject instance = (GroovyObject) scriptCtor.newInstance();
            // （M04/M01/M08 注入已在 invokeEntry 入口统一完成——一处覆盖全部协议与两种脚本语言。）
            if (method == null) {
                instance.setProperty("request", request);
                instance.setProperty("response", response);
                ((groovy.lang.Script) instance).run();
            } else {
                instance.invokeMethod(method, new Object[]{request, response});
            }
        } catch (Exception e) {
            throw new IllegalStateException("交易执行失败: " + e.getMessage(), e);
        }
    }

    /** Lua 交易执行（M13）：编译缓存 + LuaScriptSupport.invoke（入口参数传递）。 */
    private void invokeLua(String method, RequestContext request, ResponseContext response) {
        ensureLuaCompiled();
        try {
            LuaScriptSupport.invoke(luaCompiled, method, request, response);
        } catch (Exception e) {
            throw new IllegalStateException("交易执行失败: " + e.getMessage(), e);
        }
    }

    private void ensureLuaCompiled() {
        if (luaCompiled != null) {
            return;
        }
        synchronized (this) {
            if (luaCompiled != null) {
                return;
            }
            Path scriptPath = transactionDir.resolve(mainFile);
            long mtime;
            try {
                mtime = Files.getLastModifiedTime(scriptPath).toMillis();
            } catch (IOException e) {
                throw new IllegalStateException(
                    "无法读取交易 Lua 脚本 '" + group.name + "/" + name + "': " + scriptPath, e);
            }
            if (failureMessage != null && mtime == failedAtMtime) {
                throw new IllegalStateException(failureMessage);
            }
            try {
                String src = Files.readString(scriptPath);
                luaCompiled = LuaScriptSupport.compile(src, group.name + "/" + name + "/" + mainFile);
                failureMessage = null;
                log.info("首次访问编译 Lua 交易脚本: {}/{}", group.name, name);
            } catch (Exception e) {
                failureMessage = "初始化交易 Lua 脚本失败 '" + group.name + "/" + name + "': " + e.getMessage();
                failedAtMtime = mtime;
                throw new IllegalStateException(failureMessage, e);
            }
        }
    }

    /** 双重检查锁：并发首次访问同一交易时仅编译一次。 */
    private GroovyObject ensureCompiled() {
        GroovyObject instance = scriptInstance;
        if (instance == null) {
            synchronized (this) {
                instance = scriptInstance;
                if (instance == null) {
                    doCompile();
                    instance = scriptInstance;
                }
            }
        }
        return instance;
    }

    private void doCompile() {
        Path scriptPath = transactionDir.resolve(mainFile);
        long mtime;
        try {
            mtime = Files.getLastModifiedTime(scriptPath).toMillis();
        } catch (IOException e) {
            throw new IllegalStateException(
                "无法读取交易 Groovy 脚本 '" + group.name + "/" + name + "': " + scriptPath, e);
        }

        // 脚本未变更时复用上次的失败结果，避免每个请求都重复编译
        if (failureMessage != null && mtime == failedAtMtime) {
            throw new IllegalStateException(failureMessage);
        }

        try {
            GroovyObject compiled = group.compile(scriptPath, group.name + "/" + name + "/" + mainFile);
            scriptCtor = compiled.getClass().getDeclaredConstructor();   // 先缓存构造器
            scriptInstance = compiled;                                   // 再发布（读者见非空即已就绪）
            failureMessage = null;
            log.info("首次访问编译交易脚本: {}/{}", group.name, name);
        } catch (Exception e) {
            failureMessage = e.toString();
            failedAtMtime = mtime;
            throw new IllegalStateException(
                "初始化交易 Groovy 脚本失败 '" + group.name + "/" + name + "': " + e.getMessage(), e);
        }
    }
}