package com.bb_docs.hermitix.load.proto;

/**
 * 引擎侧统一驱动接缝：C ABI DLL（PluginDriver）与 jar 插件（JarPluginDriver）
 * 都实现它，PluginSession / Runner 只认这个面。
 *
 * <p>句柄沿用 C ABI 的 long 语义（0 = 未建立）；响应是 JSON 文本，
 * 形状与 Go 的 proto.Result 一致（step / statusCode / body / err / errKind），
 * 空响应 = 会话断——两种来源共用 PluginSession 的同一套会话语义
 * （断线重连一次、关闭幂等）。
 */
public interface DriverHandle {

    /** 驱动名（注册键，与场景 script.protocol.driver 对应）。 */
    String name();

    /** 来源描述（诊断用，如 "DLL tcp.dll" / "jar hermitix-plugin-echo.jar"）。 */
    String source();

    /** 插件 ABI/SPI 版本（加载时已校验兼容）。 */
    int abiVersion();

    /** 建立会话，返回不透明句柄；失败抛 IllegalStateException。 */
    long open(PluginDriver.SessionConfig cfg);

    /** 执行一次交互，返回响应 JSON 文本。 */
    String doOnce(long handle, String step, Object req);

    /** 关闭会话；必须幂等。 */
    void closeSession(long handle);
}
