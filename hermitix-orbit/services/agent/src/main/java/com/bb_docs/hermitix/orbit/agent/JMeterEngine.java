package com.bb_docs.hermitix.orbit.agent;

import java.util.function.Consumer;

/**
 * 压测**执行引擎**的抽象：对上层（{@link ExecutionFlow}）而言，「跑一次压测」是同一件事，
 * 底下两种实现只是「怎么跑」不同：
 *
 * <ul>
 *   <li>{@link JMeterRunner}——**内嵌**：把 JMeter 引擎跑在 agent 自己的 JVM 里（V1 的形态，
 *       JMeter 版本固定为 agent 打包的那个）；</li>
 *   <li>{@link ExternalJMeterRunner}——**外部进程**：起一个 `java -jar ApacheJMeter.jar` 子进程，
 *       用**可配置的 JDK 与 JMeter 安装**（`jmcmd.bat` 那套：JAVA_HOME + JMETER_HOME），
 *       于是能**更换 JMeter 版本与 JDK 版本**而不用重打 agent。</li>
 * </ul>
 *
 * <p>两种实现都通过 {@link JMeterRunner#CURRENT} 暴露停止句柄——心跳线程发现平台把执行置为 STOPPED 时
 * 调它的 `stop()`（内嵌=引擎停止；外部=杀子进程），语义一致。</p>
 */
interface JMeterEngine {

    /**
     * 跑一次任务。
     *
     * @param task               任务材料（脚本 + 参数 + 压力参数 + 环境变量 + 域名绑定 + 结果输出）
     * @param onProgress         进度回调（可为 null）
     * @param progressIntervalMs 进度回调间隔（毫秒；<=0 表示不回调）
     * @return 聚合后的结果
     * @throws Exception 引擎失败 / 脚本非法（调用方按 FAILED 回传，不抛出进程）
     */
    JMeterRunner.Result run(JMeterRunner.Task task, Consumer<JMeterRunner.Progress> onProgress,
                            long progressIntervalMs) throws Exception;
}
