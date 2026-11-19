package com.bb_docs.hermitix.seed.service.exec;

/**
 * 任务执行器（见 docs/30 §1）：把一个 {@link Task} 跑成产物，回报 {@link TaskResult}。
 *
 * <p>控制节点只依赖这个接口，不关心背后是本进程（{@link LocalExecutor}）、
 * 另一台机器（HTTP），还是别的。**换实现不改派发逻辑**，这是本次拆缝的目的。
 *
 * <p>契约：
 * <ul>
 *   <li>产物必须落在 {@link Task#target()}，且只写这个路径；</li>
 *   <li>只在 {@code [rowStart, rowEnd)} 内生成，行号语义与串行完全一致；</li>
 *   <li>不得改种子与参数——同一 task 何时何地跑，产物都应逐字节相同；</li>
 *   <li>失败时返回带原因的 {@link TaskResult}（不要静默返回 ok）。</li>
 * </ul>
 */
public interface Executor {

    /** 执行一个任务。实现方不得缓存 task 之间的状态（每个 task 都是独立的）。 */
    TaskResult execute(Task task);
}
