package com.bb_docs.hermitix.load.api;

import java.time.Duration;
import java.util.Map;

/**
 * 脚本可见的全部能力。与 Go 版 {@code pkg/api.Api} 一一对应。
 *
 * <b>刻意保持窄接口</b>：脚本能做的事就是"发请求、打事务、做断言、
 * 关联、取参数、思考、集合点、打日志"。不能读文件、不能起线程、
 * 不能访问引擎内部状态——这些由沙箱与接口边界共同保证。
 *
 * 与 Go 版的关键差异要如实说明：Go 侧 api.Api 的具体实现在
 * {@code pkg/scriptrt.API}，它同时是会话与指标写入点；Java 侧拆成
 * {@code Api}（能力）与实现类（内部），因为 Java 没有 Go 那种
 * "一个结构体既是接口实现又是状态载体"的便利。
 *
 * 全部方法<b>阻塞</b>：调用 {@link #http} 会阻塞当前线程直到请求完成。
 * 这与 Go 版一致（docs/12 §3.2 记的 Rust 必须改 async，Java 不必）。
 */
public interface Api {

    /** 执行一次 HTTP 请求并把结果记入指标。 */
    Result http(String step, HttpRequest req);

    /**
     * 执行一次自定义报文交互（TCP/WebSocket/私有协议）。
     *
     * 与 {@link #http} 的差别只在报文类型：http 固定 HttpRequest，
     * 这个由驱动自己解释。
     */
    Result send(String step, Object msg);

    /** 开始一段事务计时。返回值必须原样交给 {@link #transactionEnd}。 */
    Transaction transaction(String name);

    /**
     * 结束一段事务。
     *
     * 语义：事务耗时只含"发请求到响应回来"这段，不含引擎自身的组装开销
     * （那单独记作 composeMs）。混入会让 RT 里出现引擎自身的时间，
     * 压测数据失真。
     */
    void transactionEnd(Transaction tx);

    /**
     * 检查点（断言）。<b>失败不计入 error 率</b>。
     *
     * 这与 LoadRunner 语义一致：check 失败不代表请求失败，
     * 混在一起会让"错误率"失去诊断意义。Go 版见
     * {@code pkg/api/api.go:35} 的注释。
     */
    void check(String name, boolean ok, String... detail);

    /**
     * 从一段文本里按边界规则提取值（关联）。
     *
     * @param name 变量名，后续步骤用 {@code ${name}} 引用
     * @param left 左边界，规则里写 {@code "</left>"}
     * @param src  源文本（通常是上次响应体）
     */
    String correlation(String name, String left, String src);

    /** 思考时间：模拟用户操作间隙。阻塞当前线程。 */
    void think(int ms);

    /**
     * 集合点：等齐 expected 个用户再一起放行。
     *
     * @param expected 期望会齐的人数；0 表示按场景并发数
     */
    void rendezvous(int expected, Duration timeout);

    /**
     * 打一行脚本日志。<b>默认丢弃</b>。
     *
     * 理由（Go 版实测踩过）：不采样地往 stdout 打印，一个 1500 次循环
     * × 50 用户的脚本能写出 8.5GB 日志，撑爆磁盘。
     * 装配了日志 hook 才会放行，且每用户只放行前几条。
     */
    void log(String format, Object... args);
}
