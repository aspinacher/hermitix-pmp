package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按**项目**解析文件存储后端：项目级对象存储与全局的合成（承接「全局 vs 项目」的既有范式）。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>非项目请求（`projectId &lt;= 0`）→ 一律走**全局**（`UploadRoutes` 编辑器上传、ops 产物等）；</li>
 *   <li>项目**没配**任何 `storage.*` → 走全局（**与今天完全一致**，零回归）；</li>
 *   <li>项目配了 → 在全局之上**逐字段合并**（空字段回落全局），按项目建独立后端并缓存。</li>
 * </ul>
 *
 * <p>本类自身实现 {@link FileStore}（默认委托全局），因此请求管线里凡是原来传 `FileStore` 的地方
 * 传它即可；项目作用域由 {@link #forProject(long)} 按请求注入到 `ctx.files`。</p>
 *
 * <p><b>切后端不搬已存文件</b>：与全局 {@link SwitchableFileStore} 同一告警——项目切 s3/local 后，
 * 切前写的文件仍在原后端，按存储键读取会找不到。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public final class ScopedFileStores implements FileStore, Reloadable {

    private static final Logger log = LoggerFactory.getLogger(ScopedFileStores.class);

    // 项目级存储沿用全局的 storage.* 键空间（空值即「回落全局」，写入时空值会被删除）
    private static final String KEY_BACKEND = "storage.backend";
    private static final String KEY_S3_ENABLED = "storage.s3.enabled";
    private static final String KEY_ENDPOINT = "storage.s3.endpoint";
    private static final String KEY_BUCKET = "storage.s3.bucket";
    private static final String KEY_REGION = "storage.s3.region";
    private static final String KEY_ACCESS = "storage.s3.accessKey";
    private static final String KEY_SECRET = "storage.s3.secretKey";

    private final PlatformConfig config;
    private final ProjectConfigStore projectConfig;
    /** 全局那一路（现有 `SwitchableFileStore`，可运行期切换） */
    private final FileStore global;
    /** 项目 → 其文件后端（按需构建、缓存） */
    private final ConcurrentHashMap<Long, FileStore> byProject = new ConcurrentHashMap<>();

    public ScopedFileStores(PlatformConfig config, ProjectConfigStore projectConfig, FileStore global) {
        this.config = config;
        this.projectConfig = projectConfig;
        this.global = global;
    }

    /** 全局后端（非项目请求 / 状态展示用）。 */
    public FileStore global() {
        return global;
    }

    /** 某项目的**生效**存储设置（全局 + 项目覆盖合并）。含密钥——调用方自行决定是否脱敏。 */
    public StorageSettings effective(long projectId) {
        if (projectId <= 0) {
            return StorageSettings.of(config);
        }
        Map<String, String> overrides = projectConfig.all(projectId);
        return hasStorageOverride(overrides) ? merge(StorageSettings.of(config), projectId, overrides)
                : StorageSettings.of(config);
    }

    /** 解析某项目该用的文件存储；未配置则回落到全局。 */
    public FileStore forProject(long projectId) {
        if (projectId <= 0) {
            return global;
        }
        Map<String, String> overrides = projectConfig.all(projectId);
        if (!hasStorageOverride(overrides)) {
            return global;
        }
        return byProject.computeIfAbsent(projectId, id -> buildStore(id, overrides));
    }

    /**
     * **惰性**解析：请求期不查库，直到真正发生文件操作才解析该项目后端。
     *
     * <p>大多数项目请求并不碰文件，若在请求管线里就解析会**每个请求白查一次库**——故这里返回一个
     * 首次使用时才解析的薄委托。</p>
     */
    public FileStore lazyForProject(long projectId) {
        if (projectId <= 0) {
            return global;
        }
        return new FileStore() {
            private FileStore resolved;

            private FileStore store() {
                if (resolved == null) {
                    resolved = forProject(projectId);
                }
                return resolved;
            }

            @Override
            public String save(String namespace, String filename, byte[] content) {
                return store().save(namespace, filename, content);
            }

            @Override
            public byte[] read(String key) {
                return store().read(key);
            }

            @Override
            public void delete(String key) {
                store().delete(key);
            }

            @Override
            public String presignGet(String key, long ttlSeconds) {
                return store().presignGet(key, ttlSeconds);
            }

            @Override
            public String backend() {
                return store().backend();
            }
        };
    }

    /** 项目存储配置变更后清该项目缓存（下次访问重建）。 */
    public void invalidate(long projectId) {
        byProject.remove(projectId);
    }

    @Override
    public synchronized void reload() {
        // 全局设置改了：先重建全局后端，再把各项目缓存清掉（下次访问按最新全局 + 项目覆盖重建）
        if (global instanceof Reloadable reloadable) {
            reloadable.reload();
        }
        byProject.clear();
    }

    private FileStore buildStore(long projectId, Map<String, String> overrides) {
        try {
            FileStore store = FileStores.create(merge(StorageSettings.of(config), projectId, overrides));
            log.info("项目 {} 使用自有文件存储后端：{}", projectId, store.backend());
            return store;
        } catch (RuntimeException ex) {
            // 项目配置不全（如开了 s3 却没填端点 / 密钥）不该让请求整个失败——回落全局并记错
            log.warn("项目 {} 的文件存储配置不完整，回落全局（{}）：{}", projectId, global.backend(), ex.getMessage());
            return global;
        }
    }

    /** 用项目覆盖项在全局之上逐字段合并；空字段回落全局。 */
    private static StorageSettings merge(StorageSettings global, long projectId, Map<String, String> o) {
        String backend = global.backend();
        if (nonBlank(o.get(KEY_S3_ENABLED)) != null) {
            backend = truthy(o.get(KEY_S3_ENABLED)) ? "s3" : "local";
        }
        String explicitBackend = nonBlank(o.get(KEY_BACKEND));
        if (explicitBackend != null) {
            backend = explicitBackend.toLowerCase(Locale.ROOT);
        }
        String uploadDir = global.uploadDir();
        if (!"s3".equals(backend)) {
            // 项目用本地后端时给独立子目录，避免与全局本地目录混放
            String base = global.uploadDir() == null || global.uploadDir().isEmpty() ? "./var/data/uploads" : global.uploadDir();
            uploadDir = base.replaceAll("/+$", "") + "/projects/" + projectId;
        }
        return new StorageSettings(
                backend,
                uploadDir,
                firstNonNull(nonBlank(o.get(KEY_ENDPOINT)), global.s3Endpoint()),
                firstNonNull(nonBlank(o.get(KEY_BUCKET)), global.s3Bucket()),
                firstNonNull(nonBlank(o.get(KEY_REGION)), global.s3Region()),
                firstNonNull(nonBlank(o.get(KEY_ACCESS)), global.s3AccessKey()),
                firstNonNull(nonBlank(o.get(KEY_SECRET)), global.s3SecretKey()),
                global.s3PathStyle());
    }

    private static boolean hasStorageOverride(Map<String, String> overrides) {
        // put() 会删除空值，故此处在的 storage.* 键都是非空覆盖
        return overrides.keySet().stream().anyMatch(key -> key.startsWith("storage."));
    }

    private static boolean truthy(String value) {
        return "true".equalsIgnoreCase(nonBlank(value));
    }

    private static String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    // ---------- FileStore：默认走全局（非项目请求）----------

    @Override
    public String save(String namespace, String filename, byte[] content) {
        return global.save(namespace, filename, content);
    }

    @Override
    public byte[] read(String key) {
        return global.read(key);
    }

    @Override
    public void delete(String key) {
        global.delete(key);
    }

    @Override
    public String presignGet(String key, long ttlSeconds) {
        return global.presignGet(key, ttlSeconds);
    }

    @Override
    public String backend() {
        return global.backend();
    }
}
