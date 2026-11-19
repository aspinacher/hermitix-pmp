package tasks

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	inethttp "net/http"
	"os"
	"path/filepath"
	"strings"

	inthttp "hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// 第四批业务断言：平台级小域——RBAC 与部门字典、插件市场、审计保留、本地化。
// 对齐 tools/scripts/tools/smoke_rbac.py / smoke_market.py / smoke_audit.py / smoke_locale.py。

// runPlatformChecks 跑第四批。
func runPlatformChecks(c *Checks) {
	runRbacChecks(c)
	runAuditChecks(c)
	runLocaleChecks(c)
	runMarketChecks(c)
}

// ---------- RBAC 与部门字典 ----------

func runRbacChecks(c *Checks) {
	report.Header("RBAC 与部门")

	c.postExpect("POST /api/v1/users（qa01）", "/api/v1/users", map[string]any{
		"username": c.entity("rbac.qaUser"), "password": c.entity("rbac.qaPassword"),
		"nickname": c.entity("rbac.qaNickname"),
		"email":    c.entity("rbac.qaEmail"), "roles": []any{},
	}, 0)

	roles := c.expectList("GET /api/v1/roles", c.get("/api/v1/roles"), 0)
	hasBuiltin := false
	for _, r := range roles {
		if r["builtin"] == true {
			hasBuiltin = true
		}
	}
	c.truthy("内置角色已种入", hasBuiltin, fmt.Sprintf("共 %d 个角色", len(roles)))

	tree := c.getExpect("GET /api/v1/permissions", "/api/v1/permissions", 0)
	c.truthy("权限点树来自插件清单", len(tree) > 0, fmt.Sprintf("%v", tree))

	role := c.postAcceptAny("POST /api/v1/roles", "/api/v1/roles", map[string]any{
		"code": c.entity("rbac.roleCode"), "name": c.entity("rbac.roleName"),
		"description": c.entity("rbac.roleDescription"),
	}, 0, 1005) // 1005 = 已存在（重复跑时的合法结果，见 postAcceptAny）
	roleID := numberValue(role["id"])
	if roleID <= 0 {
		for _, r := range roles {
			if r["code"] == c.entity("rbac.roleCode") {
				roleID = numberValue(r["id"])
			}
		}
	}
	if roleID <= 0 {
		return
	}

	c.postExpect("POST /api/v1/roles/{id}/permissions", fmt.Sprintf("/api/v1/roles/%d/permissions", roleID),
		map[string]any{"permissionCodes": []any{c.entity("rbac.viewPermission")}}, 0)

	var builtinID int64
	for _, r := range roles {
		if r["builtin"] == true {
			builtinID = numberValue(r["id"])
			break
		}
	}
	if builtinID > 0 {
		// 内置角色不允许改授权——预期失败（1006）
		resp, err := c.client.PostJSON(c.base+fmt.Sprintf("/api/v1/roles/%d/permissions", builtinID),
			map[string]any{"permissionCodes": []any{c.entity("rbac.viewPermission")}}, c.auth())
		code := -1
		if err == nil {
			code = httpCode(resp)
		}
		c.truthy("内置角色拒绝改授权（1006）", code == 1006, fmt.Sprintf("code=%d", code))
	}

	// 自定义角色勾的权限点必须真的生效（内Key合并清单 roleGrants 与库里的 sys_role_permission）
	c.postExpect("POST /api/v1/users（qa-lead）", "/api/v1/users", map[string]any{
		"username": "qa-lead", "password": c.entity("rbac.qaPassword"), "nickname": "负责人",
		"roles": []any{c.entity("rbac.roleCode")},
	}, 0)
	lead := c.probeLogin(map[string]any{"username": "qa-lead", "password": c.entity("rbac.qaPassword")})
	leadToken := stringValue(lead.Data["accessToken"])
	c.truthy("自定义角色的用户可以登录", leadToken != "", fmt.Sprintf("code=%d", lead.Code))
	if leadToken == "" {
		return
	}

	casesResp, err := c.client.Get(c.base+c.workspaceF()+"/cases",
		map[string]string{"Authorization": "Bearer " + leadToken})
	caseCode := -1
	if err == nil {
		caseCode = httpCode(casesResp)
	}
	c.truthy("角色页勾选的权限点生效（该用户能调用用例列表）", caseCode == 0, fmt.Sprintf("code=%d", caseCode))

	// H-3 操作级细分：只授 view+create（不含 delete）→ 能建不能删
	c.postExpect("POST /api/v1/roles/{id}/permissions（只授 create）", fmt.Sprintf("/api/v1/roles/%d/permissions", roleID),
		map[string]any{"permissionCodes": []any{
			c.entity("rbac.viewPermission"), c.entity("rbac.createPermission")}}, 0)
	created := c.postWith("POST cases（只建）", c.workspaceF()+"/cases",
		map[string]any{"name": c.entity("case.h3CreateOnly"), "module": c.entity("case.module")}, leadToken)
	c.truthy("H-3：只授 case:create 也能新建用例", created.Code == 0, fmt.Sprintf("code=%d", created.Code))
	caseID := numberValue(created.Data["id"])
	c.dbCheckFound("用例（H-3 只建）", "test_case", caseID) // S-15：落表校验要在删除前核
	deleted, err := c.client.Delete(c.base+fmt.Sprintf("%s/cases/%d", c.workspaceF(), caseID),
		map[string]string{"Authorization": "Bearer " + leadToken})
	delCode := -1
	if err == nil {
		delCode = httpCode(deleted)
	}
	c.truthy("H-3：只授 case:create 不能删用例（1003）", delCode == 1003, fmt.Sprintf("code=%d", delCode))

	// 伞形展开：只授模块级 case:manage → 照常可增可删
	c.postExpect("POST /api/v1/roles/{id}/permissions（模块级 manage）", fmt.Sprintf("/api/v1/roles/%d/permissions", roleID),
		map[string]any{"permissionCodes": []any{
			c.entity("rbac.viewPermission"), c.entity("rbac.managePermission")}}, 0)
	umb := c.postWith("POST cases（伞形）", c.workspaceF()+"/cases",
		map[string]any{"name": c.entity("case.h3Umbrella"), "module": c.entity("case.module")}, leadToken)
	umbID := numberValue(umb.Data["id"])
	umbDel, err := c.client.Delete(c.base+fmt.Sprintf("%s/cases/%d", c.workspaceF(), umbID),
		map[string]string{"Authorization": "Bearer " + leadToken})
	umbDelCode := -1
	if err == nil {
		umbDelCode = httpCode(umbDel)
	}
	c.truthy("H-3：模块级 case:manage 经伞形展开照常可增可删",
		umb.Code == 0 && umbDelCode == 0, fmt.Sprintf("create=%d delete=%d", umb.Code, umbDelCode))

	runDepartmentChecks(c)
}

func runDepartmentChecks(c *Checks) {
	dept := c.postAcceptAny("POST /api/v1/departments", "/api/v1/departments", map[string]any{
		"name": c.entity("rbac.department"), "description": c.entity("rbac.departmentDescription"),
		"sortOrder": c.entityInt("rbac.departmentSortOrder"),
	}, 0, 1005) // 1005 = 已存在（重复跑时）
	deptID := numberValue(dept["id"])
	if deptID <= 0 {
		// 已存在 → 从列表里按名查回 id，后面的断言才接得上
		for _, row := range c.expectList("GET /api/v1/departments", c.get("/api/v1/departments"), 0) {
			if row["name"] == c.entity("rbac.department") || row["name"] == c.entity("rbac.departmentEdited") {
				deptID = numberValue(row["id"])
				break
			}
		}
	}
	if deptID <= 0 {
		return
	}
	deptUser := c.postAcceptAny("POST /api/v1/users（dept-user）", "/api/v1/users", map[string]any{
		"username": "dept-user", "password": c.entity("rbac.qaPassword"), "nickname": "部门用户",
		"roles": []any{}, "department": c.entity("rbac.department"),
	}, 0, 1005)
	deptUserID := numberValue(deptUser["id"])
	if deptUserID <= 0 {
		// 已存在 → 从列表按用户名查回 id（收尾清场要用）
		for _, u := range listOf(c.getExpect("GET /api/v1/users?keyword=dept-user", "/api/v1/users?keyword=dept-user", 0)["list"]) {
			if u["username"] == "dept-user" {
				deptUserID = numberValue(u["id"])
				break
			}
		}
	}
	c.putExpect("PUT /api/v1/departments/{id}", fmt.Sprintf("/api/v1/departments/%d", deptID), map[string]any{
		"name": c.entity("rbac.departmentEdited"), "description": c.entity("rbac.departmentDescription"),
		"sortOrder": c.entityInt("rbac.departmentSortOrder"),
	}, 0)

	users := c.getExpect("GET /api/v1/users?keyword=dept-user", "/api/v1/users?keyword=dept-user", 0)
	moved := listOf(users["list"])
	deptEdited := c.entity("rbac.departmentEdited")
	renamed := false
	for _, u := range moved {
		if u["department"] == deptEdited {
			renamed = true
		}
	}
	c.truthy("部门改名级联到用户（用户上已是新名）", renamed, fmt.Sprintf("命中 %d 个用户", len(moved)))

	blockedResp, err := c.client.Delete(c.base+fmt.Sprintf("/api/v1/departments/%d", deptID), c.auth())
	blockedCode := -1
	if err == nil {
		blockedCode = httpCode(blockedResp)
	}
	c.truthy("部门下还有用户时不允许删除（1005）", blockedCode == 1005, fmt.Sprintf("code=%d", blockedCode))

	options := c.expectList("GET /api/v1/departments/options", c.get("/api/v1/departments/options"), 0)
	hasOption := false
	for _, o := range options {
		if o["name"] == deptEdited {
			hasOption = true
		}
	}
	c.truthy("部门可选项接口只回部门名", hasOption, fmt.Sprintf("共 %d 项", len(options)))

	// **自清收尾**：本测试把部门改名成 Edited 后收场，而**部门行不在清场范围内**
	// （清场只删 fixtures 命名的用户 / 项目 / 系统）——残留的 Edited 部门会让下一轮
	// 一开场就撞「部门已存在」，于是按名查回的是 Edited 部门，而用户仍按原名绑定、
	// 改名级联不上、删除也不再被挡（实测 3 条假失败）。
	// 清法：先删部门下的用户（证明**无用户的部门可删**——正是上面 1005 断言的正面版），
	// 再删部门本身；下一轮从「没有这个部门」开始，幂等。
	c.delExpect("DELETE /api/v1/users（dept-user，清场）", "/api/v1/users/"+fmt.Sprint(deptUserID), 0)
	c.delExpect("DELETE /api/v1/departments/{id}（清场）", fmt.Sprintf("/api/v1/departments/%d", deptID), 0)
}

// ---------- 审计保留 ----------

func runAuditChecks(c *Checks) {
	report.Header("审计日志")

	c.getExpect("GET /api/v1/audit-logs", "/api/v1/audit-logs", 0)
	purged := c.postExpect("POST /api/v1/audit-logs/purge", "/api/v1/audit-logs/purge", map[string]any{}, 0)
	c.truthy("审计日志按保留期清理（默认 180 天，返回截止时间 before）",
		purged["before"] != nil && numberValue(purged["deleted"]) == 0,
		fmt.Sprintf("%v", purged))

	// 保留天数非法（0）→ 预期失败 1001
	resp, err := c.client.PostJSON(c.base+"/api/v1/audit-logs/purge", map[string]any{"days": 0}, c.auth())
	code := -1
	if err == nil {
		code = httpCode(resp)
	}
	c.truthy("审计清理保留天数非法被拒（1001）", code == 1001, fmt.Sprintf("code=%d", code))
}

// ---------- 本地化 ----------

func runLocaleChecks(c *Checks) {
	report.Header("本地化配置")

	info := c.getExpect("GET /api/v1/system/info", "/api/v1/system/info", 0)
	c.truthy("系统信息含本地化项（时区 / 日期格式 / 语言）",
		info["timezone"] != nil && info["dateFormat"] != nil && info["language"] != nil,
		fmt.Sprintf("%v", info))

	originalZone := stringValue(info["timezone"])
	originalFormat := stringValue(info["dateFormat"])

	// 日期格式即时生效：audit-logs/purge 回显的 before 由全局时间出口生成
	c.putExpect("PUT locale.dateFormat=yyyy/MM/dd", "/api/v1/system/config",
		map[string]any{"locale.dateFormat": "yyyy/MM/dd"}, 0)
	slashed := stringValue(c.postExpect("POST purge（斜杠）", "/api/v1/audit-logs/purge", map[string]any{"days": 1}, 0)["before"])
	c.truthy("日期格式配置即时生效（yyyy/MM/dd）",
		len(slashed) == 10 && slashed[4] == '/' && slashed[7] == '/', fmt.Sprintf("before=%s", slashed))

	c.putExpect("PUT locale.timezone=UTC", "/api/v1/system/config",
		map[string]any{"locale.timezone": "UTC"}, 0)
	zone := stringValue(c.getExpect("GET info（UTC）", "/api/v1/system/info", 0)["timezone"])
	c.truthy("时区配置即时生效（UTC）", zone == "UTC", fmt.Sprintf("timezone=%s", zone))

	c.putExpect("PUT locale.timezone 复原", "/api/v1/system/config",
		map[string]any{"locale.timezone": originalZone}, 0)
	c.putExpect("PUT locale.dateFormat 复原", "/api/v1/system/config",
		map[string]any{"locale.dateFormat": originalFormat}, 0)
	restored := stringValue(c.postExpect("POST purge（复原）", "/api/v1/audit-logs/purge", map[string]any{"days": 1}, 0)["before"])
	c.truthy("日期格式复原（默认 yyyy-MM-dd HH:mm:ss）",
		len(restored) == 19 && restored[4] == '-', fmt.Sprintf("before=%s", restored))
}

// ---------- 插件市场 ----------

// marketRepoStub 是极简静态仓库桩（服务 index.json 与 <id>.jar）。
type marketRepoStub struct {
	server   *inethttp.Server
	listener net.Listener
	// host 播报给平台的主机名（见 mock_host.go：容器里不能用 127.0.0.1）
	host  string
	index []byte
	jar   []byte
}

// startMarketRepo 在随机端口起桩仓库。
func startMarketRepo(c *Checks, index, jar []byte) *marketRepoStub {
	listener, err := net.Listen("tcp", mockBindAddr)
	if err != nil {
		return &marketRepoStub{}
	}
	stub := &marketRepoStub{index: index, jar: jar, listener: listener, host: mockHost(c)}
	mux := inethttp.NewServeMux()
	mux.HandleFunc("/", func(w inethttp.ResponseWriter, r *inethttp.Request) {
		switch {
		case strings.HasSuffix(r.URL.Path, "/index.json"):
			w.Header().Set("Content-Type", "application/json")
			_, _ = w.Write(stub.index)
		case strings.HasSuffix(r.URL.Path, ".jar"):
			w.Header().Set("Content-Type", "application/java-archive")
			_, _ = w.Write(stub.jar)
		default:
			w.WriteHeader(inethttp.StatusNotFound)
		}
	})
	stub.server = &inethttp.Server{Handler: mux}
	go func() { _ = stub.server.Serve(listener) }()
	stub.listener = listener
	return stub
}

func (s *marketRepoStub) url() string {
	if s.listener == nil {
		return ""
	}
	return mockURLWithHost(s.host, s.listener, "http")
}

func (s *marketRepoStub) close() {
	if s.server != nil {
		_ = s.server.Close()
	}
}

func runMarketChecks(c *Checks) {
	report.Header("插件市场")

	jarPath := filepath.Join(pluginsOutDir(), "mock.jar")
	jarBytes, err := os.ReadFile(jarPath)
	if err != nil {
		c.fail("插件市场：本机缺少重装用的插件包", jarPath)
		return
	}
	sum := sha256.Sum256(jarBytes)
	index, err := json.Marshal(map[string]any{"plugins": []any{
		map[string]any{
			"id": "mock", "name": "挡板工具", "version": "1.0.0",
			"vendor":      c.entity("mock.marketVendor"),
			"description": c.entity("mock.marketDescription"), "download": "mock.jar",
			"sha256": hex.EncodeToString(sum[:]),
		},
	}})
	if err != nil {
		c.fail("插件市场：构造 index.json 失败", err.Error())
		return
	}

	stub := startMarketRepo(c, index, jarBytes)
	defer stub.close()

	c.putExpect("PUT plugin.market.url", "/api/v1/system/config",
		map[string]any{"plugin.market.url": stub.url()}, 0)

	entries := c.expectList("GET /api/v1/plugins/market", c.get("/api/v1/plugins/market"), 0)
	var hit map[string]any
	for _, e := range entries {
		if e["id"] == "mock" {
			hit = e
		}
	}
	c.truthy("插件市场：列出远程仓库的插件并标注本机安装状态",
		hit != nil && hit["installed"] == true, fmt.Sprintf("%v", hit))

	// 非法 id → 预期失败（不断言）
	badResp, err := c.client.PostJSON(c.base+"/api/v1/plugins/market/install",
		map[string]any{"id": "no-such-plugin"}, c.auth())
	badCode := -1
	if err == nil {
		badCode = httpCode(badResp)
	}
	c.truthy("插件市场：安装不存在的插件被拒", badCode != 0 && badCode != -1, fmt.Sprintf("code=%d", badCode))

	// 真装（幂等重装本机已有的插件；会触发一次插件热加载）
	installed, err := c.client.PostJSON(c.base+"/api/v1/plugins/market/install",
		map[string]any{"id": "mock"}, c.auth())
	installedCode := -1
	if err == nil {
		installedCode = httpCode(installed)
	}
	c.truthy("插件市场：一键安装（下载 + 校验 sha256 + 既有安装链）", installedCode == 0,
		fmt.Sprintf("code=%d", installedCode))

	// 复位
	c.putExpect("PUT plugin.market.url 复位", "/api/v1/system/config",
		map[string]any{"plugin.market.url": ""}, 0)
}

// httpCode 取响应的信封业务码（请求失败返回 -1）。
func httpCode(resp inthttp.Response) int {
	if resp.StatusCode == 0 {
		return -1
	}
	return inthttp.EnvelopeCode(resp)
}
