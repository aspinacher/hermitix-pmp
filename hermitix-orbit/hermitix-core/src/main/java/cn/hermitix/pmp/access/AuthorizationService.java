package cn.hermitix.pmp.access;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 权限与授权领域（M02 限界上下文；FR-M02 验收点直译）。
 *
 * <p>四条验收点的机器化落点：
 * <ul>
 *   <li>权限点目录＝全量只读＋按模块分组检索（{@link PermissionPoint}，目录真源归一）；</li>
 *   <li>「我的权限」自证视图：当前账号生效权限与目录一致（{@link AuthorizationService#effectivePermissions}）；</li>
 *   <li>授权变更按批准时效生效（{@link RoleGrant#effectiveAt}＋生效时刻判定，非即时全量）；</li>
 *   <li>无权限时路由/按钮/接口/导出均拒绝：{@link AuthorizationService#authorize} 显式拒绝，
 *       且拒绝消息不区分「不存在」与「无权限」（防存在性泄露）。</li>
 * </ul>
 *
 * <p>数据范围（FR-M02「功能权限与数据范围判定」）：授权维度含 {@code scope}
 * （全部/组织/项目/仅自己），与功能点交叉判定——本片交付功能权限＋范围两轴。
 */
public final class AuthorizationService {


    /** 数据范围（FR-M02 数据范围轴）。 */
    public enum DataScope {
        ALL("全部"), ORG("组织"), PROJECT("项目"), SELF("仅自己");

        private final String label;

        DataScope(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 权限点（目录条目；code 形如 module:action，命名空间＝模块）。 */
    public record PermissionPoint(String code, String module, String action, String scopeLabel, String description) {
        public PermissionPoint {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(module, "module");
            Objects.requireNonNull(action, "action");
            if (!code.matches("[a-z][a-z0-9-]*:[a-z][a-z0-9-]*")) {
                throw new IllegalArgumentException("权限点编码须为 module:action 小写形式: " + code);
            }
        }

        public String namespace() {
            return module;
        }
    }

    /** 角色（聚合最小化：名称＋作用范围＋启用态）。 */
    public record Role(String code, String name, DataScope scope, boolean enabled) {
        public Role {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(scope, "scope");
        }
    }

    /**
     * 角色授权（角色×权限点×数据范围）。
     *
     * <p>批准时效：授权自 effectiveAt 起生效——「授权变更按批准时效生效」的机器落点；
     * 撤销（revokedAt 非空）即时失效。审批时点＝调用方给定（审批流切片交付后由事件驱动）。
     */
    public record RoleGrant(String roleCode, String permissionCode, DataScope scope,
            Instant effectiveAt, Instant revokedAt) {
        public boolean effectiveAt(Instant at) {
            boolean started = !at.isBefore(effectiveAt);
            boolean notRevoked = revokedAt == null || at.isBefore(revokedAt);
            return started && notRevoked;
        }
    }

    /**
     * 成员角色归属（账号×角色×项目；生效时效同 RoleGrant）。
     *
     * <p>项目维度（2026-12-08 治理批新增）：原实现只有账号×角色，M01 移出成员时
     * 只能硬编码撤销某个角色码——与加入时实际分配的 roleCode 不一致时**该角色权限残留**
     * （真实缺陷）。加 {@code projectCode} 后，移出可按项目精确撤销该成员在项目内的
     * 全部分配角色，不留残留。
     *
     * <p>兼容：{@code projectCode} 为 null 表示**全局**角色（平台级授予，不属任何项目），
     * 旧四参构造保留。
     */
    public record MemberRole(String username, String roleCode, Instant effectiveAt, Instant revokedAt,
            String projectCode) {
        /** 兼容构造（全局角色，无项目维度）。 */
        public MemberRole(String username, String roleCode, Instant effectiveAt, Instant revokedAt) {
            this(username, roleCode, effectiveAt, revokedAt, null);
        }

        public boolean effectiveAt(Instant at) {
            boolean started = !at.isBefore(effectiveAt);
            boolean notRevoked = revokedAt == null || at.isBefore(revokedAt);
            return started && notRevoked;
        }

        /** 是否属于该项目的分配（null 项目码＝全局角色，对任何项目成立）。 */
        public boolean inProject(String code) {
            return projectCode == null || projectCode.equals(code);
        }
    }

    /**
     * 拒绝（无权限）。消息统一且不区分「权限点不存在」与「无授权」——FR-M02 反例核心。
     */
    public static final class AccessDeniedException extends Exception {
        private static final long serialVersionUID = 1L;

        public AccessDeniedException() {
            super("无权限执行该操作");
        }
    }

    /**
     * 成员角色写端口（M02-M01 联动：成员加入项目即授项目角色——MemberRolePort 接线用）。
     *
     * <p>项目维度（2026-12-08 治理批新增）：写入与撤销均带 projectCode，使移出成员时
     * 能撤销**该成员在该项目**的实际分配角色，禁硬编码角色码（否则权限残留）。
     */
    public interface MemberWritePort {
        void addMemberRole(String username, String roleCode, String projectCode);

        void revokeMemberRole(String username, String roleCode, String projectCode);

        /**
         * 撤销某成员在指定项目下的**全部分配角色**（移出成员时用——不漏撤、不误撤）。
         */
        void revokeMemberRolesInProject(String username, String projectCode);
    }

    /** 权限点目录端口（只读；真源＝持久化切片交付）。 */
    public interface CatalogPort {
        List<PermissionPoint> all();
    }

    /** 角色端口。 */
    public interface RolePort {
        List<Role> roles();

        Optional<Role> find(String code);
    }

    /** 授权端口（角色授权＋成员归属可插拔）。 */
    public interface GrantPort {
        List<RoleGrant> grantsOf(String roleCode);

        List<MemberRole> rolesOf(String username);

        /**
         * 按项目查成员角色（2026-12-08 治理批新增）：含该项目的分配＋全局分配。
         */
        List<MemberRole> rolesOf(String username, String projectCode);
    }

    /** 生效权限（自证视图条目：权限点＋数据范围＋来源角色）。 */
    public record EffectivePermission(String permissionCode, String module, String action,
            DataScope scope, String viaRole) {
    }

    /** 判定结果（含数据范围；供路由/按钮/接口/导出四方拒绝的统一依据）。 */
    public record Decision(boolean allowed, DataScope scope, String reason) {
        public static Decision allow(DataScope scope, String viaRole) {
            return new Decision(true, scope, "ok:" + viaRole);
        }

        public static Decision deny() {
            // reason 统一为 null——调用方禁把它外发（消息用 AccessDeniedException 统一文案）
            return new Decision(false, null, null);
        }
    }

    private final CatalogPort catalog;
    private final RolePort roles;
    private final GrantPort grants;
    /**
     * 判定时钟（2026-12-08 治理批改：冻结时刻 → 可注入供应器）。
     *
     * <p>真实缺陷：原实现把 {@code now} 冻结在**构造时刻**。生产构造早于任何运行期
     * 撤销，故 {@code revokedAt}（运行期写入）晚于 {@code now} → {@code effectiveAt(now)}
     * 判定「未撤销」→**权限撤销在运行期不即时生效**（直到进程重启），属安全风险。
     * 改为供应器后，生产取当前时刻（撤销即时生效），测试仍可注入固定时钟（行为不变）。
     */
    private final java.util.function.Supplier<Instant> nowSupplier;

    /** 默认构造：判定时钟取当前时刻（撤销即时生效）。 */
    public AuthorizationService(CatalogPort catalog, RolePort roles, GrantPort grants) {
        this(catalog, roles, grants, Instant::now);
    }

    /** now 可注入（测试时钟：审批时效/撤销时效的判定基础）。 */
    public AuthorizationService(CatalogPort catalog, RolePort roles, GrantPort grants, Instant now) {
        this(catalog, roles, grants, () -> now);
    }

    /** 时钟供应器可注入（测试可用推进的时钟；生产用 {@link Instant#now}）。 */
    public AuthorizationService(CatalogPort catalog, RolePort roles, GrantPort grants,
            java.util.function.Supplier<Instant> nowSupplier) {
        this.catalog = catalog;
        this.roles = roles;
        this.grants = grants;
        this.nowSupplier = nowSupplier;
    }

    private Instant now() {
        return nowSupplier.get();
    }

    /** 权限点目录（只读全量，按模块分组的输入）。 */
    public List<PermissionPoint> catalog() {
        return List.copyOf(catalog.all());
    }

    /**
     * 目录检索（按模块命名空间前缀＋动作关键词；空关键词＝全量）。
     */
    public List<PermissionPoint> search(String keyword) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        return catalog.all().stream()
                .filter(p -> kw.isEmpty()
                        || p.code().toLowerCase().contains(kw)
                        || p.action().toLowerCase().contains(kw)
                        || p.module().toLowerCase().contains(kw)
                        || p.description().toLowerCase().contains(kw))
                .toList();
    }

    /**
     * 当前账号生效权限（「我的权限」自证视图）。
     *
     * <p>一致性口径（FR-M02「目录与我的权限一致」）：每条生效权限必须是目录中存在的
     * 权限点；目录中存在但未授权的权限点不出现在自证视图（显式缺失而非含糊）。
     * 同一权限点多角色授权时取数据范围最广者（范围并集语义，防窄角色掩蔽宽授权）。
     */
    public List<EffectivePermission> effectivePermissions(String username) {
        // 全量自证视图：该账号在**所有项目**的分配＋全局分配（展示用，非判定用）
        return effectivePermissions(username, null, true);
    }

    /**
     * 当前账号在某项目下的生效权限（项目视图；判定用）。
     *
     * <p>口径（2026-12-08 治理批修正）：只计该成员在**该项目**的分配＋全局分配
     * （平台级角色对任何项目成立）；其他项目的分配不计入（禁跨项目越权可见）。
     *
     * <p>{@code projectCode} 为 null 时**只取全局角色**（fail-closed）：项目级角色
     * 必须带项目上下文才生效——否则无法确认它适用于哪个项目，放行即跨项目越权。
     * （全量展示请用 {@link #effectivePermissions(String)}。）
     */
    public List<EffectivePermission> effectivePermissions(String username, String projectCode) {
        return effectivePermissions(username, projectCode, false);
    }

    /** 内部实现：allProjects=true 取全量（自证视图）；false 取项目视图（判定）。 */
    private List<EffectivePermission> effectivePermissions(String username, String projectCode,
            boolean allProjects) {
        Map<String, EffectivePermission> merged = new java.util.LinkedHashMap<>();
        List<MemberRole> memberships = allProjects
                ? grants.rolesOf(username)
                : projectCode == null
                        ? grants.rolesOf(username).stream()
                                .filter(m -> m.projectCode() == null).toList()
                        : grants.rolesOf(username, projectCode);
        for (MemberRole membership : memberships) {
            if (!membership.effectiveAt(now())) {
                continue;
            }
            roles.find(membership.roleCode()).ifPresent(role -> {
                if (!role.enabled()) {
                    return;
                }
                for (RoleGrant grant : grants.grantsOf(membership.roleCode())) {
                    if (!grant.effectiveAt(now())) {
                        continue;
                    }
                    catalog.all().stream()
                            .filter(p -> p.code().equals(grant.permissionCode()))
                            .findFirst().ifPresent(point -> {
                                EffectivePermission candidate = new EffectivePermission(
                                        point.code(), point.module(), point.action(), grant.scope(),
                                        membership.roleCode());
                                merged.merge(point.code(), candidate, AuthorizationService::wider);
                            });
                }
            });
        }
        return List.copyOf(merged.values());
    }

    /** 目录-自证一致性（FR-M02 验收点①：目录与我的权限一致，机检口径）。 */
    public boolean consistentWithCatalog(String username) {
        List<String> catalogCodes = catalog.all().stream().map(PermissionPoint::code).toList();
        return effectivePermissions(username).stream()
                .allMatch(e -> catalogCodes.contains(e.permissionCode()));
    }

    /**
     * 受保护请求判定（功能权限＋数据范围）——**无项目上下文**口径。
     *
     * <p>fail-closed（2026-12-08 治理批修正）：无项目上下文时**只认全局角色**。
     * 项目级角色必须带项目上下文才生效——否则无法确认它适用于哪个项目，
     * 放行即跨项目越权（原实现用全量视图，任何项目的角色都会在此放行）。
     *
     * <p>任一维度不过即整体拒绝；拒绝时 DataScope 为 null（调用方不得据 scope 推断存在性）。
     */
    public Decision authorize(String username, String permissionCode) {
        return authorize(username, permissionCode, null);
    }

    /**
     * 受保护请求判定（带项目上下文）。
     *
     * <p>口径：只认该成员在**该项目**的分配＋全局分配；其他项目的分配不生效
     * （禁跨项目越权）。{@code projectCode} 为 null 时同无项目上下文口径（只认全局）。
     */
    public Decision authorize(String username, String permissionCode, String projectCode) {
        for (EffectivePermission effective : effectivePermissions(username, projectCode)) {
            if (effective.permissionCode().equals(permissionCode)) {
                return Decision.allow(effective.scope(), effective.viaRole());
            }
        }
        return Decision.deny();
    }

    /** authorize 的抛异常形态（接口/导出链路的统一拒绝路径）。 */
    public void authorizeOrThrow(String username, String permissionCode) throws AccessDeniedException {
        authorizeOrThrow(username, permissionCode, null);
    }

    /** authorize 的抛异常形态（带项目上下文）。 */
    public void authorizeOrThrow(String username, String permissionCode, String projectCode)
            throws AccessDeniedException {
        if (!authorize(username, permissionCode, projectCode).allowed()) {
            throw new AccessDeniedException();
        }
    }

    /** 数据范围并集（全量项目若无则组织，以此类推；防窄掩蔽宽）。 */
    private static EffectivePermission wider(EffectivePermission left, EffectivePermission right) {
        DataScope wider = left.scope().ordinal() <= right.scope().ordinal() ? left.scope() : right.scope();
        return wider == left.scope() ? left : right;
    }
}
