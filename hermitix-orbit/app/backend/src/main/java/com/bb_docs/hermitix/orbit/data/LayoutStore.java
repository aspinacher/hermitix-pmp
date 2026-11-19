package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.LayoutMapper;
import com.bb_docs.hermitix.orbit.store.LayoutSchemeInsert;
import org.apache.ibatis.session.SqlSession;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **布局方案**存取（`sys_layout_scheme` 表）：布局是**数据**，不是写死的代码。
 *
 * <p>见 `08_设计文档/08_布局方案.md`（十套形态）与 `09_布局配置.md`（机制）。一行 = 一套方案，
 * `payload` 是该方案的编排 JSON（形态 `kind` / 区域 `regions` / 交互
 * `interactions` / 首页 `home`）。</p>
 *
 * <p><b>生效优先级</b>（09 §三）：`USER > PROJECT > ROLE > PLATFORM`。
 * 本类只负责「按作用域取候选」，具体优先级由调用方 {@link #resolveActive} 逐档回落。</p>
 *
 * <p><b>owner 用字符串标识</b>（`user:12` / `project:3` / `role:ADMIN`）而非数字外键：
 * ROLE 档用角色 **code**——角色表属可禁用的 rbac 插件，内核不能因它缺席而崩。</p>
 *
 * <p><b>P2 数据层迁移</b>：读写在 MyBatis mapper（`store/LayoutMapper` + XML）之上。
 * 读方向沿用 Map 行形态（列别名与原 catalog 一致，调用方零改动）；insert 走可变载体
 * `LayoutSchemeInsert`（XML useGeneratedKeys/keyProperty 回填自增 id）；「清默认 + 置默认」
 * 在一个 SqlSession 事务里手动 commit/rollback（规范 §5）。</p>
 *
 * @author aspinacher
 * @since 2026-10-23
 */
public class LayoutStore {

    /** 出厂默认方案的 code（不可删；用户复制后再改，见 09 §三）。 */
    public static final String BUILTIN_DEFAULT_CODE = "builtin-default";

    /** 作用域取值（与 09 §三一致）。 */
    public static final String SCOPE_PLATFORM = "PLATFORM";
    public static final String SCOPE_ROLE = "ROLE";
    public static final String SCOPE_PROJECT = "PROJECT";
    public static final String SCOPE_USER = "USER";

    private final Database database;

    public LayoutStore(Database database) {
        this.database = database;
    }

    /** 全部方案（按 scope、id 排序）。 */
    public List<Map<String, Object>> all() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return new ArrayList<>(session.getMapper(LayoutMapper.class).all());
        }
    }

    /** 按 id 取方案；不存在返回 null。 */
    public Map<String, Object> byId(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).byId(id);
        }
    }

    /** 按 code 取方案；不存在返回 null。 */
    public Map<String, Object> byCode(String code) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).byCode(code);
        }
    }

    /**
     * 取某作用域下的**默认**方案（`is_default = 1`）；没有返回 null。
     *
     * @param scope  作用域
     * @param client 端维度（pc / mobile / app）
     */
    public Map<String, Object> defaultOf(String scope, String client) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).defaultOf(scope, client);
        }
    }

    /** 取某作用域 + 某归属下的**默认**方案；没有返回 null。 */
    public Map<String, Object> defaultOf(String scope, String client, String owner) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).defaultOfOwner(scope, client, owner);
        }
    }

    /**
     * 解析当前上下文下的**生效方案**：按 USER > PROJECT > ROLE > PLATFORM 逐档回落。
     *
     * <p>「正在做的项目」比「岗位类别」更贴近当前上下文，故 PROJECT 排在 ROLE 之前（09 §三的理由）。</p>
     *
     * @param userId  当前用户 id（未登录为 null）
     * @param roles   当前用户的角色 code 列表（可空）
     * @param projectId 当前项目 id（无项目为 null）
     * @param client  端维度（pc / mobile / app）
     * @return 生效方案；一档都没命中返回 null（调用方回落到出厂默认 / 清单默认）
     */
    public Map<String, Object> resolveActive(Long userId, List<String> roles, Long projectId, String client) {
        if (userId != null) {
            Map<String, Object> scheme = defaultOf(SCOPE_USER, client, "user:" + userId);
            if (scheme != null) {
                return scheme;
            }
        }
        if (projectId != null) {
            Map<String, Object> scheme = defaultOf(SCOPE_PROJECT, client, "project:" + projectId);
            if (scheme != null) {
                return scheme;
            }
        }
        if (roles != null) {
            for (String role : roles) {
                Map<String, Object> scheme = defaultOf(SCOPE_ROLE, client, "role:" + role);
                if (scheme != null) {
                    return scheme;
                }
            }
        }
        return defaultOf(SCOPE_PLATFORM, client);
    }

    /** 新建方案；返回新 id（自增主键经 XML keyProperty 回填进可变载体）。 */
    public long insert(String code, String name, String client, String scope, String owner,
                       String payload, boolean isDefault, boolean builtin, String now) {
        LayoutSchemeInsert row = new LayoutSchemeInsert(code, name, client, scope, owner, payload,
                isDefault ? 1 : 0, builtin ? 1 : 0, now, now);
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(LayoutMapper.class).insert(row);
        }
        return row.id() == null ? 0L : row.id();
    }

    /** 改方案的名与编排内容。 */
    public int update(long id, String name, String payload, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).update(id, name, payload, now);
        }
    }

    /**
     * 设为某作用域的默认：先清掉同作用域同归属的其它默认，再置本条。
     *
     * <p>「每档有且只有一个默认」（09 §三）——靠应用层保证：清与置在**同一事务**里
     * （MyBatis \`openSession(false)\` + 手动 commit/rollback）。</p>
     *
     * <p><b>owner 归一为空串</b>：PLATFORM 档没有归属人（owner 为 null），而 SQL 的
     * `owner = ?` 遇 null 恒不成立 → 旧默认清不掉、库里堆多个默认。故这里统一传
     * `""`，SQL 侧用 `coalesce(owner,'')` 对齐。</p>
     */
    public void setDefault(long id, String scope, String client, String owner, String now) {
        String ownerKey = owner == null ? "" : owner;
        try (SqlSession session = database.storeFactory().openSession(false)) {
            try {
                LayoutMapper mapper = session.getMapper(LayoutMapper.class);
                mapper.clearDefaults(now, scope, client, ownerKey);
                mapper.setDefault(1, now, id);
                session.commit();
            } catch (RuntimeException ex) {
                session.rollback();
                throw ex;
            }
        }
    }

    /** 取消默认（置 0）。 */
    public void clearDefault(long id, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(LayoutMapper.class).setDefault(0, now, id);
        }
    }

    /** 删方案；返回受影响行数。 */
    public int delete(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LayoutMapper.class).delete(id);
        }
    }

    /**
     * 种入出厂默认方案：没有则插入；已存在则**刷新编排内容**（升级出厂方案）。
     *
     * <p><b>为什么已存在也要刷新</b>：出厂默认方案随版本演进（编排口径调整是常态），
     * 而它**不可编辑**（改它请先复制），故启动时直接覆盖不与任何人的修改冲突；
     * 用户复制出的副本不受影响。不刷新则老库里永远留着老编排——「升级了布局却没变」。</p>
     *
     * @param payload 出厂默认方案的编排 JSON
     */
    public void seedBuiltinDefault(String payload, String now) {
        Map<String, Object> existing = byCode(BUILTIN_DEFAULT_CODE);
        if (existing == null) {
            insert(BUILTIN_DEFAULT_CODE, "出厂默认（双栏工作台）", "pc", SCOPE_PLATFORM, null,
                    payload, true, true, now);
            return;
        }
        Object id = existing.get("id");
        if (id instanceof Number && !payload.equals(existing.get("payload"))) {
            update(((Number) id).longValue(), String.valueOf(existing.get("name")), payload, now);
        }
    }

    /** 方案的 payload（编排 JSON 字符串）；不存在返回 null。 */
    public String payloadOf(Map<String, Object> scheme) {
        return scheme == null ? null : (String) scheme.get("payload");
    }

    /** 供接口层拼装「方案概要」用：去掉大字段（payload），列表页不必传整份编排。 */
    public static List<Map<String, Object>> summaries(List<Map<String, Object>> schemes) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> scheme : schemes) {
            Map<String, Object> item = new LinkedHashMap<>(scheme);
            item.remove("payload");
            result.add(item);
        }
        return result;
    }
}
