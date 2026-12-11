package cn.hermitix.pmp;

import cn.hermitix.pmp.access.AuthorizationService;
import cn.hermitix.pmp.access.AuthorizationService.AccessDeniedException;
import cn.hermitix.pmp.access.AuthorizationService.DataScope;
import cn.hermitix.pmp.access.AuthorizationService.Decision;
import cn.hermitix.pmp.access.AuthorizationService.EffectivePermission;
import cn.hermitix.pmp.access.AuthorizationService.PermissionPoint;
import java.util.ArrayList;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 权限与授权 API（AUTH-03 切片；契约与原型 m02-01/02/03 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/access/catalog —— 权限点目录（只读＋检索 keyword，按模块分组输入）；</li>
 *   <li>GET  /api/v1/access/my-permissions —— 我的权限自证视图（与目录一致，FR-M02 验收点①）；</li>
 *   <li>POST /api/v1/access/authorize —— 受保护请求判定；无权限 403 统一消息（禁区分不存在/无授权）。</li>
 * </ul>
 *
 * <p>演示数据说明：当前用内存端口＋种子（组织/角色/授权）；持久化按 Q1 排期随切片替换，
 * 接口契约不变。会话身份从 Authorization 头解析（与 AuthController 同一约定），
 * 未带会话时 authorize 一律 403（fail-closed：禁匿名放行）。
 */
@RestController
@RequestMapping("/api/v1/access")
public class AccessController {
    private final AccessSeed seed = new AccessSeed();
    private final AuthorizationService service;
    private final AuthController authController;

    public AccessController(AuthController authController) {
        this.authController = authController;
        this.service = new AuthorizationService(seed, seed, seed);
    }

    AccessSeed accessSeed() {
        return seed;
    }

    /**
     * 功能权限判定（供其他控制器复用；M02 判定真源）。
     *
     * <p>口径（2026-12-08 治理批）：无项目上下文时**只认全局角色**（fail-closed）——
     * 用例域等**全局数据域**的端点无项目维度，故其接口侧判定走全局视图；项目级角色
     * 需带项目上下文才生效（跨项目越权已修，见阶段总结 §113）。
     */
    public Decision decide(String user, String permissionCode) {
        return service.authorize(user, permissionCode);
    }

    /**
     * 功能权限判定（带项目上下文；供带项目维度的业务域使用）。
     *
     * <p>口径（2026-12-08 治理批）：项目视图＝该项目分配＋全局分配；{@code projectCode} 为 null 时
     * 只认全局角色（fail-closed，项目级角色需带项目上下文才生效）。
     */
    public Decision decide(String user, String permissionCode, String projectCode) {
        return service.authorize(user, permissionCode, projectCode);
    }

    /** 幂等种子（应用就绪且目录为空时写入演示权限目录与授权）。 */
    @EventListener(ApplicationReadyEvent.class)
    public void seedIfEmpty() {
        if (seed.all().isEmpty()) {
            seed.seedDemo();
        }
    }

    /** 内存端口＋种子（开发态/测试夹具；生产持久化实现另行落地）。 */
    static final class AccessSeed implements AuthorizationService.CatalogPort,
            AuthorizationService.RolePort, AuthorizationService.GrantPort,
            AuthorizationService.MemberWritePort {
        private final List<PermissionPoint> points = new ArrayList<>();
        private final List<AuthorizationService.Role> roles = new ArrayList<>();
        private final List<AuthorizationService.RoleGrant> grants = new ArrayList<>();
        private final List<AuthorizationService.MemberRole> members = new ArrayList<>();
        private final Map<String, String> tokenUsers = new LinkedHashMap<>();

        @Override
        public void addMemberRole(String username, String roleCode, String projectCode) {
            // 空角色码不写入（2026-12-08 治理批修真实缺陷）：空角色码会污染角色真源，
            // 且使后续任何授权写入在 m.roleCode().equals(...) 处 NPE。无角色码＝无角色可授。
            if (roleCode == null || roleCode.isBlank()) {
                return;
            }
            // 幂等：同 username+roleCode+projectCode 已生效则跳过
            boolean exists = members.stream().anyMatch(m -> m.username().equals(username)
                    && roleCode.equals(m.roleCode()) && m.revokedAt() == null
                    && java.util.Objects.equals(m.projectCode(), projectCode));
            if (!exists) {
                members.add(new AuthorizationService.MemberRole(username, roleCode,
                        Instant.now(), null, projectCode));
            }
        }

        @Override
        public void revokeMemberRole(String username, String roleCode, String projectCode) {
            for (int i = 0; i < members.size(); i++) {
                AuthorizationService.MemberRole m = members.get(i);
                if (m.username().equals(username) && m.roleCode().equals(roleCode)
                        && m.revokedAt() == null
                        && java.util.Objects.equals(m.projectCode(), projectCode)) {
                    members.set(i, new AuthorizationService.MemberRole(m.username(),
                            m.roleCode(), m.effectiveAt(), Instant.now(), m.projectCode()));
                }
            }
        }

        @Override
        public void revokeMemberRolesInProject(String username, String projectCode) {
            // 撤销该成员在指定项目下的**全部分配角色**（移出成员时用）——
            // 禁硬编码角色码（否则与实际分配不一致时权限残留，真实缺陷）。
            for (int i = 0; i < members.size(); i++) {
                AuthorizationService.MemberRole m = members.get(i);
                if (m.username().equals(username) && m.revokedAt() == null
                        && projectCode != null && projectCode.equals(m.projectCode())) {
                    members.set(i, new AuthorizationService.MemberRole(m.username(),
                            m.roleCode(), m.effectiveAt(), Instant.now(), m.projectCode()));
                }
            }
        }

        @Override
        public List<PermissionPoint> all() {
            return List.copyOf(points);
        }

        @Override
        public List<AuthorizationService.Role> roles() {
            return List.copyOf(roles);
        }

        @Override
        public java.util.Optional<AuthorizationService.Role> find(String code) {
            return roles.stream().filter(r -> r.code().equals(code)).findFirst();
        }

        @Override
        public List<AuthorizationService.RoleGrant> grantsOf(String roleCode) {
            return grants.stream().filter(g -> g.roleCode().equals(roleCode)).toList();
        }

        @Override
        public List<AuthorizationService.MemberRole> rolesOf(String username) {
            return members.stream().filter(m -> m.username().equals(username)).toList();
        }

        @Override
        public List<AuthorizationService.MemberRole> rolesOf(String username, String projectCode) {
            // 项目视图：该项目内的分配＋全局分配（平台级角色对任何项目成立）
            return members.stream().filter(m -> m.username().equals(username)
                    && m.inProject(projectCode)).toList();
        }

        void seedDemo() {
            points.add(new PermissionPoint("case:read", "case", "read", "用例", "查看用例"));
            points.add(new PermissionPoint("case:write", "case", "write", "用例", "维护用例"));
            // 缺陷域权限点（2026-12-08 治理批：权限点目录按「模块命名空间:动作」逐域扩展，
            // 与缺陷域接口侧判定配套——禁「目录有、判定无」的半截口径）
            points.add(new PermissionPoint("defect:read", "defect", "read", "缺陷", "查看缺陷"));
            points.add(new PermissionPoint("defect:write", "defect", "write", "缺陷", "维护缺陷"));
            points.add(new PermissionPoint("plan:read", "plan", "read", "计划", "查看计划"));
            points.add(new PermissionPoint("plan:write", "plan", "write", "计划", "维护计划"));
            points.add(new PermissionPoint("release:read", "release", "read", "发布", "查看发布"));
            points.add(new PermissionPoint("release:write", "release", "write", "发布", "维护发布"));
            points.add(new PermissionPoint("collab:read", "collab", "read", "协作", "查看协作数据"));
            points.add(new PermissionPoint("collab:write", "collab", "write", "协作", "维护协作数据"));
            points.add(new PermissionPoint("portfolio:read", "portfolio", "read", "组合", "查看所辖项目组合总览"));
            points.add(new PermissionPoint("openintegration:read", "openintegration", "read", "开放集成", "查看API密钥清单"));
            points.add(new PermissionPoint("openintegration:write", "openintegration", "write", "开放集成", "签发密钥与Webhook投递"));
            points.add(new PermissionPoint("openapi:export", "openapi", "export", "开放API", "导出开放API清单"));
            points.add(new PermissionPoint("accesspolicy:read", "accesspolicy", "read", "访问策略", "查看访问策略与命中"));
            points.add(new PermissionPoint("accesspolicy:write", "accesspolicy", "write", "访问策略", "定义策略与评估"));
            points.add(new PermissionPoint("scheduler:write", "scheduler", "write", "调度", "执行节点注册认领与回执"));
            points.add(new PermissionPoint("delivery:read", "delivery", "read", "交付投递", "查看送达计数"));
            points.add(new PermissionPoint("delivery:write", "delivery", "write", "交付投递", "投递与已读回执"));
            points.add(new PermissionPoint("layout:read", "layout", "read", "布局", "查看工作台布局"));
            points.add(new PermissionPoint("layout:write", "layout", "write", "布局", "保存与重置工作台布局"));
            points.add(new PermissionPoint("notification:read", "notification", "read", "通知", "查看通知列表"));
            points.add(new PermissionPoint("notification:write", "notification", "write", "通知", "发送通知与已读回执"));
            points.add(new PermissionPoint("casereview:read", "casereview", "read", "用例评审", "查看用例评审状态"));
            points.add(new PermissionPoint("casereview:write", "casereview", "write", "用例评审", "提交用例评审与导入用例"));
            points.add(new PermissionPoint("casereview:decide", "casereview", "decide", "用例评审", "用例评审通过或驳回"));
            points.add(new PermissionPoint("automation:read", "automation", "read", "自动化", "查看自动化脚本版本与执行"));
            points.add(new PermissionPoint("automation:write", "automation", "write", "自动化", "维护自动化脚本与执行转缺陷"));
            points.add(new PermissionPoint("stub:read", "stub", "read", "挡板", "查看挡板匹配规则"));
            points.add(new PermissionPoint("stub:write", "stub", "write", "挡板", "注册挡板与运行态热加载"));
            points.add(new PermissionPoint("performance:read", "performance", "read", "性能", "查看性能演练记录"));
            points.add(new PermissionPoint("performance:write", "performance", "write", "性能", "维护性能脚本与发起演练"));
            points.add(new PermissionPoint("uitest:read", "uitest", "read", "UI", "查看UI用例版本与执行"));
            points.add(new PermissionPoint("uitest:write", "uitest", "write", "UI", "维护UI用例与执行基线"));
            points.add(new PermissionPoint("security:read", "security", "read", "安全", "查看安全用例版本与证据"));
            points.add(new PermissionPoint("security:write", "security", "write", "安全", "维护安全用例与挂证据"));
            points.add(new PermissionPoint("datafactory:read", "datafactory", "read", "数据工厂", "查看数据行与取值池"));
            points.add(new PermissionPoint("datafactory:write", "datafactory", "write", "数据工厂", "登记造数脚本与领取租约"));
            points.add(new PermissionPoint("chaos:read", "chaos", "read", "混沌", "查看混沌演练记录"));
            points.add(new PermissionPoint("chaos:write", "chaos", "write", "混沌", "创建场景与注入演练"));
            points.add(new PermissionPoint("ops:read", "ops", "read", "运维", "查看运维值班事件"));
            points.add(new PermissionPoint("ops:write", "ops", "write", "运维", "维护运维资源与处置事件"));
            points.add(new PermissionPoint("trace:read", "trace", "read", "追溯", "查看追溯矩阵与检索"));
            points.add(new PermissionPoint("trace:write", "trace", "write", "追溯", "登记追溯意见"));
            points.add(new PermissionPoint("precision:read", "precision", "read", "精准", "查看精准推荐"));
            points.add(new PermissionPoint("precision:write", "precision", "write", "精准", "生成精准推荐"));
            points.add(new PermissionPoint("precision:adopt", "precision", "adopt", "精准", "采纳驳回或标陈旧推荐"));
            points.add(new PermissionPoint("review:read", "review", "read", "评审", "查看评审单与意见"));
            points.add(new PermissionPoint("review:write", "review", "write", "评审", "发起评审与登记意见"));
            points.add(new PermissionPoint("review:decide", "review", "decide", "评审", "评审通过或驳回"));
            points.add(new PermissionPoint("charter:read", "charter", "read", "立项", "查看立项与干系人"));
            points.add(new PermissionPoint("charter:write", "charter", "write", "立项", "维护立项与里程碑"));
            points.add(new PermissionPoint("charter:stakeholder", "charter", "stakeholder", "立项", "登记干系人影响引用"));
            points.add(new PermissionPoint("requirement:read", "requirement", "read", "需求", "查看需求与基线"));
            points.add(new PermissionPoint("requirement:write", "requirement", "write", "需求", "维护需求与基线"));
            points.add(new PermissionPoint("requirement:review", "requirement", "review", "需求", "评审设计基线"));
            points.add(new PermissionPoint("knowledge:read", "knowledge", "read", "知识", "检索知识文档"));
            points.add(new PermissionPoint("knowledge:write", "knowledge", "write", "知识", "沉淀知识与经验"));
            points.add(new PermissionPoint("knowledge:share", "knowledge", "share", "知识", "创建并解析分享引用"));
            points.add(new PermissionPoint("artifact:read", "artifact", "read", "制品", "查看制品清单"));
            points.add(new PermissionPoint("artifact:write", "artifact", "write", "制品", "上传维护制品"));
            points.add(new PermissionPoint("artifact:download", "artifact", "download", "制品", "签发令牌并下载制品"));
            points.add(new PermissionPoint("audit:read", "audit", "read", "审计", "查看审计日志"));
            points.add(new PermissionPoint("audit:purge", "audit", "purge", "审计", "清理审计日志"));
            points.add(new PermissionPoint("approval:read", "approval", "read", "审批", "查看审批待办"));
            points.add(new PermissionPoint("approval:write", "approval", "write", "审批", "批准或驳回审批事项"));
            points.add(new PermissionPoint("risk:read", "risk", "read", "风险", "查看风险登记与评估"));
            points.add(new PermissionPoint("risk:write", "risk", "write", "风险", "登记评估升级与归档风险"));
            points.add(new PermissionPoint("report:export", "report", "export", "报告", "导出报告"));
            points.add(new PermissionPoint("org:manage", "org", "manage", "组织", "组织管理"));
            roles.add(new AuthorizationService.Role("qa-lead", "测试组长", DataScope.PROJECT, true));
            roles.add(new AuthorizationService.Role("org-admin", "组织管理员", DataScope.ORG, true));
            // 平台管理员（原型 m02-01 角色名）：演示账号需跨域组织操作能力（建项目／加成员／移出成员），
            // 组织域写端点接入 org:manage 判定后由该角色授权——不改 qa-lead 的测试组长语义。
            roles.add(new AuthorizationService.Role("platform-admin", "平台管理员", DataScope.ALL, true));
            // 种子用 EPOCH 起效：服务构造时钟冻结在先，若用 Instant.now() 写入会使
            // effectiveAt > service.now → 演示授权全部「未到批准时效」而不生效（本批实测症状）。
            // 演示数据语义＝自始有效；真实授权由审批流切片按事件写入。
            java.time.Instant seedFrom = java.time.Instant.EPOCH;
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "case:read", DataScope.PROJECT, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "case:write", DataScope.PROJECT, seedFrom, null));
            // qa-lead 增缺陷域授权（测试组长管缺陷合理；否则缺陷域接口侧判定会拒演示账号）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "defect:read", DataScope.PROJECT, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "defect:write", DataScope.PROJECT, seedFrom, null));
            // qa-lead 增计划域授权（测试组长订计划合理；否则计划域接口侧判定会拒演示账号）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "plan:read", DataScope.PROJECT, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "plan:write", DataScope.PROJECT, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("org-admin", "org:manage", DataScope.ORG, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "org:manage", DataScope.ALL, seedFrom, null));
            // platform-admin 增审计域授权（审计属 L0 平台层治理职责；FR-M03「支持按权限查询和按合法范围清理」）
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "audit:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "audit:purge", DataScope.ALL, seedFrom, null));
            // qa-lead 增审批待办查看权（测试组长需看待办；审批可见性按「成员 ∪ 有权限」并集口径）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "approval:read", DataScope.ALL, seedFrom, null));
            // qa-lead 增审批决定权（测试组长审批合理；FR-M02 接口侧 approval:write 判定）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "approval:write", DataScope.ALL, seedFrom, null));
            // qa-lead 增风险域授权（测试工程师登记/评估/升级/归档风险合理；FR-M02 接口侧判定）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "risk:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "risk:write", DataScope.ALL, seedFrom, null));
            // qa-lead 增协作域授权（测试组长参与协作合理；否则协作域接口侧判定会拒演示账号）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "collab:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "collab:write", DataScope.ALL, seedFrom, null));
            // qa-lead 增制品域授权（测试工程师上传/分发测试制品合理；否则制品域接口侧判定会拒演示账号）
            // qa-lead 增知识域授权（测试工程师沉淀经验合理；FR-M25 知识与经验）
            // qa-lead 增需求域授权（测试工程师做需求追溯与维护合理；FR-M06）
            // qa-lead 增立项域授权（测试工程师维护立项与干系人合理；FR-M06）
            // qa-lead 增评审域授权（测试工程师发起评审与登记意见合理）
            // qa-lead 增精准域授权（测试工程师生成推荐合理）
            // qa-lead 增追溯域授权（测试工程师做需求—用例—缺陷追溯合理；FR-M19）
            // qa-lead 增运维域授权（测试工程师查看事件与维护诊断资源合理；FR-M17）
            // qa-lead 增混沌域授权（测试工程师执行故障注入演练合理；混沌归 M17 运维值班）
            // qa-lead 增数据工厂授权（测试工程师生成测试数据合理；FR-M12 造数）
            // qa-lead 增性能/UI/安全域授权（测试工程师执行对应专项测试合理）
            // qa-lead 增用例评审/自动化/挡板域授权（FR-M10 版本与评审＋FR-M16 挡板联调）
            // qa-lead 增交付投递/布局/通知域授权（FR-M30 布局自定义＋通知/送达个人域读写）
            // qa-lead 增访问策略/调度域授权（平台层策略运维＋执行平面调度回执）
            // qa-lead 增组合/开放集成/开放API域授权（最后一批未接控制器）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "portfolio:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "openintegration:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "openintegration:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "openapi:export", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "accesspolicy:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "accesspolicy:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "scheduler:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "delivery:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "delivery:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "layout:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "layout:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "notification:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "notification:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "casereview:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "casereview:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "casereview:decide", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "automation:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "automation:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "stub:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "stub:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "performance:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "performance:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "uitest:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "uitest:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "security:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "security:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "datafactory:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "datafactory:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "chaos:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "chaos:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "ops:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "ops:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "trace:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "trace:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "precision:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "precision:write", DataScope.ALL, seedFrom, null));
            // 推荐处置（采纳/驳回/标陈旧）属决策动作（FR-M24「记录采纳结果」）→ platform-admin 持有
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "precision:adopt", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "review:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "review:write", DataScope.ALL, seedFrom, null));
            // 评审通过／驳回属关键状态变更（需求文档「管理闭环…关键状态变更有权限与留痕」）→ platform-admin 持有
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "review:decide", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "charter:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "charter:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "charter:stakeholder", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "requirement:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "requirement:write", DataScope.ALL, seedFrom, null));
            // 设计评审属经理/负责人级动作 → platform-admin 持有（与「提交设计基线」的维护权分权）
            grants.add(new AuthorizationService.RoleGrant("platform-admin", "requirement:review", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "knowledge:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "knowledge:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "knowledge:share", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "artifact:read", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "artifact:write", DataScope.ALL, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "artifact:download", DataScope.ALL, seedFrom, null));
            // qa-lead 增发布域授权（测试组长管发布合理；否则发布域接口侧判定会拒演示账号）
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "release:read", DataScope.PROJECT, seedFrom, null));
            grants.add(new AuthorizationService.RoleGrant("qa-lead", "release:write", DataScope.PROJECT, seedFrom, null));
            members.add(new AuthorizationService.MemberRole("zhangqm", "qa-lead", seedFrom, null));
            // 演示账号兼任平台管理员（组织域写操作主体）
            members.add(new AuthorizationService.MemberRole("zhangqm", "platform-admin", seedFrom, null));
            members.add(new AuthorizationService.MemberRole("lisi", "org-admin", seedFrom, null));
        }
    }

    public record CatalogResponse(List<Map<String, Object>> items, int total) {
    }

    public record MyPermissionsResponse(List<Map<String, Object>> items, boolean consistentWithCatalog) {
    }

    /** 项目上下文（可选）：传则按该项目视图判定（禁跨项目越权）。 */
    public record AuthorizeRequest(String permission, String projectCode) {
    }

    public record AuthorizeResponse(boolean allowed, String scope, String message) {
    }

    @GetMapping("/catalog")
    public CatalogResponse catalog(@RequestParam(value = "keyword", required = false) String keyword) {
        List<Map<String, Object>> items = service.search(keyword).stream().map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", p.code());
            row.put("module", p.module());
            row.put("action", p.action());
            row.put("scopeLabel", p.scopeLabel());
            row.put("description", p.description());
            return row;
        }).toList();
        return new CatalogResponse(items, items.size());
    }

    /**
     * 我的权限自证视图。
     *
     * <p>口径（2026-12-08 治理批）：不传 project 时为**全量视图**（该账号在所有项目的
     * 分配＋全局分配）；传 project 时为**项目视图**（该项目分配＋全局分配，禁跨项目可见）。
     */
    @GetMapping("/my-permissions")
    public ResponseEntity<?> myPermissions(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam(value = "project", required = false) String projectCode) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        List<EffectivePermission> effective = projectCode == null
                ? service.effectivePermissions(user)
                : service.effectivePermissions(user, projectCode);
        List<Map<String, Object>> items = effective.stream().map(e -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("permission", e.permissionCode());
            row.put("module", e.module());
            row.put("action", e.action());
            row.put("scope", e.scope().label());
            row.put("viaRole", e.viaRole());
            return row;
        }).toList();
        return ResponseEntity.ok(new MyPermissionsResponse(items, service.consistentWithCatalog(user)));
    }

    @PostMapping("/authorize")
    public ResponseEntity<?> authorize(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody AuthorizeRequest request) {
        String user = authController.currentUser(header);
        // fail-closed：无会话一律拒绝（禁匿名放行）；消息与无权限完全同款（禁探活）
        // 项目上下文透传：传 projectCode 则按该项目视图判定（禁跨项目越权）；
        // 不传则只认全局角色（fail-closed，项目级角色需带项目上下文）
        Decision decision = user == null
                ? Decision.deny()
                : service.authorize(user, request.permission(), request.projectCode());
        if (!decision.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new AuthorizeResponse(false, null, "无权限执行该操作"));
        }
        return ResponseEntity.ok(new AuthorizeResponse(true, decision.scope().label(), "ok"));
    }
}
