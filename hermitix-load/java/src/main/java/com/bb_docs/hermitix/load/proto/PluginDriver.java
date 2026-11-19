package com.bb_docs.hermitix.load.proto;

import com.bb_docs.hermitix.load.json.Json;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件 DLL 的加载与调用（C ABI，用 JDK 的 FFM API）。
 *
 * <p><b>契约与 Go 侧 {@code pkg/proto} 逐字一致</b>：同样的六个导出函数、
 * 同样的 ABI 版本号 1、同样的 JSON 形状（配置用小写键、请求是
 * {@code {"step":...,"req":...}}）。所以 Go 侧 {@code protocols/*.c}
 * 编出来的 DLL，Java 侧<b>原样就能用</b>——协议插件只需一份实现。
 *
 * <p>为什么选 FFM 而不是 JNI/JNA：
 * <ul>
 *   <li>JNI 要写 C 胶水 + 一套头文件，而 ABI 只有 6 个函数；</li>
 *   <li>JNA 是第三方库，thirdparty 里没有（项目纪律：不随意新增依赖）；</li>
 *   <li>FFM 是 JDK 22+ 标准 API，GraalVM 25 直接可用。</li>
 * </ul>
 *
 * <p><b>运行前提</b>：FFM 的 native access 默认是拒绝的，启动要加
 * {@code --enable-native-access=ALL-UNNAMED}（见 {@link #NATIVE_ACCESS_FLAG}）。
 * 没加时的失败信息会指向这里，而不是一个看不懂的 IllegalCallerException。
 *
 * <p><b>内存纪律</b>（与 Go 侧同一条生死线）：插件用它的 CRT 分配返回串，
 * 宿主必须调插件导出的 {@code hermitix_driver_free} 归还。用本进程的
 * free 去还，两侧 CRT 不同会直接崩或静默堆损坏。
 */
public final class PluginDriver implements DriverHandle {

    /** ABI 版本：与 Go 的 {@code PluginABIVersion} 一致。对不上就拒绝加载。 */
    public static final int ABI_VERSION = 1;

    /** 启动参数：允许 FFM 访问本进程外的 native 代码。 */
    public static final String NATIVE_ACCESS_FLAG = "--enable-native-access=ALL-UNNAMED";

    private static final String FN_ABI = "hermitix_driver_abi_version";
    private static final String FN_NAME = "hermitix_driver_name";
    private static final String FN_OPEN = "hermitix_driver_open";
    private static final String FN_DO = "hermitix_driver_do";
    private static final String FN_CLOSE = "hermitix_driver_close";
    private static final String FN_FREE = "hermitix_driver_free";

    private final Path dllPath;
    /** 让 DLL 常驻的 Arena：关闭它等于卸载 DLL，运行时绝不能关。 */
    private final Arena arena;
    private final SymbolLookup lookup;

    private final java.lang.invoke.MethodHandle hAbi;
    private final java.lang.invoke.MethodHandle hName;
    private final java.lang.invoke.MethodHandle hOpen;
    private final java.lang.invoke.MethodHandle hDo;
    private final java.lang.invoke.MethodHandle hClose;
    private final java.lang.invoke.MethodHandle hFree;

    private final String driverName;

    private PluginDriver(Path dllPath) {
        this.dllPath = dllPath;
        try {
            // 全局 Arena:插件 DLL 的句柄在整个进程生命周期内都要有效。
            // 运行时关掉它 = 卸载正在执行的代码,那是瞬间崩。
            this.arena = Arena.ofAuto();
            this.lookup = SymbolLookup.libraryLookup(dllPath, arena);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "加载插件 " + dllPath + " 失败: " + e.getMessage()
                            + "。若报 native access,启动时加 " + NATIVE_ACCESS_FLAG, e);
        }

        this.hAbi = resolve(FN_ABI, FunctionDescriptor.of(ValueLayout.JAVA_INT));
        this.hName = resolve(FN_NAME, FunctionDescriptor.of(ValueLayout.ADDRESS));
        this.hOpen = resolve(FN_OPEN, FunctionDescriptor.of(
                ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        this.hDo = resolve(FN_DO, FunctionDescriptor.of(
                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        this.hClose = resolve(FN_CLOSE, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        // free 是可选导出:没有它也能跑,只是每响应漏一点内存(插件的 bug)。
        this.hFree = tryResolve(FN_FREE, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        int abi = abiVersion();
        if (abi != ABI_VERSION) {
            throw new IllegalStateException(String.format(
                    "插件 %s 的 ABI 版本 %d 与宿主 %d 不兼容（请升级插件）",
                    dllPath.getFileName(), abi, ABI_VERSION));
        }
        this.driverName = readCString(callNoArg(hName)).trim();
        if (driverName.isEmpty()) {
            throw new IllegalStateException("插件 " + dllPath + " 返回空名字");
        }
    }

    /**
     * 加载并校验一个插件 DLL。
     *
     * <p><b>校验顺序有讲究</b>：先查 ABI 版本，再读名字。顺序反了的话，
     * 一个 ABI 不兼容的旧插件可能先把名字占掉，把正确插件挡在外面
     * （Go 侧 loadOne 的同一条注释）。
     */
    public static PluginDriver load(Path dllPath) {
        return new PluginDriver(dllPath);
    }

    public Path dllPath() {
        return dllPath;
    }

    /** 插件声明的驱动名（如 "winsock" / "udp_endpoint"）。 */
    public String name() {
        return driverName;
    }

    /** 来源描述（诊断用，统一接缝 DriverHandle 要求）。 */
    @Override
    public String source() {
        return "DLL " + dllPath.getFileName();
    }

    public int abiVersion() {
        try {
            return (int) hAbi.invoke();
        } catch (Throwable e) {
            throw new IllegalStateException("调 " + FN_ABI + " 失败: " + e, e);
        }
    }

    /**
     * 建立会话：递配置，拿不透明句柄。
     *
     * <p>句柄只在插件侧有意义，Java 侧不当结构体解释，Close 时原样还回。
     */
    public long open(SessionConfig cfg) {
        MemorySegment arg = cString(cfgJson(cfg));
        try {
            MemorySegment h = (MemorySegment) hOpen.invoke(arg);
            if (h == null || h.address() == 0) {
                throw new IllegalStateException(String.format(
                        "插件 %s 建立会话失败（Open 返回空句柄）", driverName));
            }
            return h.address();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("调 " + FN_OPEN + " 失败: " + e, e);
        }
    }

    /**
     * 发一次请求。
     *
     * <p>请求形状与 Go 侧一致：{@code {"step":...,"req":...}}——req 是脚本
     * 传过来的对象（Map）。这条形状错了插件就取不到 payload，而现象是
     * "请求发出去了但响应是空的"（Go 侧栽过，见 docs/22 的坑列表）。
     */
    public String doOnce(long handle, String step, Object req) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("step", step);
        envelope.put("req", req);
        MemorySegment arg = cString(Json.write(envelope));
        MemorySegment h = MemorySegment.ofAddress(handle);
        try {
            MemorySegment r = (MemorySegment) hDo.invoke(h, arg);
            return readAndFree(r);
        } catch (Throwable e) {
            throw new IllegalStateException("调 " + FN_DO + " 失败: " + e, e);
        }
    }

    /** 关闭会话。必须可重复调用（收尾路径可能调两次）。 */
    public void closeSession(long handle) {
        if (handle == 0) {
            return;
        }
        try {
            hClose.invoke(MemorySegment.ofAddress(handle));
        } catch (Throwable e) {
            throw new IllegalStateException("调 " + FN_CLOSE + " 失败: " + e, e);
        }
    }

    /**
     * 读出插件返回的字符串并<b>用插件自己的 free 归还</b>。
     *
     * <p>这是 C ABI 的生死线：插件用它的 CRT 分配，宿主用本进程 free 去还
     * 会直接崩（或更糟——静默堆损坏）。free 没导出就不归还：漏内存比崩好。
     */
    private String readAndFree(MemorySegment r) {
        if (r == null || r.address() == 0) {
            return "";
        }
        try {
            String s = readCString(r);
            if (hFree != null) {
                hFree.invoke(r);
            }
            return s;
        } catch (Throwable e) {
            throw new IllegalStateException("读插件响应失败: " + e, e);
        }
    }

    // ---- 平台细节 ----

    private java.lang.invoke.MethodHandle resolve(String fn, FunctionDescriptor d) {
        java.lang.invoke.MethodHandle h = tryResolve(fn, d);
        if (h == null) {
            throw new IllegalStateException(
                    "插件 " + dllPath.getFileName() + " 缺导出 " + fn + "（不是 hermitix-load 插件？）");
        }
        return h;
    }

    private java.lang.invoke.MethodHandle tryResolve(String fn, FunctionDescriptor d) {
        return lookup.find(fn).map(a ->
                Linker.nativeLinker().downcallHandle(a, d)).orElse(null);
    }

    private MemorySegment callNoArg(java.lang.invoke.MethodHandle h) {
        try {
            return (MemorySegment) h.invoke();
        } catch (Throwable e) {
            throw new IllegalStateException("native 调用失败: " + e, e);
        }
    }

    private MemorySegment cString(String s) {
        if (s == null || s.isEmpty()) {
            throw new IllegalStateException("待传递的字符串为空");
        }
        // 在全局 arena 里分配:FFM 的 native 内存不受 Java GC 管,
        // 但 DLL 常驻 arena 会随进程退出统一回收,短字符串不值得单独回收。
        return arena.allocateFrom(s);
    }

    /**
     * 读一个 C 的 char*（读到 NUL 为止）。
     *
     * <p>用 {@code reinterpret} 而不是 {@code getUtf8String(0)} 直接调：
     * 回调返回的地址段 byteSize 是 0，直接读会越界。reinterpret 到
     * "够大"再读，遇到 NUL 自然停。
     */
    private static String readCString(MemorySegment seg) {
        // 这个 GraalVM 25 上没有 getUtf8String —— 只有 getString(long)
        // 与 getString(long, Charset)(实测探针确认,不是猜的):
        // 先 reinterpret 到"够大"再按 UTF-8 读到 NUL 为止。
        MemorySegment wide = seg.reinterpret(Long.MAX_VALUE);
        return wide.getString(0, java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * 配置 JSON。键与 Go 的 {@code cfgFrom} 逐字一致（小写开头）：
     * endpoint / headers / timeoutMs / options / deps。
     *
     * <p>Deps 只带非下划线开头的键——引擎内部对象过不了 C 边界
     * （Go 侧同样跳过 {@code _} 前缀的键）。
     */
    private static String cfgJson(SessionConfig cfg) {
        Map<String, Object> deps = new LinkedHashMap<>();
        if (cfg.deps != null) {
            for (var e : cfg.deps.entrySet()) {
                if (!e.getKey().startsWith("_")) {
                    deps.put(e.getKey(), e.getValue());
                }
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("endpoint", cfg.endpoint);
        m.put("headers", cfg.headers == null ? new LinkedHashMap<>() : cfg.headers);
        m.put("timeoutMs", cfg.timeoutMs);
        m.put("options", cfg.options == null ? new LinkedHashMap<>() : cfg.options);
        m.put("deps", deps);
        return Json.write(m);
    }

    /**
     * 建立会话所需的参数。与 Go 的 {@code proto.SessionConfig} 对应。
     *
     * <p>用 Map 而非强类型：不同协议的自定义参数完全不同（子协议、编码、
     * 压缩…），每加一个选项就改公共结构会让所有协议跟着重构。
     */
    public static final class SessionConfig {
        public String endpoint;
        public Map<String, String> headers = new LinkedHashMap<>();
        public int timeoutMs;
        public Map<String, String> options = new LinkedHashMap<>();
        public Map<String, Object> deps = new LinkedHashMap<>();

        public static SessionConfig of(String endpoint, int timeoutMs,
                                       Map<String, String> options) {
            SessionConfig c = new SessionConfig();
            c.endpoint = endpoint;
            c.timeoutMs = timeoutMs;
            if (options != null) {
                c.options.putAll(options);
            }
            return c;
        }
    }
}