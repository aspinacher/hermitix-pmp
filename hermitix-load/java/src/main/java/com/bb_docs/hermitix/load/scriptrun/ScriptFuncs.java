package com.bb_docs.hermitix.load.scriptrun;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Script;

/**
 * 把一个 {@link Script} 适配成"可直接调用的三个函数"。
 *
 * <b>为什么要有这一层</b>：runner（虚拟用户循环）不关心脚本从哪来——
 * jar、Groovy、还是以后第三种形态。它只要"init/action/end 三个可调
 * 用的东西"。这一层就是把具体形态压平成那个共同形状，
 * 与 Go 版 {@code pkg/scriptrun.ScriptFuncs} 是同一个作用。
 *
 * 顺带把"三段各自的失败语义"固定在这里，不让每个形态各写一遍：
 * <ul>
 *   <li>init 失败 → 该用户判 init_failed，不进迭代</li>
 *   <li>action 失败 → 本轮失败，压测继续（看的是失败率）</li>
 *   <li>end 失败 → 只记录，不影响已产生的指标</li>
 * </ul>
 */
public final class ScriptFuncs {

    private final Script script;

    private ScriptFuncs(Script script) {
        this.script = script;
    }

    public static ScriptFuncs of(Script script) {
        if (script == null) {
            throw new NullPointerException("script");
        }
        return new ScriptFuncs(script);
    }

    /** init 段。未实现时是空操作（LoadRunner 也允许只写 action）。 */
    public void runInit(Context ctx, Api api) {
        // 不再包一层错误文案：调用方（runner）知道该记成 init_failed，
        // 在这里包成"vuser_init 失败"只会让同一个信息出现两次。
        script.init(ctx, api);
    }

    /** action 段，每轮迭代一次。 */
    public void runAction(Context ctx, Api api, int iteration) {
        script.action(ctx, api, iteration);
    }

    /**
     * end 段。
     *
     * 刻意不让它抛：end 失败就中断收尾，会导致部分虚拟用户的 end
     * 根本没跑，报表出现无法解释的缺口。所以实现要求 runner 自己
     * try 住（这里只提供调用点，兜底见 {@link #runEndSafely}）。
     */
    public void runEnd(Context ctx, Api api) {
        script.end(ctx, api);
    }

    /**
     * end 段的安全调用版：吞掉异常并返回它，让调用方记日志。
     *
     * 返回而不是丢弃：end 失败往往正是压测最后阶段的问题
     * （连接没关干净、上报超时），静默丢弃会让这类问题彻底消失。
     */
    public Throwable runEndSafely(Context ctx, Api api) {
        try {
            script.end(ctx, api);
            return null;
        } catch (Throwable t) {
            return t;
        }
    }
}
