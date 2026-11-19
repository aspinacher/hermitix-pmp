package com.bb_docs.hermitix.orbit.data;

/**
 * **可在运行期重载**的后端（缓存 / 文件存储）：配置页改了后端开关或地址后，调用方触发
 * {@link #reload()} 就地重建内部实现，**不必重启应用**。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public interface Reloadable {

    /** 按最新配置重建内部实现（旧的连接池等资源应被关闭）。 */
    void reload();
}
