package com.bb_docs.hermitix.orbit.data;

/**
 * 插件**文件存储**：给脚本提供「保存 / 读取 / 删除」上传文件的能力。
 *
 * <p>两种后端，插件脚本无感切换：</p>
 * <ul>
 *   <li>{@link LocalFileStore}：落本机磁盘（默认，零依赖）；</li>
 *   <li>{@link S3FileStore}：落 S3 兼容对象存储（RustFS / MinIO / 云厂商 S3），
 *       **多实例部署时共享文件**用。</li>
 * </ul>
 *
 * <p>由 `FILE_STORE=local|s3` 选择（见 {@link FileStores}）。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public interface FileStore {

    /**
     * 保存文件。
     *
     * @param namespace 逻辑目录，如 `perf/12`（会自动净化）
     * @param filename  原始文件名（只用于后缀与可读性）
     * @param content   文件字节
     * @return **存储键**（写进库，之后按它读取 / 删除）
     */
    String save(String namespace, String filename, byte[] content);

    /** 读取文件字节；不存在抛 1004。 */
    byte[] read(String key);

    /** 删除文件（不存在则忽略）。 */
    void delete(String key);

    /**
     * 生成一个**预签名下载 URL**（直连对象存储，绕过平台中转）——供执行机等**直接拉取大文件**用
     * （见压测执行机设计「大文件直取」）：省掉 Base64 信封的膨胀与平台内存中转。
     *
     * <p>后端不支持直连下载时返回 {@code null}（如本地磁盘——没有可对外直连的存储端点），
     * 调用方据此**回落**到 {@link #read}。</p>
     *
     * @param key        存储键
     * @param ttlSeconds 有效期（秒）
     * @return 预签名 URL；后端不支持则 {@code null}
     */
    default String presignGet(String key, long ttlSeconds) {
        return null;
    }

    /** 后端名字（`local` / `s3`），便于日志与排查。 */
    String backend();

    /**
     * **凭据 / 连通性自检**（S-170）：用真实配置打一次轻量请求，判断这个后端现在到底能不能用。
     *
     * <p>为什么需要它：把 `storage.s3.*` 写成平台登录名这类错误，只在**首次真读写**时才炸——
     * 而那常常是用户上传第一个文件的那一刻。{@code SwitchableFileStore.reload()} 靠它在
     * **切换的那一刻**就给出结论，而不是让错误凭据静默生效。</p>
     *
     * <p>返回 {@code null} 表示通过；返回非 null 表示不通过，**字符串即原因**（带键名与去处）。
     * 默认实现回 {@code null}——本地磁盘这类无需凭据的后端**没有可失败的探活**，
     * 强制实现反而逼每个新后端都写一个空方法。</p>
     *
     * @return 通过返回 {@code null}；不通过返回**可读的原因**
     */
    default String probe() {
        return null;
    }
}
