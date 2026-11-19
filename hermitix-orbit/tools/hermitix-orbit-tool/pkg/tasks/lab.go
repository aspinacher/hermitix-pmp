package tasks

import (
	"fmt"
	"os"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// lab_up / lab_down：用容器模拟**多台 Linux 服务器**，并把它们登记成「运维中心」
// 里的 **REMOTE 机器（ops_node）**，用于测试挡板部署、命令编排与资源池的执行机调度。
//
// **为什么「服务器」就是「执行机」**：平台对 REMOTE 目标的执行走执行机的 PULL 通道
// （不必反连、不引 SSH），所以任何远程目标机本来就得跑着 agent。「起一台服务器」
// 就等于「起一台执行机」——同一批容器：起机器 → agent 按名注册为执行机（executor_node）
// → 再按**同名**登记成运维机器（ops_node），组件部署 / 命令编排 / 挡板就能选它作目标。
// （agent 认领时按名把执行机身份对到 ops_node，见 OpsAgentHandler.resolveNodeId。）
type labUpTask struct{}

func (labUpTask) Run(opts []config.Option) error { return runLabUp(opts, nil) }

func (labUpTask) RunWith(opts []config.Option, args []string) error { return runLabUp(opts, args) }

func (labUpTask) Desc() string {
	return "起 N 台容器模拟服务器（= 执行机）并登记为运维中心主机"
}

func init() { Register("lab_up", labUpTask{}) }

type labDownTask struct{}

func (labDownTask) Run(opts []config.Option) error { return runLabDown(opts, nil) }

func (labDownTask) RunWith(opts []config.Option, args []string) error { return runLabDown(opts, args) }

func (labDownTask) Desc() string {
	return "拆环境：停并删除模拟服务器容器 + 清理登记的主机"
}

func init() { Register("lab_down", labDownTask{}) }

// ---------- lab_up ----------

func runLabUp(opts []config.Option, args []string) error {
	if _, err := config.Load(opts...); err != nil {
		return err
	}
	base := flagOr(args, "--base", "http://localhost:8080")
	agentBase := flagOr(args, "--agent-base", os.Getenv("AGENT_PLATFORM_URL"))
	if agentBase == "" {
		agentBase = base
	}
	count := flagInt(args, "--count", 3)
	prefix := flagOr(args, "--prefix", "srv")
	concurrency := flagInt(args, "--concurrency", 2)
	user := flagOr(args, "--agent-user", envOr("AGENT_USERNAME", defaultAgentUser))
	password := flagOr(args, "--agent-password", envOr("AGENT_PASSWORD", defaultAgentPassword))
	image := flagOr(args, "--image", defaultAgentImage)
	network := flagOr(args, "--network", os.Getenv("AGENT_NETWORK"))
	pool := flagOr(args, "--pool", "")
	poolScope := flagOr(args, "--pool-scope", "project")
	project := flagOr(args, "--project", "")
	workType := flagOr(args, "--test-type", "performance")

	report.Header("容器模拟服务器")
	token, err := login(base)
	if err != nil {
		return fmt.Errorf("登录失败：确认平台在 %s: %w", base, err)
	}

	if err := ensureServiceAccount(base, token, user, password); err != nil {
		return err
	}
	names, err := labEnsureNodes(base, token, prefix, count, concurrency)
	if err != nil {
		return err
	}

	startAgents(agentBase, image, prefix, count, user, password, network, false)
	if !waitNodesOnline(base, token, names, 180) {
		report.Info("部分节点尚未 ONLINE（容器里的 agent 可能还在起）；继续登记主机")
	}

	ensureOpsNodes(base, token, names, flagOr(args, "--tags", "lab-servers"))

	switch {
	case pool == "":
		// 不建池也算成功：主机与机器组已可用于运维中心
	case poolScope == "global":
		nodeIDs := nodeIDsByNames(base, token, names)
		id := ensureGlobalPool(base, token, pool, nodeIDs)
		report.Info("全局共享资源池「%s」已就绪（id=%d，成员 %d 台）——页面：性能测试 › 资源池（筛「仅全局」）",
			pool, id, len(nodeIDs))
	case project != "":
		nodeIDs := nodeIDsByNames(base, token, names)
		id := ensurePool(base, token, project, workType, pool, nodeIDs)
		report.Info("项目资源池「%s」已就绪（id=%d，成员 %d 台）——项目 %s / %s",
			pool, id, len(nodeIDs), project, workType)
	default:
		report.Info("建**项目**资源池需要 --project；要全局共享池请加 --pool-scope global")
	}

	report.Info("完成。运维中心-组件部署 可选这些主机 / 机器组为目标；资源池见上方提示。")
	return nil
}

// labEnsureNodes 与 agent_up.ensureNodes 同逻辑，但要把节点名带回来（登记主机要用）。
func labEnsureNodes(base, token, prefix string, count, concurrency int) ([]string, error) {
	client := http.NewClient(20 * time.Second)
	existing := map[string]bool{}
	for _, n := range asList(callJSON(client, "GET", base+"/api/v1/nodes", token, nil)) {
		existing[stringValue(n["name"])] = true
	}
	var names []string
	for i := 1; i <= count; i++ {
		name := fmt.Sprintf("%s-%d", prefix, i)
		names = append(names, name)
		if existing[name] {
			report.Info("节点 %s 已存在", name)
			continue
		}
		callJSON(client, "POST", base+"/api/v1/nodes", token,
			map[string]any{"name": name, "concurrency": concurrency})
		report.Info("已建节点 %s（并发 %d）", name, concurrency)
	}
	return names, nil
}

// waitNodesOnline 等这些节点全部 ONLINE（容器里的 agent 起来后才会注册/心跳）。
func waitNodesOnline(base, token string, names []string, seconds int) bool {
	client := http.NewClient(20 * time.Second)
	deadline := time.Now().Add(time.Duration(seconds) * time.Second)
	for time.Now().Before(deadline) {
		status := map[string]string{}
		for _, n := range asList(callJSON(client, "GET", base+"/api/v1/nodes", token, nil)) {
			status[stringValue(n["name"])] = stringValue(n["status"])
		}
		all := true
		for _, name := range names {
			if status[name] != "ONLINE" {
				all = false
			}
		}
		if all {
			return true
		}
		time.Sleep(3 * time.Second)
	}
	return false
}

// nodeIDsByNames 按节点名取 id（建资源池成员用）。
func nodeIDsByNames(base, token string, names []string) []int64 {
	client := http.NewClient(20 * time.Second)
	byName := map[string]int64{}
	for _, n := range asList(callJSON(client, "GET", base+"/api/v1/nodes", token, nil)) {
		byName[stringValue(n["name"])] = numberValue(n["id"])
	}
	var ids []int64
	for _, name := range names {
		if id := byName[name]; id > 0 {
			ids = append(ids, id)
		}
	}
	return ids
}

// ensureOpsNodes 把每台容器登记成运维中心的 **REMOTE 机器**（ops_node）——挡板 / 命令编排的部署目标。
//
// 名与容器同名：agent 认领时按名把自己的身份对到这台机器（agent 的 id 来自执行机注册
// `executor_node`，与 `ops_node` 不同空间，故用**名字**搭桥，见 OpsAgentHandler.resolveNodeId）。
// 已存在则更新地址与标签（幂等）。组用 `tags` 表达（重构后不再有组表）。
func ensureOpsNodes(base, token string, names []string, tags string) []int64 {
	client := http.NewClient(20 * time.Second)
	byName := opsNodesByName(base, token)
	var ids []int64
	for _, name := range names {
		body := map[string]any{
			"name": name, "kind": "REMOTE", "tags": tags,
			"description": "容器模拟的服务器（lab_up）",
		}
		if existing, ok := byName[name]; ok {
			callJSON(client, "PUT", fmt.Sprintf("%s/api/v1/ops/nodes/%d", base, numberValue(existing["id"])), token, body)
			ids = append(ids, numberValue(existing["id"]))
		} else {
			created := callJSON(client, "POST", base+"/api/v1/ops/nodes", token, body)
			ids = append(ids, numberValue(created["id"]))
		}
	}
	report.Info("已登记运维机器（ops_node）%d 台（tags=%s）", len(ids), tags)
	return ids
}

// opsNodesByName 运维机器名 → 行。
func opsNodesByName(base, token string) map[string]map[string]any {
	client := http.NewClient(20 * time.Second)
	out := map[string]map[string]any{}
	for _, n := range asList(callJSON(client, "GET", base+"/api/v1/ops/nodes", token, nil)) {
		out[stringValue(n["name"])] = n
	}
	return out
}

// ensurePool 在工作空间（项目 × 工作类型）里建/更新资源池，成员为给定节点。
//
// 池要显式建，不起这个「性能测试 › 资源池」页面就是空的。
func ensurePool(base, token, project, workType, poolName string, nodeIDs []int64) int64 {
	client := http.NewClient(20 * time.Second)
	path := fmt.Sprintf("%s/api/v1/projects/%s/%s/pools", base, project, workType)
	existing := int64(0)
	for _, p := range asList(callJSON(client, "GET", path, token, nil)) {
		if stringValue(p["name"]) == poolName {
			existing = numberValue(p["id"])
		}
	}
	body := poolBody(poolName, nodeIDs)
	if existing > 0 {
		callJSON(client, "PUT", fmt.Sprintf("%s/%d", path, existing), token, body)
		return existing
	}
	return numberValue(callJSON(client, "POST", path, token, body)["id"])
}

// ensureGlobalPool 建/更新平台级全局共享池（任何项目都能绑）。
func ensureGlobalPool(base, token, poolName string, nodeIDs []int64) int64 {
	client := http.NewClient(20 * time.Second)
	path := base + "/api/v1/global-pools"
	existing := int64(0)
	for _, p := range asList(callJSON(client, "GET", path, token, nil)) {
		if stringValue(p["name"]) == poolName {
			existing = numberValue(p["id"])
		}
	}
	body := poolBody(poolName, nodeIDs)
	if existing > 0 {
		callJSON(client, "PUT", fmt.Sprintf("%s/%d", path, existing), token, body)
		return existing
	}
	return numberValue(callJSON(client, "POST", path, token, body)["id"])
}

// poolBody 资源池的公共请求体（两种作用域同一形状）。
func poolBody(poolName string, nodeIDs []int64) map[string]any {
	nodes := make([]any, 0, len(nodeIDs))
	for _, id := range nodeIDs {
		nodes = append(nodes, map[string]any{"nodeId": id})
	}
	return map[string]any{"name": poolName, "mode": "DIRECT", "strategy": "LEAST_BUSY", "nodes": nodes}
}

// ---------- lab_down ----------

func runLabDown(opts []config.Option, args []string) error {
	if _, err := config.Load(opts...); err != nil {
		return err
	}
	base := flagOr(args, "--base", "http://localhost:8080")
	prefix := flagOr(args, "--prefix", "srv")
	keepHosts := hasFlag(args, "--keep-hosts")
	pool := flagOr(args, "--pool", "")
	poolScope := flagOr(args, "--pool-scope", "project")
	project := flagOr(args, "--project", "")
	workType := flagOr(args, "--test-type", "performance")

	report.Header("拆掉模拟服务器")
	// 按名前缀列容器再逐个删（docker ps 的 filter 是子串匹配，正好用前缀）
	out, _ := shell.Output("", "docker", "ps", "-a", "--format", "{{.Names}}",
		"--filter", "name=hermitix-orbit-"+prefix+"-")
	for _, name := range strings.Split(out, "\n") {
		if strings.TrimSpace(name) == "" {
			continue
		}
		_ = shell.Run("", "docker", "rm", "-f", name)
		report.Info("已删除容器 %s", name)
	}

	if keepHosts {
		return nil
	}

	token, err := login(base)
	if err != nil {
		return fmt.Errorf("登录失败，跳过机器清理: %w", err)
	}
	client := http.NewClient(20 * time.Second)
	for name, row := range opsNodesByName(base, token) {
		if name == prefix || strings.HasPrefix(name, prefix+"-") {
			callJSON(client, "DELETE", fmt.Sprintf("%s/api/v1/ops/nodes/%d", base, numberValue(row["id"])), token, nil)
			report.Info("已清理运维机器 %s", name)
		}
	}

	if pool != "" {
		path := base + "/api/v1/global-pools"
		if poolScope != "global" {
			path = fmt.Sprintf("%s/api/v1/projects/%s/%s/pools", base, project, workType)
		}
		for _, p := range asList(callJSON(client, "GET", path, token, nil)) {
			if stringValue(p["name"]) == pool {
				callJSON(client, "DELETE", fmt.Sprintf("%s/%d", path, numberValue(p["id"])), token, nil)
				report.Info("已删除资源池「%s」", pool)
			}
		}
	}
	return nil
}
