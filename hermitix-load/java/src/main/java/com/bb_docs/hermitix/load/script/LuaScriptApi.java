package com.bb_docs.hermitix.load.script;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.HttpRequest;

import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.ThreeArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把引擎能力暴露成 Lua 全局 {@code api} 表（与 Go 版 pkg/lua 的绑定逐个对应）。
 *
 * <p><b>脚本侧形状</b>（与 Go 版 Lua 方言同形，LoadRunner 用户零学习成本）：
 * <pre>
 *   local res = api.http("登录", {method="GET", url=base.."/login"})
 *   api.check("状态码200", res.status == 200)
 *   local tx = api.transaction("下单"); api.transaction_end(tx)
 *   api.send("上报", {payload="..."})
 * </pre>
 *
 * <p><b>设计决策：桥接对象做成"每段一次性"而不是驻留 Globals</b>——
 * Lua 的 Globals 是共享的（load 一次），把含用户状态的 ctx 驻留在里面
 * 会跨用户串状态。每次调用段时把 api/ctx 作为参数传进去（见
 * LuaScript.callSegment），函数作用域内自然隔离。
 */
final class LuaScriptApi {

    private LuaScriptApi() {
    }

    /** 组装一段调用的参数表。 */
    static LuaValue[] bridgeArgs(Context ctx, Api api, int iteration) {
        // 参数顺序:api, ctx, iteration(与 Go 版 Lua 绑定的 action(api, ctx, i) 同形)
        return new LuaValue[]{
                api == null ? LuaValue.NIL : new ApiBridge(api),
                ctx == null ? LuaValue.NIL : new CtxBridge(ctx),
                LuaValue.valueOf(iteration),
        };
    }

    /** Lua 侧 table → Java Map（脚本传 HTTP 请求体/插件报文用）。 */
    static Map<String, Object> tableToMap(LuaValue v) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (v == null || !v.istable()) {
            return out;
        }
        LuaValue k = LuaValue.NIL;
        while (true) {
            var pair = v.next(k);
            k = pair.arg1();
            if (k.isnil()) {
                break;
            }
            LuaValue val = pair.arg(2);
            String key = k.tojstring();
            if (val.isboolean()) {
                out.put(key, val.toboolean());
            } else if (val.isint()) {
                out.put(key, val.toint());
            } else if (val.isnumber()) {
                out.put(key, val.todouble());
            } else if (val.isstring()) {
                out.put(key, val.tojstring());
            } else if (val.istable()) {
                out.put(key, tableToMap(val));
            } else {
                out.put(key, val.tojstring());
            }
        }
        return out;
    }

    /** 引擎 Result → Lua table（脚本侧 res.status / res.body）。 */
    static LuaValue resultToTable(com.bb_docs.hermitix.load.api.Result r) {
        LuaTable t = new LuaTable();
        if (r == null) {
            return t;
        }
        t.set("status", r.statusCode);
        t.set("body", r.body == null ? "" : r.body);
        t.set("ok", LuaValue.valueOf(r.ok()));
        if (r.err != null) {
            // getMessage() 可为 null（传输层异常常见）——luaj 的 set(String,String)
            // 内部 valueOf(null) 会直接 NPE，把本该交给脚本判断的失败结果炸掉。
            // toString() 永不为 null 且含类名，诊断信息只多不少。
            t.set("err", r.err.getMessage() == null ? r.err.toString() : r.err.getMessage());
        }
        if (r.errKind != null) {
            t.set("errKind", r.errKind);
        }
        return t;
    }

    /** {@code api} 表的桥接。 */
    private static final class ApiBridge extends LuaTable {
        ApiBridge(Api api) {
            // api.http(step, reqTable) → Result 表
            set("http", new TwoArgFunction() {
                @Override
                public LuaValue call(LuaValue step, LuaValue req) {
                    HttpRequest r = toHttpRequest(req);
                    return resultToTable(api.http(step.tojstring(), r));
                }
            });
            // api.send(step, payloadTable) → Result 表(插件协议)
            set("send", new TwoArgFunction() {
                @Override
                public LuaValue call(LuaValue step, LuaValue payload) {
                    return resultToTable(api.send(step.tojstring(), tableToMap(payload)));
                }
            });
            // api.transaction(name) → 句柄(不透明值,transaction_end 时还回)
            set("transaction", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue name) {
                    com.bb_docs.hermitix.load.api.Transaction tx = api.transaction(name.tojstring());
                    // 用 userValue 包一层,让 Lua 侧能拿住不透明句柄
                    return new TxHandle(tx);
                }
            });
            // api.transaction_end(tx)
            set("transaction_end", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue tx) {
                    if (tx instanceof TxHandle h) {
                        api.transactionEnd(h.tx);
                    }
                    return LuaValue.NIL;
                }
            });
            // api.check(name, ok [, detail])
            set("check", new ThreeArgFunction() {
                @Override
                public LuaValue call(LuaValue name, LuaValue ok, LuaValue detail) {
                    api.check(name.tojstring(), ok.toboolean(),
                            detail.isnil() ? new String[0] : new String[]{detail.tojstring()});
                    return LuaValue.NIL;
                }
            });
            // api.think(ms)
            set("think", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue ms) {
                    api.think(ms.toint());
                    return LuaValue.NIL;
                }
            });
            // api.log(fmt, ...)
            set("log", new org.luaj.vm2.lib.VarArgFunction() {
                @Override
                public LuaValue invoke(LuaValue[] args) {
                    if (args.length == 0) {
                        return LuaValue.NIL;
                    }
                    Object[] rest = new Object[Math.max(0, args.length - 1)];
                    for (int i = 1; i < args.length; i++) {
                        rest[i - 1] = args[i].tojstring();
                    }
                    api.log(args[0].tojstring(), rest);
                    return LuaValue.NIL;
                }
            });
            // api.rendezvous(n)
            set("rendezvous", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue n) {
                    api.rendezvous(n.toint(), java.time.Duration.ofSeconds(30));
                    return LuaValue.NIL;
                }
            });
            // api.correlation(name, left, src)
            set("correlation", new ThreeArgFunction() {
                @Override
                public LuaValue call(LuaValue name, LuaValue left, LuaValue src) {
                    return LuaValue.valueOf(
                            api.correlation(name.tojstring(), left.tojstring(), src.tojstring()));
                }
            });
        }
    }

    /** Lua table → HttpRequest（method/url/headers/body/timeoutMs）。 */
    private static HttpRequest toHttpRequest(LuaValue v) {
        Map<String, Object> m = tableToMap(v);
        HttpRequest.Builder b = HttpRequest.builder();
        Object method = m.get("method");
        b.method(method == null ? "GET" : String.valueOf(method));
        Object url = m.get("url");
        b.url(url == null ? "" : String.valueOf(url));
        Object body = m.get("body");
        if (body != null) {
            b.body(String.valueOf(body));
        }
        Object timeout = m.get("timeoutMs");
        if (timeout instanceof Number n) {
            b.timeoutMs(n.intValue());
        }
        Object headers = m.get("headers");
        if (headers instanceof Map<?, ?> hm) {
            for (var e : hm.entrySet()) {
                b.header(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
            }
        }
        return b.build();
    }

    /** {@code ctx} 表的桥接。 */
    private static final class CtxBridge extends LuaTable {
        CtxBridge(Context ctx) {
            // ctx.param(name)
            set("param", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue name) {
                    String v = ctx.param(name.tojstring());
                    return v == null ? LuaValue.NIL : LuaValue.valueOf(v);
                }
            });
            // ctx.id() / ctx.iteration()
            set("id", new ZeroArgFunction() {
                @Override
                public LuaValue call() {
                    return LuaValue.valueOf(ctx.id());
                }
            });
            set("iteration", new ZeroArgFunction() {
                @Override
                public LuaValue call() {
                    return LuaValue.valueOf(ctx.iteration());
                }
            });
            // ctx.set(k, v) / ctx.get(k)
            set("set", new TwoArgFunction() {
                @Override
                public LuaValue call(LuaValue k, LuaValue v) {
                    ctx.set(k.tojstring(), v.tojstring());
                    return LuaValue.NIL;
                }
            });
            set("get", new OneArgFunction() {
                @Override
                public LuaValue call(LuaValue k) {
                    Object v = ctx.get(k.tojstring());
                    return v == null ? LuaValue.NIL : LuaValue.valueOf(String.valueOf(v));
                }
            });
        }
    }

    /** 事务句柄的包装（Lua 侧不透明值）。luaj 的 userdata 基类就是 LuaUserdata。 */
    private static final class TxHandle extends org.luaj.vm2.LuaUserdata {
        final com.bb_docs.hermitix.load.api.Transaction tx;

        TxHandle(com.bb_docs.hermitix.load.api.Transaction tx) {
            super(tx);
            this.tx = tx;
        }
    }
}