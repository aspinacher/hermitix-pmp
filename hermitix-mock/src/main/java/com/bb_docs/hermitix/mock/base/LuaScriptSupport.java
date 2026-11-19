package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaClosure;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.lib.jse.JsePlatform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lua 交易脚本支持（M13）：luaj（{@code org.luaj:luaj-jse}，纯 Java 实现、MIT）的
 * **编译/执行/静态校验**封装——与 Groovy 并存，由 transaction.yaml 的
 * {@code scriptType: lua|groovy}（缺省 groovy，**向后兼容**）分派。
 *
 * <p>执行契约与 Groovy 一致：Lua 侧定义
 * {@code function execute(request, response) ... end}（entryMethod 对应函数名，
 * 缺省执行顶层代码）。request/response 以 userdata 注入 globals——Lua 里用
 * {@code request.getQueryParam("x")} / {@code response.setPayloadText("...")} 直接调。
 *
 * <p><b>已知边界</b>（诚实记录）：
 * <ul>
 *   <li>{@code response.json(map)} 需 Java Map——Lua 侧用内置 {@code toMap(table)}
 *       辅助转（globals 每次执行前装载）</li>
 *   <li><b>Lua 侧无死循环拦截**：luaj 运行期无指令数钩子，死循环脚本会占死业务线程
 *       且无法强杀（Groovy 同理，见《平台公共/00》L-4）——加载前的静态校验同样只挡
 *       语法错，挡不住运行期死循环</li>
 *   <li>globals 默认允许 Java 反射（JsePlatform）——挡板脚本按联调可信定位，
 *       **无沙箱**</li>
 * </ul>
 */
public final class LuaScriptSupport {

    /** 编译产物：闭包 + 其编译期 globals（含 toMap 辅助；null 入口路径要用它设 request/response）。 */
    public static final class CompiledLua {
        private final LuaClosure closure;
        private final Globals globals;
        /** 顶层 chunk 懒跑标志（luaj：load 只编译，`function execute = end` 是顶层赋值）。 */
        private final java.util.concurrent.atomic.AtomicBoolean topLevelDone =
            new java.util.concurrent.atomic.AtomicBoolean(false);

        CompiledLua(LuaClosure closure, Globals globals) {
            this.closure = closure;
            this.globals = globals;
        }

        public LuaClosure closure() { return closure; }
        public Globals globals() { return globals; }

        /** 首次 invoke 时跑一次顶层（定义脚本的全局函数）；并发安全（CAS）。 */
        void ensureTopLevelRun() {
            if (topLevelDone.compareAndSet(false, true)) {
                closure.call();
            }
        }
    }

    private static final Logger log = LoggerFactory.getLogger(LuaScriptSupport.class);

    /** 装载进 globals 的辅助：{@code json.encode(table)} → JSON **字符串**（供 {@code api.hjson(...)}）。 */
    private static final String JSON_ENCODE_LUA = """
        json = {}
        function json.encode(t)
          local parts = {}
          for k, v in pairs(t) do
            local kv
            if type(v) == 'table' then
              kv = '"' .. tostring(k) .. '":' .. json.encode(v)
            elseif type(v) == 'number' then
              kv = '"' .. tostring(k) .. '":' .. tostring(v)
            else
              kv = '"' .. tostring(k) .. '":"' .. tostring(v) .. '"'
            end
            table.insert(parts, kv)
          end
          return '{' .. table.concat(parts, ',') .. '}'
        end
        """;

    private LuaScriptSupport() {
    }

    /** toMap 辅助源码（public 供 Transaction 编译路径复用；语义见类注释）。 */
    public static String toMapHelper() {
        return JSON_ENCODE_LUA;
    }

    /**
     * 编译 Lua 脚本为闭包（语法/解析错误即刻抛出——调用方转为「初始化失败」语义）。
     *
     * <p>编译产物（闭包 + 其捕获的 globals）**交易级缓存**；{@code toMap} 辅助一次性
     * 装进该 globals（脚本内 {@code toMap{...}} 即可转 Java Map 给 {@code response.json}）。
     *
     * @param source    Lua 源码
     * @param chunkName 报错用的 chunk 名（组/交易路径）
     */
    public static CompiledLua compile(String source, String chunkName) {
        try {
            Globals globals = newGlobals();
            // 全局函数桥（static 方法 + ThreadLocal 上下文——对象方法查找在 luaj 有墙，见 LuaApi 注释）。
            // **走 `globals.set(裸Java类名)` 路径**：luaj 的 Globals.set 对非 LuaValue 值
            // 会自己套 JavaClass metatable（实测 objects方法查找可用；coerce() 静态入口不行）。
            globals.set("api", CoerceJavaToLua.coerce(new LuaApi()));
            // 脚本工具库（《13》）：扁平全局函数 tools:xxx(...)（Lua 侧不做对象桥，见 LuaApi 注释）
            globals.set("tools", CoerceJavaToLua.coerce(new LuaTools()));
            globals.load(JSON_ENCODE_LUA, "hermitix-json").call();   // json.encode 辅助
            // **env 传 globals 自身**（Globals 就是环境——`get("_ENV")` 是 nil，
            // 传它会让顶层 `function xxx = ...` 赋值到 nil：index expected, got nil）。
            LuaValue chunk = globals.load(new ByteArrayInputStream(
                source.getBytes(StandardCharsets.UTF_8)), chunkName, "t", globals);
            return new CompiledLua(chunk.checkclosure(), globals);
        } catch (LuaError e) {
            throw new IllegalStateException("Lua 脚本语法错误 '" + chunkName + "': " + e.getMessage(), e);
        }
    }

    /**
     * 执行 Lua 交易：调入口函数，request/response 以 **参数**传入（不落 globals）。
     *
     * <p>为什么用参数而非全局变量：luaj 闭包内层函数捕获的是**编译期** _ENV，
     * 运行期改 globals 传导不进去；参数传递无此问题，也不与并发请求共享可变状态
     * （等价 Groovy「每次新实例」的防串号语义）。
     *
     * <p>entryMethod 为 null（脚本顶层代码路径）：退化为在编译期 globals 上设
     * request/response 再跑顶层——**并发下两请求会互相覆盖**（Lua 特有局限，
     * 已记入分册限制表；Groovy 路径不受影响）。
     *
     * @param closure     {@link #compile} 产出的闭包（交易级缓存）
     * @param entryMethod 入口函数名（null = 顶层代码）
     */
    public static void invoke(CompiledLua compiled, String entryMethod,
                              RequestContext request, ResponseContext response) {
        try {
            // 顶层 chunk 懒跑一次（脚本的 `function execute(..)` 等定义落在这里）
            compiled.ensureTopLevelRun();
            if (entryMethod != null) {
                // **入口函数从 globals 取**——脚本的 `function execute(...) end` 定义在
                // 全局环境（_ENV）而非 chunk 闭包自身（luaj 语义：chunk 只负责定义）。
                LuaValue fn = compiled.globals().get(entryMethod);
                if (fn.isnil()) {
                    throw new IllegalStateException(
                        "Lua 脚本未定义入口函数 '" + entryMethod + "'（请定义 function " + entryMethod + "()）");
                }
                LuaApi.bind(request, response);
                try {
                    fn.call();   // **无参调用**——能力经全局函数（hquery/hbody/htext...）取用
                } finally {
                    LuaApi.clear();   // 业务池线程复用：防下个请求读到别人的上下文
                }
            } else {
                LuaApi.bind(request, response);
                try {
                    compiled.closure().call();
                } finally {
                    LuaApi.clear();
                }
            }
        } catch (LuaError e) {
            throw new IllegalStateException("交易执行失败: " + e.getMessage(), e);
        }
    }

    private static Globals newGlobals() {
        Globals g = JsePlatform.standardGlobals();
        g.set("hermitixlog", LuaValue.userdataOf(log));   // 调试用：hermitixlog:info('..')
        return g;
    }

    /** 静态校验入口供 ScriptValidator 复用：编译成功即通过。 */
    public static List<String> syntaxCheck(String source, String chunkName) {
        try {
            compile(source, chunkName);
            return List.of();
        } catch (IllegalStateException e) {
            return List.of(e.getMessage());
        }
    }

    /** 仅供测试/调试：把 LuaTable dump 成字符串（断言用）。 */
    public static String dump(LuaTable t) {
        return t.tojstring();
    }
}
