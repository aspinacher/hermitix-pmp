package com.bb_docs.hermitix.orbit.config;

import com.bb_docs.hermitix.orbit.data.SystemConfigStore;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * 用「系统设置 → 基础配置」里的值覆盖环境变量（仅对**非空**项生效）。
 *
 * <p>让关联组件（对象存储 / Redis）的地址与访问日志的开关 / 级别 / 采样可在界面上配置，而不必改部署时的
 * 环境变量。保存后由 {@code SwitchableCacheStore / SwitchableFileStore#reload()} **即时重建**（不必重启）；
 * 留空则保持环境变量 / 内置默认。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public final class SysConfigOverrides {

    private SysConfigOverrides() {
    }

    /** 把 `sys_config` 里已配置的关联组件地址套到 {@code config} 上（空值不动）。 */
    public static void apply(PlatformConfig config, SystemConfigStore store) {
        String backend = store.get("storage.backend");
        if (backend != null && !backend.isBlank()) {
            config.fileStore = backend.trim().toLowerCase(Locale.ROOT);
        }
        putIfPresent(store.get("storage.s3.endpoint"), value -> config.s3Endpoint = value);
        putIfPresent(store.get("storage.s3.bucket"), value -> config.s3Bucket = value);
        putIfPresent(store.get("storage.s3.region"), value -> config.s3Region = value);
        putIfPresent(store.get("storage.s3.accessKey"), value -> config.s3AccessKey = value);
        putIfPresent(store.get("storage.s3.secretKey"), value -> config.s3SecretKey = value);
        putIfPresent(store.get("cache.redis.url"), value -> config.redisUrl = value);

        // **开关**：显式设了就**权威**——开 = 切到该后端，关 = 强制回落到默认（覆盖上面的地址 / 环境变量）。
        // 页面上「一键开关」要当场生效，不能被残留的地址 / 环境变量盖住。
        String cacheSwitch = trimmed(store.get("cache.redis.enabled"));
        if (cacheSwitch != null) {
            if (!Boolean.parseBoolean(cacheSwitch)) {
                config.redisUrl = null;        // 关 → 进程内
            }
            // 开 → 保持已配置的 redisUrl（未填地址时 CacheStores 会回落到进程内）
        }
        String s3Switch = trimmed(store.get("storage.s3.enabled"));
        if (s3Switch != null) {
            config.fileStore = Boolean.parseBoolean(s3Switch) ? "s3" : "local";
        }

        // 访问日志：开关 / 级别 / 采样。级别在下游按白名单收口，这里只做非空覆盖。
        String accessSwitch = trimmed(store.get("log.access.enabled"));
        if (accessSwitch != null) {
            config.accessLogEnabled = Boolean.parseBoolean(accessSwitch);
        }
        putIfPresent(store.get("log.access.level"), value -> config.accessLogLevel = value);
        String accessSample = trimmed(store.get("log.access.sample"));
        if (accessSample != null) {
            try {
                config.accessLogSample = Integer.parseInt(accessSample);
            } catch (NumberFormatException ignored) {
                // 脏值不生效，保持环境变量 / 内置默认
            }
        }
    }

    private static String trimmed(String value) {
        return value == null ? null : value.trim();
    }

    /** 非空的配置值才应用（空串视为「未设置」，交回环境变量 / 默认）。 */
    private static void putIfPresent(String value, Consumer<String> setter) {
        if (value != null && !value.isBlank()) {
            setter.accept(value.trim());
        }
    }
}
