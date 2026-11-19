package com.bb_docs.hermitix.orbit.server;

/**
 * 平台 HTTP 服务句柄：双引擎（Jetty / Netty）共用的生命周期接口。
 *
 * <p>{@link com.bb_docs.hermitix.orbit.HermitixApplication#start} 按配置选引擎，
 * 但返回统一为本接口——测试与应用只依赖「拿到端口、停得下来」这两个事实，
 * 不感知底下跑的是谁（CLAUDE.md 第 7 条：选择做成可切换的）。</p>
 *
 * <p><b>停机语义（硬要求）</b>：{@link #stop()} 返回时监听端口**必须已释放**——
 * Netty 4.2 + JDK25 下异步 close 的时序侥幸不再成立（见 hermitix-mock adr/D6：
 * 「已停止」日志先于套接字真正释放，快速重绑必撞 {@code Address already in use}），
 * 故 Netty 实现内部 {@code close().syncUninterruptibly()} 同步排空。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public interface OrbitServer extends AutoCloseable {

    /** 实际监听端口（配置传 0 由系统分配时最有用）。 */
    int port();

    /** 停止服务并等待端口释放（幂等；二次调用无副作用）。 */
    void stop() throws Exception;

    /** try-with-resources 便利：等同 {@link #stop()}。 */
    @Override
    default void close() throws Exception {
        stop();
    }
}
