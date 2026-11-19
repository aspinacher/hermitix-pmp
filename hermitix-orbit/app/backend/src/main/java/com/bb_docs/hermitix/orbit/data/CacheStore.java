package com.bb_docs.hermitix.orbit.data;

/**
 * 平台**缓存**：给内核与插件提供「读 / 写 / 失效」一个字符串值的能力。
 *
 * <p>两种后端，使用方无感切换：</p>
 * <ul>
 *   <li>{@link MemoryCacheStore}：**进程内**（默认，零依赖）——单实例足够；</li>
 *   <li>{@link RedisCacheStore}：落 Redis——**多实例共享**，且失效能跨实例同步。</li>
 * </ul>
 *
 * <p>由 `REDIS_URL` 选择（见 {@link CacheStores}）：配了就用 Redis，连不上则**降级**为进程内缓存。
 * 与 {@link FileStore} 的分工：文件存储管**大对象**（上传文件），缓存管**热读的小结果**（如权限表）。</p>
 *
 * <p><b>失效优先于 TTL</b>：写路径变更数据后应显式 {@link #evict}，而不是干等 TTL 过期——
 * TTL 只作**兜底**（防漏失效）。因此使用方要遵循「谁改谁失效」：改完立刻失效相关键。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public interface CacheStore {

    /**
     * 角色 → 权限点（库里 `sys_role_permission` 勾选的那份）的缓存键。
     *
     * <p>**内核与 rbac 插件的契约**：内核读授权时把它当作缓存；rbac 插件在授权变更
     * （{@code /roles/{id}/permissions}、删角色）后必须 {@link #evict} 它。
     * 用字符串常量而非类引用，与「插件只依赖 SPI」解耦。</p>
     */
    String ROLE_PERMISSIONS_KEY = "rbac:role-permissions";

    /**
     * 读缓存。
     *
     * @param key 缓存键
     * @return 命中返回值；未命中 / 已过期 / 后端不可用返回 {@code null}
     */
    String get(String key);

    /**
     * 写缓存。
     *
     * @param key        缓存键
     * @param value      值（字符串，通常是一段 JSON）
     * @param ttlSeconds 过期秒数；{@code <= 0} 表示不过期（由 {@link #evict} 显式失效）
     */
    void put(String key, String value, long ttlSeconds);

    /** 失效一个键（写路径变更数据后调用）。 */
    void evict(String key);

    /** 后端名字（`memory` / `redis`），便于日志、排查与系统状态展示。 */
    String backend();

    /** 是否**跨实例共享**：Redis 为 true；进程内缓存为 false（多实例下失效不跨进程，靠 TTL 兜底）。 */
    default boolean shared() {
        return false;
    }
}
