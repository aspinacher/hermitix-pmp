package com.bb_docs.hermitix.load.throttle;

/**
 * 流控器接口。与 Go 版 {@code internal/throttle.Limiter} 对应。
 *
 * <p>三种模式的语义见 docs/03 §4：
 * open（不限速）/ fixed（令牌桶精确控 TPS）/ closed（固定并发用户数）。
 */
public sealed interface Limiter permits Closed, Fixed, Open {

    /** 阻塞直到可以放行一个请求。 */
    void acquire();

    /** 拿得到就放行，拿不到返回 false（不阻塞）。 */
    boolean tryAcquire();

    /**
     * 停止流控器（释放它占的资源）。
     *
     * <p>密封契约（§3）：实现只有 Closed/Fixed/Open 三件（引擎内置三模式），
     * switch 模式匹配可穷尽；脚本/插件不得自行实现 Limiter。
     */
    void stop();

    /**
     * 运行中调整目标 TPS。
     *
     * <p>只在 fixed 模式有意义：open 与 closed 调它是空操作。
     */
    void adjustTPS(int tps);

    /**
     * 当前生效的目标 TPS。
     *
     * <p>不适用该模式的返回 0（closed/open）。
     */
    int currentTPS();
}
