package com.bb_docs.hermitix.orbit.web;

import java.util.Map;

/**
 * 引擎无关的原始 HTTP 请求视图：Jetty 与 Netty 双引擎共用的「读入面」。
 *
 * <p>{@link RequestHandler} 只从这里取请求要素（方法 / 路径 / 查询串 / 头 / 客户端地址 / 原始体），
 * 不感知容器类型；各引擎提供自己的实现（Jetty 包装 {@code Request}，Netty 包装
 * {@code FullHttpRequest}）。头名约定为**小写**——与 {@link ServerRequest} 的头约定一致。</p>
 *
 * <p>{@link #body()} 是**全量读入**（阻塞语义）：与迁移前 Jetty 的
 * {@code Content.Source.asInputStream(request).readAllBytes()} 行为一致——请求体本就整体进内存
 * （multipart 插件包上传量级为 MB），聚合上限由引擎各自设防（Netty 侧 {@code HttpObjectAggregator}）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public interface RawHttp {

    /** HTTP 方法（GET/POST/…）。 */
    String method();

    /** 请求路径（不含查询串）。 */
    String path();

    /** 查询串（不含 {@code ?}；无则 null）。 */
    String query();

    /** 请求头（键统一小写；重复头取最后一个——与迁移前 Jetty 遍历覆盖的行为一致）。 */
    Map<String, String> headers();

    /** 客户端地址（拿不到返回 null；审计里退化为「未知来源」）。 */
    String remoteAddress();

    /** 原始请求体（全量读入；无体返回空数组）。解析失败抛运行时异常（由管线转 1001 信封）。 */
    byte[] body();
}
