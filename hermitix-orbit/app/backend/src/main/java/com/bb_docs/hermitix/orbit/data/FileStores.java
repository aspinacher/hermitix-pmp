package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * 文件存储后端的选择：`FILE_STORE=local`（默认，落磁盘）/ `s3`（S3 兼容对象存储）。
 *
 * <p>插件脚本只用 {@link FileStore} 接口，因此换后端对插件**完全透明**。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public final class FileStores {

    private static final Logger log = LoggerFactory.getLogger(FileStores.class);

    private FileStores() {
    }

    /** 按配置创建文件存储。 */
    public static FileStore create(PlatformConfig config) {
        return create(StorageSettings.of(config));
    }

    /** 按**有效设置**创建文件存储（全局设置或「全局 + 项目覆盖」合并后的项目设置都走这里）。 */
    public static FileStore create(StorageSettings settings) {
        if (settings != null && "s3".equals((settings.backend() != null ? settings.backend() : "local")
                .toLowerCase(Locale.ROOT))) {
            log.info("文件存储后端：S3（{}，桶 {}）", settings.s3Endpoint(), settings.s3Bucket());
            return new S3FileStore(settings);
        }
        log.info("文件存储后端：本地磁盘（{}）", settings == null ? null : settings.uploadDir());
        return new LocalFileStore(settings == null ? null : settings.uploadDir());
    }
}
