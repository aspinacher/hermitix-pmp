package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 角色 → 权限点（**库里的授权**）：读表 `sys_role_permission`。
 *
 * <p>角色页把勾选的权限点写进这张表（由 rbac 插件维护）。内核取用户权限时必须把它并入——
 * 否则「界面上勾的权限点」就是个摆设：**本平台真实如此过**（内核只认插件清单的 `roleGrants`，
 * 自定义角色勾了什么都不生效）。现与 `roleGrants` 取并集（见《docs/开发者指南/架构设计》§六）。</p>
 *
 * <p><b>没装 rbac 就没有这张表</b>：那时读失败按「无授权」处理，内核照常工作
 * （平台管理员仍由内核锚定的 `ADMIN` 角色兜底），只在**第一次**记一条警告、不刷日志。</p>
 *
 * <p><b>缓存（2026-10-08 起）</b>：授权在**每个请求**都要解析一次，因此把整张表缓存到
 * {@link CacheStore}（键 {@link CacheStore#ROLE_PERMISSIONS_KEY}）。早先「不缓存」是因为 TTL 会让
 * 「刚勾好的权限点」短暂不生效；现在改为**失效优先**——rbac 插件写完授权即刻 {@code evict}，TTL
 * 只作**兜底**（防漏失效）。因此：</p>
 * <ul>
 *   <li>单实例：写即失效，永远读到最新；</li>
 *   <li>多实例：进程内缓存下失效不跨进程（靠 TTL 兜底），配 Redis 后失效即时跨实例生效。</li>
 * </ul>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
public class RolePermissionStore {

    private static final Logger log = LoggerFactory.getLogger(RolePermissionStore.class);

    /** 缓存兜底 TTL（秒）：正常靠写路径显式失效；这只是「漏失效」时的自愈上限 */
    private static final long CACHE_TTL_SECONDS = 120;

    private final DataAccess dataAccess;
    private final ObjectMapper json;
    private final CacheStore cache;

    /** 读失败只警告一次，之后静默（缺表时每个请求都刷日志没有意义） */
    private volatile boolean warned;

    public RolePermissionStore(DataAccess dataAccess, ObjectMapper json, CacheStore cache) {
        this.dataAccess = dataAccess;
        this.json = json;
        this.cache = cache;
    }

    /**
     * 这些角色在库里被授予的权限点（去重，保持顺序）。
     *
     * @param roles 角色码（如 `ADMIN`、自定义角色码）
     * @return 权限点集合；表缺失或查询失败时为空集合
     */
    public Set<String> permissionsOfRoles(List<String> roles) {
        Set<String> codes = new LinkedHashSet<>();
        if (roles == null || roles.isEmpty()) {
            return codes;
        }
        Map<String, Set<String>> grants = grants();
        for (String role : roles) {
            Set<String> granted = grants.get(role);
            if (granted != null) {
                codes.addAll(granted);
            }
        }
        return codes;
    }

    /** 整张角色-权限表（角色码 → 权限点）：先查缓存，未命中才读库并回填。 */
    private Map<String, Set<String>> grants() {
        if (cache != null) {
            Map<String, Set<String>> cached = decode(cache.get(CacheStore.ROLE_PERMISSIONS_KEY));
            if (cached != null) {
                return cached;
            }
        }
        Map<String, Set<String>> loaded = load();
        if (loaded == null) {
            // 读失败（多半是没装 rbac）**不缓存**——免得一次瞬时错误被缓存成 2 分钟的「无授权」
            return Map.of();
        }
        if (cache != null) {
            String encoded = encode(loaded);
            if (encoded != null) {
                cache.put(CacheStore.ROLE_PERMISSIONS_KEY, encoded, CACHE_TTL_SECONDS);
            }
        }
        return loaded;
    }

    /**
     * 读库。
     *
     * @return 成功返回（可能为空的）映射；**读失败返回 null**（与「成功但为空」区分开，见 {@link #grants()}）
     */
    private Map<String, Set<String>> load() {
        Map<String, Set<String>> loaded = new LinkedHashMap<>();
        try {
            for (Map<String, Object> row : dataAccess.list(
                    SqlCatalog.sql("kernel.rolePermission.all"))) {
                Object role = row.get("roleCode");
                Object code = row.get("permissionCode");
                if (role == null || code == null) {
                    continue;
                }
                loaded.computeIfAbsent(role.toString(), key -> new LinkedHashSet<>()).add(code.toString());
            }
            return loaded;
        } catch (Exception ex) {
            // 没装 rbac（没有这张表）是正常情形，不是错误
            if (!warned) {
                warned = true;
                log.warn("读 sys_role_permission 失败，按「库里无角色授权」处理：{}", ex.getMessage());
            }
            return null;
        }
    }

    /** 序列化授权表为 JSON 文本；失败返回 null（那就这次不缓存）。 */
    private String encode(Map<String, Set<String>> grants) {
        if (json == null) {
            return null;
        }
        try {
            return json.writeValueAsString(grants);
        } catch (Exception ex) {
            return null;
        }
    }

    /** 反序列化；文本为 null / 解析失败返回 null（当作未命中）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Set<String>> decode(String text) {
        if (text == null || text.isEmpty() || json == null) {
            return null;
        }
        try {
            Map<String, Object> raw = json.readValue(text, Map.class);
            Map<String, Set<String>> result = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : raw.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                Set<String> codes = new LinkedHashSet<>();
                if (entry.getValue() instanceof List<?> list) {
                    for (Object code : list) {
                        if (code != null) {
                            codes.add(code.toString());
                        }
                    }
                }
                result.put(entry.getKey(), codes);
            }
            return result;
        } catch (Exception ex) {
            return null;
        }
    }
}
