package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.data.UserStore;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 认证：校验账号口令、取「当前用户」视图、判权限、改密码。
 *
 * <p>内核只认**身份**（`sys_user`）与**角色归属**（`sys_user_role`）；**权限点**由 rbac 插件提供，
 * 未启用该插件时 `permissions` 为空——账号仍可登录，只是除 ADMIN 外没有任何授权
 * （与 `内核管理面与零插件形态设计.md` 一致）。</p>
 *
 * <p><b>令牌吊销</b>：`sys_user.token_epoch` 记录「最后一次改密时刻」。令牌里带签发时间，
 * 签发时间早于该时刻的一律判为无效——这样改密码后旧令牌立即失效，而不必维护黑名单。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class Authenticator {

    /** 内核锚定的超级角色：拥有全部权限，无需逐条权限点 */
    public static final String ADMIN_ROLE = "ADMIN";

    private final Database database;
    private final UserStore users;
    private final RoleAuthorities authorities;
    private final PasswordHasher passwords = new PasswordHasher();

    public Authenticator(Database database, RoleAuthorities authorities) {
        this.database = database;
        this.users = new UserStore(database);
        this.authorities = authorities;
    }

    /**
     * 校验账号口令。
     *
     * @return 通过返回用户行；账号不存在 / 口令错误 / 已停用一律返回 null
     *         （对外统一提示「用户名或密码错误」，不区分具体原因，避免账号枚举）
     */
    public Map<String, Object> authenticate(String username, String password) {
        if (username == null || username.isEmpty() || password == null || password.isEmpty()) {
            return null;
        }
        Map<String, Object> row = users.byUsername(username);
        if (row == null || !passwords.matches(password, (String) row.get("password"))) {
            return null;
        }
        if (!isEnabled(row)) {
            return null;
        }
        return row;
    }

    /** 库中用户总数（0 表示平台尚未初始化——此时注册入口放行，第一个用户即管理员）。 */
    public long userCount() {
        return users.count();
    }

    /**
     * 注册新用户。
     *
     * <p><b>库中一个用户都没有时</b>，该用户即平台管理员（授予内核锚定的 {@code ADMIN} 角色）——
     * 平台没有内置管理员，首次注册就是初始化方式。此后注册的用户**不带任何角色**，
     * 由管理员在用户管理里分配（角色与权限点属 rbac 插件职责）。</p>
     *
     * <p>用户与角色归属在**同一事务**内写入：要么都成，要么都不成——不会留下「有账号却没有管理员角色」
     * 的半截首用户。</p>
     *
     * @return 新用户的「当前用户」视图（含角色 / 权限点）
     */
    public Map<String, Object> register(String username, String password, String nickname, String email) {
        String name = username == null ? null : username.trim();
        if (name == null || name.isEmpty()) {
            throw ApiException.invalid("用户名不能为空");
        }
        if (password == null || password.length() < 6 || password.length() > 64) {
            throw ApiException.invalid("密码长度需在 6~64 个字符之间");
        }
        if (users.idByUsername(name) != null) {
            throw ApiException.conflict("用户名已存在");
        }
        String now = Timestamps.now();
        String hash = passwords.hash(password);
        long userId = users.register(name, hash, nickname, email, now,
                users.count() == 0 ? ADMIN_ROLE : null);
        return currentUser(userId);
    }

    /** 按 id 取「当前用户」视图（前端 `/auth/me` 的形状）。 */
    public Map<String, Object> currentUser(long userId) {
        Map<String, Object> row = users.byId(userId);
        return row == null ? null : toView(row);
    }

    /**
     * 解析令牌所属用户：账号仍存在、未被停用，且**令牌未被改密码吊销**。
     *
     * @param userId 令牌里的用户 id
     * @param issuedAt 令牌签发时间
     * @return 有效返回用户视图，否则 null
     */
    public Map<String, Object> resolve(long userId, Date issuedAt) {
        Map<String, Object> row = users.byId(userId);
        if (row == null || !isEnabled(row)) {
            return null;
        }
        Object epochValue = row.get("token_epoch");
        long epoch = epochValue == null ? 0L : ((Number) epochValue).longValue();
        if (issuedAt != null && epoch > 0 && issuedAt.getTime() < epoch) {
            return null;
        }
        return toView(row);
    }

    /** 修改本人密码：校验原密码，成功后**吊销此前签发的全部令牌**。 */
    public void changePassword(long userId, String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 64) {
            throw ApiException.invalid("新密码长度需在 6~64 个字符之间");
        }
        Map<String, Object> row = users.byId(userId);
        if (row == null) {
            throw ApiException.notFound("用户不存在");
        }
        if (!passwords.matches(oldPassword, (String) row.get("password"))) {
            throw ApiException.business("原密码不正确");
        }
        users.updatePassword(passwords.hash(newPassword), System.currentTimeMillis(), Timestamps.now(), userId);
    }

    /**
     * 更新本人资料（昵称 / 邮箱 / 手机 / 部门 / 头像）。
     *
     * <p>只改这几个「自助」字段——用户名、密码、角色不在其列（密码走 {@link #changePassword}）。</p>
     *
     * @return 更新后的「当前用户」视图
     */
    public Map<String, Object> updateProfile(long userId, String nickname, String email, String phone,
                                             String department, String avatar) {
        if (users.idById(userId) == null) {
            throw ApiException.notFound("用户不存在");
        }
        users.updateProfile(nickname, email, phone, department, avatar, Timestamps.now(), userId);
        return currentUser(userId);
    }

    /** 用户的角色码。 */
    public List<String> rolesOf(long userId) {
        List<String> roles = new ArrayList<>();
        roles.addAll(users.roles(userId));
        return roles;
    }

    /** 用户的权限点：按其角色合并两个来源——插件清单的 `roleGrants` 与库里的 `sys_role_permission`
     *（见 {@link RoleAuthorities}）；后者就是角色页勾选的结果。 */
    public List<String> permissionsOf(long userId) {
        List<String> permissions = new ArrayList<>(authorities.permissionsOf(rolesOf(userId)));
        Collections.sort(permissions);
        return permissions;
    }

    /** 用户是否拥有某权限点；无权限码要求（null）视为放行，ADMIN 视为拥有全部。 */
    public static boolean hasAuthority(Map<String, Object> user, String permission) {
        return hasAuthority(user, permission, null);
    }

    /**
     * 用户是否拥有某权限点——**带上项目角色的额外权限点**。
     *
     * <p>有效权限 = 系统角色的权限点 ∪ 该用户在当前项目的项目角色的权限点。项目请求在
     * {@code RequestHandler} 里把后者算好传进来（见 {@code RoleAuthorities#projectPermissionsOf}）；
     * 非项目请求传 null 即可。</p>
     *
     * @param projectPermissions 当前项目里该项目角色带来的权限点（已按作用域过滤，只含 PROJECT 级）
     */
    @SuppressWarnings("unchecked")
    public static boolean hasAuthority(Map<String, Object> user, String permission,
                                       java.util.Set<String> projectPermissions) {
        if (permission == null || permission.isEmpty()) {
            return true;
        }
        if (user == null) {
            return false;
        }
        List<String> roles = user.get("roles") instanceof List ? (List<String>) user.get("roles") : List.of();
        if (roles.contains(ADMIN_ROLE)) {
            return true;
        }
        List<String> permissions = user.get("permissions") instanceof List
                ? (List<String>) user.get("permissions") : List.of();
        if (permissions.contains(permission)) {
            return true;
        }
        return projectPermissions != null && projectPermissions.contains(permission);
    }

    private Map<String, Object> toView(Map<String, Object> row) {
        long userId = ((Number) row.get("id")).longValue();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("userId", userId);
        view.put("username", row.get("username"));
        view.put("nickname", row.get("nickname"));
        view.put("email", row.get("email"));
        view.put("phone", row.get("phone"));
        view.put("department", row.get("department"));
        view.put("avatar", row.get("avatar"));
        view.put("roles", rolesOf(userId));
        view.put("permissions", permissionsOf(userId));
        return view;
    }

    private static boolean isEnabled(Map<String, Object> row) {
        Object enabled = row.get("enabled");
        if (enabled == null) {
            return true;
        }
        return enabled instanceof Boolean ? (Boolean) enabled : ((Number) enabled).intValue() != 0;
    }
}
