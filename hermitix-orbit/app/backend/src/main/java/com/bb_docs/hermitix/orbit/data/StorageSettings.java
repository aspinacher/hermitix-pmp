package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;

import java.util.Locale;

/**
 * 对象存储的**有效设置**（不可变）：把「后端选择 + S3 连接参数 + 本地目录」从 {@link PlatformConfig}
 * 里抽出来，便于**按项目**构造一套独立设置——不必去改共享的 {@code PlatformConfig}（并发下会互相污染）。
 *
 * <p>两个来源：</p>
 * <ul>
 *   <li>{@link #of(PlatformConfig)}：全局设置（env + `sys_config` 覆盖，见 {@code SysConfigOverrides}）；</li>
 *   <li>项目设置：{@link ScopedFileStores} 用项目覆盖项在全局之上逐字段合并得到。</li>
 * </ul>
 *
 * @param backend     后端：`local` / `s3`
 * @param uploadDir   `local` 后端的根目录
 * @param s3Endpoint  对象存储端点（`s3` 时必填）
 * @param s3Bucket    桶名
 * @param s3Region    区域
 * @param s3AccessKey 访问密钥
 * @param s3SecretKey 访问口令
 * @param s3PathStyle 是否 path-style 寻址
 * @author aspinacher
 * @since 2026-10-16
 */
public record StorageSettings(
        String backend,
        String uploadDir,
        String s3Endpoint,
        String s3Bucket,
        String s3Region,
        String s3AccessKey,
        String s3SecretKey,
        boolean s3PathStyle) {

    /** 从全局配置取一套有效设置（读的是已被 `SysConfigOverrides` 覆盖过的 config）。 */
    public static StorageSettings of(PlatformConfig config) {
        return new StorageSettings(
                config.fileStore == null || config.fileStore.isBlank() ? "local" : config.fileStore.toLowerCase(Locale.ROOT),
                config.uploadDir,
                config.s3Endpoint,
                config.s3Bucket,
                config.s3Region,
                config.s3AccessKey,
                config.s3SecretKey,
                config.s3PathStyle);
    }

    /** 是否走对象存储。 */
    public boolean isS3() {
        return "s3".equals(backend == null ? null : backend.toLowerCase(Locale.ROOT));
    }
}
