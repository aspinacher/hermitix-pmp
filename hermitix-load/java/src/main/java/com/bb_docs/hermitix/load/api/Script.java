package com.bb_docs.hermitix.load.api;

/**
 * 压测脚本的三段入口。Java 版两种脚本形态（jar 包、Groovy）都实现它——
 * 契约只此一份，否则会出现"Groovy 写的和 jar 打包的行为不一样"。
 *
 * 语义与 LoadRunner 严格对齐，也与 Go 版 {@code pkg/script.Script} 一致：
 *
 * <ul>
 *   <li>{@code init}   每个虚拟用户启动前一次；失败则该用户判 init_failed，不进迭代</li>
 *   <li>{@code action} 每轮迭代一次，是压测主体</li>
 *   <li>{@code end}    每个虚拟用户结束后一次，无论 action 成败</li>
 * </ul>
 *
 * <b>每个虚拟用户一个实例。</b>字段用来存跨迭代的状态（如 init 拿到的
 * token）。共享一个实例会让多个用户读到彼此的 token，压测数据全脏——
 * 这与 Go 版 {@code examples/go/demo/demo.go} 的注释是同一条理由。
 */
public interface Script {

    /** 每个虚拟用户启动前执行一次。默认空实现——LoadRunner 也允许只写 action。 */
    default void init(Context ctx, Api api) {}

    /**
     * 每轮迭代执行一次。压测主体。
     *
     * @param iteration 从 1 开始。脚本用它做数据分片（第 i 轮取第 i 行参数），
     *                  所以<b>必须从 1 开始</b>：从 0 开始会让第一轮拿到
     *                  "第 0 行"，而那不是人预期的东西。
     */
    void action(Context ctx, Api api, int iteration);

    /** 每个虚拟用户结束后执行一次。失败只记录，不影响已产生的指标。 */
    default void end(Context ctx, Api api) {}

    /**
     * 可选的脚本名。jar 形态靠它做入口发现（见 docs/21 §3.2）。
     *
     * 返回空串表示"让加载器自己找"——多数脚本不需要管这件事。
     */
    default String name() {
        return "";
    }
}
