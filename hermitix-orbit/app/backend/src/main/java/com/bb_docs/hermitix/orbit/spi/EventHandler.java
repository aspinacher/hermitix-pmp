package com.bb_docs.hermitix.orbit.spi;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 领域事件处理器：插件在清单里声明「关心哪个事件名」，宿主在事件发生时回调它。
 *
 * <p>事件名与载荷都放在 {@link ScriptContext} 上：`ctx.event`（事件名）与 `ctx.payload`（载荷），
 * `ctx.db` 照常可用——所以监听方可以**跨插件动作**（比如看板按压测执行结果移动卡片），
 * 而**发布方不必知道谁在听**。</p>
 *
 * <p>事件名是**插件之间的字符串约定**（如 `perf.execution.changed`），内核只做投递、不解释语义。
 * 没人订阅时发布什么也不会发生——这正是「插件未启用 → 联动自然失效」的实现方式。</p>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
@FunctionalInterface
public interface EventHandler {

    /** 处理一次事件；**抛出会被宿主吞掉并记警告**（一个坏监听方不能拖垮发布方）。 */
    void handle(ScriptContext ctx);
}
