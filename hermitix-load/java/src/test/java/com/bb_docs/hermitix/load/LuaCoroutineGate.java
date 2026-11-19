package com.bb_docs.hermitix.load;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaThread;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

/**
 * 阶段 1 第一道闸门：luaj 3.0.1 的协程能力面。
 *
 * docs/12 §1.3 要求验证三个行为，**任一不成立 Java 迁移方案就不成立**：
 *   1. Lua 协程内 yield，外层 Java 能收到值；
 *   2. 外层恢复后续执行，且 Lua 局部变量状态保留；
 *   3. api.http() 这种"调用→阻塞→返回"的形状在协程内可行。
 *
 * 为什么值得单独一份（而不是散在 demo 里）：本项目栽过
 * "机制验证过、改造没做"（docs/03 §8.2），所以"能演示"不算通过，
 * 必须是可重复执行的断言。
 *
 * 判据取**实际拿到的值**，不取"没报错"：协程退化也能不报错，
 * 只是 yield 值丢了。
 */
public class LuaCoroutineGate {

    static Globals g;
    static int failures;

    public static void main(String[] args) {
        g = JsePlatform.standardGlobals();

        yieldCrossesJavaBoundary();
        localsSurviveAcrossResume();
        blockingCallInsideCoroutine();
        blockingCallAtTopLevel();

        if (failures > 0) {
            System.out.println("\n!!! 闸门未通过：" + failures + " 项失败");
            System.out.println("    docs/12 §1.3：任一行为不成立，Java 迁移方案不成立。");
            System.exit(1);
        }
        System.out.println("\n=== 阶段 1 第一道闸门通过：luaj 协程三项行为全部成立 ===");

        // 必须显式 exit：Luaj 内部起了非守护线程，main 返回后进程不退出，
        // 表现是"测试全绿但命令卡住"。校验脚本容易被这种挂起骗过去
        // （打印都出来了，看起来像成功），所以这里强制结束。
        System.exit(0);
    }

    /** 行为 1：yield 出的值，Java 侧要能拿到。 */
    static void yieldCrossesJavaBoundary() {
        LuaValue body = g.get("load").call(LuaValue.valueOf(
            "return function()\n" +
            "  coroutine.yield('first')\n" +
            "  coroutine.yield('second')\n" +
            "  return 'final'\n" +
            "end\n")).call();
        LuaThread co = new LuaThread(g, body);

        // resume 返回 (ok, yieldValue...) 元组；arg(2) 才是 yield 出去的值。
        Varargs r1 = co.resume(LuaValue.NIL);
        expect("yield#1", "suspended", co.getStatus());
        expect("yield#1 值", "first", r1.arg(2).tojstring());

        Varargs r2 = co.resume(LuaValue.NIL);
        expect("yield#2", "suspended", co.getStatus());
        expect("yield#2 值", "second", r2.arg(2).tojstring());
    }

    /** 行为 2：局部变量跨 resume 保留。 */
    static void localsSurviveAcrossResume() {
        LuaValue body = g.get("load").call(LuaValue.valueOf(
            "local n = 0\n" +
            "return function()\n" +
            "  n = n + 1\n" +
            "  coroutine.yield(n)\n" +
            "  n = n + 1\n" +
            "  return n\n" +
            "end\n")).call();
        LuaThread co = new LuaThread(g, body);

        int first = co.resume(LuaValue.NIL).arg(2).toint();
        int last = co.resume(LuaValue.NIL).arg(2).toint();
        // 1 → 2 说明 n 没被重置；若每轮都回到 1，协程状态就丢了。
        if (first != 1 || last != 2) {
            fail("局部变量跨 resume 保留", String.format("得 %d→%d，应为 1→2", first, last));
        } else {
            System.out.println("  ok 局部变量跨 resume 保留: " + first + " → " + last);
        }
    }

    /**
     * 行为 3：Java 阻塞函数在协程内调用。
     *
     * 这是 hermitix-load 的 api.http 形状：脚本调它 → Java 侧阻塞
     * （发请求）→ 拿 Result 继续。阻塞期间协程挂起，
     * 恢复后 Lua 侧要能拿到返回值。
     */
    static void blockingCallInsideCoroutine() {
        g.set("blocking", new OneArgFunction() {
            public LuaValue call(LuaValue arg) {
                try {
                    Thread.sleep(20); // 模拟网络往返
                } catch (InterruptedException ignored) {
                }
                return LuaValue.valueOf("blocked-" + arg.tojstring());
            }
        });

        LuaValue body = g.get("load").call(LuaValue.valueOf(
            "return function()\n" +
            "  local a = blocking('x')\n" +   // 阻塞调用
            "  coroutine.yield(a .. '-after')\n" +
            "  return 'done'\n" +
            "end\n")).call();
        LuaThread co = new LuaThread(g, body);

        Varargs r = co.resume(LuaValue.NIL);
        expect("阻塞调用后 yield 值", "blocked-x-after", r.arg(2).tojstring());
    }

    /** 行为 3b：同样形状不在协程里也要通（脚本可以不建协程直接调）。 */
    static void blockingCallAtTopLevel() {
        g.set("plain", new ZeroArgFunction() {
            public LuaValue call() {
                try {
                    Thread.sleep(5);
                } catch (InterruptedException ignored) {
                }
                return LuaValue.valueOf("plain-ok");
            }
        });
        LuaValue r = g.get("load").call(LuaValue.valueOf("return plain()")).call();
        expect("顶层阻塞调用", "plain-ok", r.tojstring());
    }

    static void expect(String what, String want, String got) {
        if (!want.equals(got)) {
            fail(what, "期望 [" + want + "]，实得 [" + got + "]");
        } else {
            System.out.println("  ok " + what + ": " + got);
        }
    }

    static void fail(String what, String detail) {
        failures++;
        System.out.println("  FAIL " + what + " — " + detail);
    }
}
