package com.bb_docs.hermitix.orbit.spi;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 插件 SPI：**定时任务处理器**。插件在清单的 `scheduledTasks` 段声明
 * `{key, cron, handler}`（`handler` 为实现本接口的类全名），内核的调度器按 `cron`（Quartz 表达式）到点回调。
 *
 * <p>与 {@link HookHandler} / {@link EventHandler} 同形：只收一个 {@link ScriptContext}
 * （`ctx.db` 可用、无请求 / 无用户——定时任务由**系统**触发）。**抛出会被内核吞掉并记警告**，
 * 一个坏任务不能拖垮调度线程。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
@FunctionalInterface
public interface ScheduledTaskHandler {

    /** 执行一次定时任务。 */
    void handle(ScriptContext ctx);
}
