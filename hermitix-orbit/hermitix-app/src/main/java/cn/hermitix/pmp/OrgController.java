package cn.hermitix.pmp;

import cn.hermitix.pmp.org.OrganizationService;
import cn.hermitix.pmp.org.OrganizationService.MemberAssignment;
import cn.hermitix.pmp.org.OrganizationService.MemberOperationException;
import cn.hermitix.pmp.org.OrganizationService.Organization;
import cn.hermitix.pmp.org.OrganizationService.Project;
import cn.hermitix.pmp.org.OrganizationService.ProjectStatus;
import cn.hermitix.pmp.org.OrganizationService.ProjectView;
import cn.hermitix.pmp.org.OrganizationService.Repository;
import cn.hermitix.pmp.org.OrganizationService.Visibility;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 组织与项目 API（CORE-01 切片；契约与原型 m01-05/06/07 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/orgs/projects —— 项目列表（按成员裁剪；非成员不得见条目）；</li>
 *   <li>POST /api/v1/orgs/projects —— 创建项目（创建者即负责人＋首个成员）；</li>
 *   <li>GET  /api/v1/orgs/projects/{code} —— 项目空间壳视图（非成员 404 同款不泄露）；</li>
 *   <li>POST /api/v1/orgs/projects/{code}/members —— 添加成员；DELETE 同路径移出。</li>
 * </ul>
 *
 * <p>反例口径：非成员的项目详情一律 404（与「不存在」同款——禁 403 区分）；
 * 成员操作失败按领域 Reason 映射 409（重复加入）／404（成员不存在）。
 */
@RestController
@RequestMapping("/api/v1/orgs")
public class OrgController {
    private final InMemoryOrgRepository memoryRepository = new InMemoryOrgRepository();
    private final OrganizationService.Repository repository;
    private final OrganizationService service;
    private final AuthController authController;
    /** M02 授权端口（成员角色真源；供成员明细透出项目内角色码）。 */
    private final AccessController accessController;

    public OrgController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<OrganizationService.Repository> jpaRepo,
            AccessController accessController) {
        this.authController = authController;
        this.accessController = accessController;
        // M02 成员×角色落地由 M02 切片扩展承接（本片只记录事实；演示期 no-op）
        // 先种子后建服务：OrganizationService 构造时钟冻结优先——迟于构造写入的成员数据
        // 会因 joinedAt > service.now 判「未生效」（S2 同根缺陷的第一次复发，见阶段总结坑记录）。
        // 根治口径＝种子数据一律 EPOCH 自始有效＋构造顺序先种子后服务。
        OrganizationService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
        this.service = new OrganizationService(this.repository, new OrganizationService.MemberRolePort() {
            @Override
            public void onMemberAdded(String projectCode, String username, String roleCode) {
                // M02-M01 联动：成员加入项目即授项目角色（角色码＋项目维度一并落地）
                accessController.accessSeed().addMemberRole(username, roleCode, projectCode);
            }

            @Override
            public void onMemberRemoved(String projectCode, String username) {
                // M02-M01 联动：成员移除即撤销**该成员在该项目**的全部分配角色。
                // 2026-12-08 治理批修真实缺陷：原实现硬编码撤销 "PROJECT_MEMBER"，
                // 与加入时实际分配的 roleCode 不一致时**该角色权限残留**（撤销了错的角色）。
                accessController.accessSeed().revokeMemberRolesInProject(username, projectCode);
            }
        });
    }

    /**
     * 生效仓访问口（跨域只读消费同源用）——返回**服务实际使用的仓**（jpa 开启时为持久化仓，
     * 缺省为内存仓），不是私内存仓。
     *
     * <p>2026-12-08 治理批修正：原实现返回私内存仓，与服务所用 {@code repository} 是两份存储——
     * jpa 模式下跨域消费者读到的是空私仓（同源承诺落空）。禁再以私仓充当真源。
     */
    OrganizationService.Repository orgRepository() {
        return repository;
    }

    /**
     * 当前账号可见项目码集合（2026-12-08 治理批新增：供发布域等跨域消费者做条目裁剪）。
     *
     * <p>口径（FR-M01）：非成员不见条目——可见项目＝当前账号在册的项目；
     * {@code OrganizationService} 非 Spring bean（由本控制器手工构建），故经此口对外提供。
     */
    java.util.Set<String> visibleProjectCodes(String username) {
        return service.projects(username, null).stream()
                .map(OrganizationService.Project::code)
                .collect(java.util.stream.Collectors.toSet());
    }

    /**
     * 功能权限判定（FR-M02 接口侧：路由／按钮／接口／导出四方拒绝的统一依据）。
     *
     * <p>口径：组织域**读**走条目裁剪（FR-M01：非成员不见条目），不需功能权限点；
     * **写**（建项目／加成员／移出成员）属组织管理，需 {@code org:manage}。
     * 无权限统一 403＋统一文案（与 M02 授权端点、用例域、缺陷域同款）。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

static final class InMemoryOrgRepository implements Repository {
        private final List<Organization> orgs = new ArrayList<>();
        private final Map<String, Project> projects = new LinkedHashMap<>();
        private final Map<String, List<MemberAssignment>> members = new LinkedHashMap<>();

        @Override
        public List<Organization> organizations() {
            return List.copyOf(orgs);
        }

        @Override
        public List<Project> projects() {
            return List.copyOf(projects.values());
        }

        @Override
        public List<MemberAssignment> members(String projectCode) {
            return List.copyOf(members.getOrDefault(projectCode, List.of()));
        }

        @Override
        public void addOrganization(Organization organization) {
            orgs.add(organization);
        }

        @Override
        public void addProject(Project project) {
            projects.put(project.code(), project);
        }

        @Override
        public void addMember(MemberAssignment assignment) {
            members.computeIfAbsent(assignment.projectCode(), k -> new ArrayList<>()).add(assignment);
        }

        @Override
        public void updateMember(MemberAssignment assignment) {
            List<MemberAssignment> list = members.get(assignment.projectCode());
            if (list == null) {
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                MemberAssignment current = list.get(i);
                if (current.username().equals(assignment.username()) && current.leftAt() == null) {
                    list.set(i, assignment);
                    return;
                }
            }
        }

        @Override
        public Optional<Project> findProject(String code) {
            return Optional.ofNullable(projects.get(code));
        }

        /** 幂等种子（空库时）。 */
        void seedDemo() {
            if (!orgs.isEmpty()) {
                return;
            }
            orgs.add(new Organization("hop", "合辟平台"));
            orgs.add(new Organization("retail", "零售线"));
            Instant seedFrom = Instant.EPOCH;  // 自始有效（时效型种子禁插值当前时刻）
            projects.put("p1", new Project("p1", "hop", "智慧园区一期", "zhangqm", ProjectStatus.ACTIVE));
            projects.put("p2", new Project("p2", "retail", "零售中台改造", "lisi", ProjectStatus.ACTIVE));
            members.put("p1", new ArrayList<>(List.of(new MemberAssignment("p1", "zhangqm", seedFrom, null))));
            members.put("p2", new ArrayList<>(List.of(new MemberAssignment("p2", "lisi", seedFrom, null))));
        }
    }

    public record CreateProjectRequest(String orgCode, String code, String name) {
    }

    public record AddMemberRequest(String username, String roleCode) {
    }

    @GetMapping("/projects")
    public ResponseEntity<?> projects(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam(value = "org", required = false) String orgCode) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        List<Map<String, Object>> items = service.projects(user, orgCode).stream().map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", p.code());
            row.put("orgCode", p.orgCode());
            row.put("name", p.name());
            row.put("owner", p.owner());
            row.put("status", p.status().label());
            row.put("memberCount", service.members(p.code()).size());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/projects")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateProjectRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        // 功能权限判定（FR-M02 接口侧）：组织写操作需 org:manage
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "org:manage");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Project project = service.createProject(request.orgCode(), request.code(), request.name(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", project.code(), "name", project.name(), "owner", project.owner()));
        } catch (MemberOperationException failure) {
            // 组织不存在即拒（409 统一，不区分组织名细节）
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "组织不存在或项目编码已占用"));
        }
    }

    @GetMapping("/projects/{code}")
    public ResponseEntity<?> space(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        ProjectView view = service.view(code, user);
        if (view.visibility() != Visibility.VISIBLE) {
            // 反例核心：非成员与不存在同款 404（禁 403 泄露存在性）
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "对象不存在"));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", view.project().code());
        body.put("name", view.project().name());
        body.put("owner", view.project().owner());
        body.put("members", view.members().stream().map(m -> m.username()).toList());
        // 成员明细（2026-12-08 治理批新增）：加入时间与在册状态的真源透出
        // ——members 仅给账号，丢弃 joinedAt/退出事实，成员列表页无法呈现。
        // 保留 members（字符串数组）向后兼容；memberDetails 为新增对象数组。
        List<Map<String, Object>> details = new ArrayList<>();
        for (MemberAssignment assignment : service.allMembers(code)) {
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("username", assignment.username());
            member.put("joinedAt", assignment.joinedAt());
            member.put("active", assignment.activeAt(Instant.now()));
            // 该成员在**本项目**的有效角色码（M02 真源；2026-12-08 治理批——角色已带项目维度）
            List<String> roleCodes = new ArrayList<>();
            for (cn.hermitix.pmp.access.AuthorizationService.MemberRole role
                    : accessController.accessSeed().rolesOf(assignment.username(), code)) {
                if (role.effectiveAt(Instant.now())) {
                    roleCodes.add(role.roleCode());
                }
            }
            member.put("roleCodes", roleCodes);
            details.add(member);
        }
        body.put("memberDetails", details);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/projects/{code}/members")
    public ResponseEntity<?> addMember(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody AddMemberRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        // 功能权限判定（FR-M02 接口侧）：组织写操作需 org:manage
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "org:manage");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.addMember(code, request.username(), request.roleCode());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("projectCode", code, "username", request.username()));
        } catch (MemberOperationException failure) {
            if (failure.reason() == MemberOperationException.Reason.ALREADY_MEMBER) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "成员已在项目中"));
            }
            // 项目不存在与成员不存在同款 404（禁区分）
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "对象不存在"));
        }
    }

    @PostMapping("/projects/{code}/members/{username}/leave")
    public ResponseEntity<?> removeMember(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("username") String username) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "会话无效或已过期"));
        }
        // 功能权限判定（FR-M02 接口侧）：组织写操作需 org:manage
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "org:manage");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.removeMember(code, username);
            return ResponseEntity.noContent().build();
        } catch (MemberOperationException failure) {
            if (failure.reason() == MemberOperationException.Reason.LAST_OWNER_CANNOT_LEAVE) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "最后一名负责人不能退出"));
            }
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "对象不存在"));
        }
    }
}
