package com.bb_docs.hermitix.load.script;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Script;
import com.bb_docs.hermitix.load.scriptrun.ScriptFuncs;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Lua 脚本形态的加载器（luaj 解释执行）。
 *
 * <p>Lua 是 LoadRunner 的原生方言，压测脚本的历史存量最大——支持它意味着
 * LoadRunner 用户可以把旧脚本几乎原样搬进来。与 jar/Groovy 形态共享同一个
 * {@link Script} 契约：三段生命周期语义、指标口径完全一致
 * （否则会出现"Lua 写的事务次数和 jar 写的不一样"）。
 *
 * <p><b>三段约定与 Go 版 Lua 方言一致</b>（docs/02 §3）：
 * {@code function init()} / {@code function action(iteration)} /
 * {@code function end_()} —— {@code end} 是 Lua 关键字，所以收尾段叫
 * {@code end_}（examples/lua/order.lua 同此约定）。
 *
 * <p>ScriptFuncs 适配在 {@link LuaScript}：把 Lua 全局函数压平成
 * "init/action/end 三个可调用对象"，runner 不感知脚本语言。
 */
public final class LuaLoader {

    /** lua 源码路径。 */
    private final Path source;

    public LuaLoader(Path source) {
        this.source = source;
    }

    /**
     * 加载并编译脚本（luaj 的 compile 在 load 时发生——与 Groovy 同一条
     * "启动期预热"纪律：第一轮迭代才编会让首秒 TPS 低一截，
     * 被误读成 SUT 慢）。
     */
    public Script load() {
        if (!Files.isRegularFile(source)) {
            throw new IllegalStateException("Lua 脚本不存在: " + source.toAbsolutePath());
        }
        String code;
        try {
            code = Files.readString(source, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取 Lua 脚本失败: " + source, e);
        }
        Globals globals = JsePlatform.standardGlobals();
        try {
            // load + call:顶层代码执行一遍(定义三段函数)。
            // 编译错误在这里就暴露——带行号,而不是拖到第一轮迭代。
            LuaValue chunk = globals.load(code, source.getFileName().toString());
            if (chunk.isnil()) {
                throw new IllegalStateException(
                        "Lua 脚本编译失败（load 返回 nil）: " + source);
            }
            chunk.call();
        } catch (org.luaj.vm2.LuaError e) {
            throw new IllegalStateException(
                    "Lua 脚本编译/执行失败: " + firstLine(e.getMessage()), e);
        }
        return new LuaScript(globals, source);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl > 0 ? s.substring(0, nl) : s;
    }

    /**
     * Lua 脚本与 {@link Script} 契约的适配。
     *
     * <p>每个虚拟用户一份实例（会话状态按用户隔离——与 jar/Groovy 相同），
     * 但 Lua 的全局函数定义是共享的（load 一次），调用时才进用户上下文。
     */
    public static final class LuaScript implements Script {

        private final Globals globals;
        private final Path source;

        LuaScript(Globals globals, Path source) {
            this.globals = globals;
            this.source = source;
        }

        @Override
        public void init(Context ctx, Api api) {
            callSegment("init", ctx, api, 0);
        }

        @Override
        public void action(Context ctx, Api api, int iteration) {
            callSegment("action", ctx, api, iteration);
        }

        @Override
        public void end(Context ctx, Api api) {
            callSegment("end_", ctx, api, 0);
        }

        /**
         * 调用一段。未定义的段是**空操作**（LoadRunner 允许只写 action；
         * 但 init 缺失仍会被 runner 记为成功——与 Go 侧同语义）。
         */
        private void callSegment(String name, Context ctx, Api api, int iteration) {
            LuaValue fn = globals.get(name);
            if (fn == null || fn.isnil() || !fn.isfunction()) {
                return;
            }
            // 桥接参数:ctx/api 打成轻量代理,让 Lua 侧能调 api.http(...)
            // 等——桥接实现见 LuaScriptApi(下一块)。
            LuaValue[] args = LuaScriptApi.bridgeArgs(ctx, api, iteration);
            fn.invoke(LuaValue.varargsOf(args));
        }

        public Path source() {
            return source;
        }
    }
}