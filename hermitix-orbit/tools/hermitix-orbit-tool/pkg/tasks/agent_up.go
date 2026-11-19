package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// agent_up：一条命令把「服务账号 + 预建节点 + 起容器 agent」跑通。
//
// 压测执行机可以跑在容器里（镜像见 services/agent/Dockerfile.agent）。平台侧有两条前置：
// ① 一个带 executor:manage 的服务账号；② 按名**预建**节点（执行机按名认领身份，
// 不自动创建）。手工做这两步很烦，本任务自动化，再按节点数逐个起容器。
//
// **为什么不用 docker compose --scale N**：多副本拿不到按副本号区分的环境变量，
// N 个副本会共享同一个 AGENT_NODE_NAME，只有一个注册得上。所以逐个 docker run。
type agentUpTask struct{}

func (agentUpTask) Run(opts []config.Option) error { return runAgentUp(opts, nil) }

func (agentUpTask) RunWith(opts []config.Option, args []string) error { return runAgentUp(opts, args) }

func (agentUpTask) Desc() string {
	return "用容器模拟执行机：建服务账号 + 节点 + 起容器 agent"
}

func init() { Register("agent_up", agentUpTask{}) }

const (
	defaultAgentUser     = "perf-agent"
	defaultAgentPassword = "Perf@Agent123456"
	defaultAgentImage    = "hermitix-orbit-agent"
	defaultAgentPrefix   = "agent"
	// executorRole 是执行机服务账号的专属角色
	executorRole = "EXECUTOR_AGENT"
)

func runAgentUp(opts []config.Option, args []string) error {
	// 加载配置以应用命令行覆盖（--agent.* 之类）；本任务的取值另有默认与 env 兜底，
	// 故这里不直接读 cfg 的字段。
	if _, err := config.Load(opts...); err != nil {
		return err
	}
	base := flagOr(args, "--base", "http://localhost:8080")
	agentBase := flagOr(args, "--agent-base", os.Getenv("AGENT_PLATFORM_URL"))
	if agentBase == "" {
		agentBase = base
	}
	count := flagInt(args, "--count", 1)
	prefix := flagOr(args, "--prefix", defaultAgentPrefix)
	concurrency := flagInt(args, "--concurrency", 2)
	user := flagOr(args, "--agent-user", envOr("AGENT_USERNAME", defaultAgentUser))
	password := flagOr(args, "--agent-password", envOr("AGENT_PASSWORD", defaultAgentPassword))
	image := flagOr(args, "--image", defaultAgentImage)
	network := flagOr(args, "--network", os.Getenv("AGENT_NETWORK"))
	dryRun := hasFlag(args, "--dry-run")
	noContainers := hasFlag(args, "--no-containers")

	report.Header("容器模拟执行机")
	token, err := login(base)
	if err != nil {
		return fmt.Errorf("登录失败：确认平台在 %s、且 ADMIN_USER/ADMIN_PASSWORD 正确: %w", base, err)
	}

	switch {
	case dryRun:
		report.Info("（dry-run：仅打印，不实际建账号 / 节点 / 容器）")
		report.Info("将确保服务账号 %s 与节点 %s-1..%s-%d", user, prefix, prefix, count)
	default:
		if err := ensureServiceAccount(base, token, user, password); err != nil {
			return err
		}
		if err := ensureNodes(base, token, prefix, count, concurrency); err != nil {
			return err
		}
	}

	if !noContainers {
		if !dryRun {
			// 镜像不存在就现建：宿主构建 jar（容器内不编译）→ docker build（见 Dockerfile.agent）
			if err := ensureAgentImage(image); err != nil {
				return err
			}
		}
		if err := startAgents(agentBase, image, prefix, count, user, password, network, dryRun); err != nil {
			return err
		}
	}
	report.Info("完成。到「资源池」把节点加进池即可用；执行机上线状态见「执行机」页。")
	return nil
}

// ensureServiceAccount 确保存在带 executor:manage 的服务账号（角色 EXECUTOR_AGENT）。
func ensureServiceAccount(base, token, username, password string) error {
	client := http.NewClient(20 * time.Second)

	roles := asList(callJSON(client, "GET", base+"/api/v1/roles", token, nil))
	roleID := int64(0)
	for _, r := range roles {
		if stringValue(r["code"]) == executorRole {
			roleID = numberValue(r["id"])
		}
	}
	if roleID == 0 {
		created := callJSON(client, "POST", base+"/api/v1/roles", token, map[string]any{
			"code": executorRole, "name": "执行机代理", "description": "执行机服务账号专用"})
		roleID = numberValue(created["id"])
		if roleID > 0 {
			report.Info("已建角色 %s", executorRole)
		}
	}
	if roleID > 0 {
		callJSON(client, "POST", fmt.Sprintf("%s/api/v1/roles/%d/permissions", base, roleID), token,
			map[string]any{"permissionCodes": []any{"executor:manage"}})
	}

	users := asList(callJSON(client, "GET",
		fmt.Sprintf("%s/api/v1/users?keyword=%s", base, username), token, nil))
	exists := false
	for _, u := range users {
		if stringValue(u["username"]) == username {
			exists = true
		}
	}
	if !exists {
		callJSON(client, "POST", base+"/api/v1/users", token, map[string]any{
			"username": username, "password": password,
			"nickname": "执行机代理", "roles": []any{executorRole}})
		report.Info("已建服务账号 %s", username)
	} else {
		report.Info("服务账号 %s 已存在", username)
	}
	return nil
}

// ensureNodes 按名预建 <prefix>-1..<prefix>-N（已存在则跳过）。
func ensureNodes(base, token, prefix string, count, concurrency int) error {
	client := http.NewClient(20 * time.Second)
	existing := map[string]bool{}
	for _, n := range asList(callJSON(client, "GET", base+"/api/v1/nodes", token, nil)) {
		existing[stringValue(n["name"])] = true
	}
	for i := 1; i <= count; i++ {
		name := fmt.Sprintf("%s-%d", prefix, i)
		if existing[name] {
			report.Info("节点 %s 已存在", name)
			continue
		}
		callJSON(client, "POST", base+"/api/v1/nodes", token,
			map[string]any{"name": name, "concurrency": concurrency})
		report.Info("已建节点 %s（并发 %d）", name, concurrency)
	}
	return nil
}

// ensureAgentImage 确保执行机镜像存在；不存在则**在宿主**构建产物再打镜像。
//
// 容器内不编译（见 Dockerfile.agent）：先 build_agent 产出 target/hermitix-orbit-agent.jar，
// 再由 docker build 把它摆进 JRE。镜像已存在则不动（要换版本请先 docker rmi 或改 --image）。
func ensureAgentImage(image string) error {
	if shell.Run("", "docker", "image", "inspect", image) == nil {
		return nil
	}
	report.Info("镜像 %s 不存在：先在宿主构建产物，再打镜像", image)
	if err := runBuildAgent(nil); err != nil {
		return err
	}
	dockerfile := filepath.Join(RepoRoot(), "services", "agent", "Dockerfile.agent")
	if err := shell.Run(RepoRoot(), "docker", "build", "-f", dockerfile, "-t", image, "."); err != nil {
		return fmt.Errorf("构建执行机镜像 %s 失败：%w", image, err)
	}
	return nil
}

// startAgents 逐个起容器执行机（每容器一个独立节点名）。
// agentBase 是**容器内**访问平台的地址：容器里的 localhost 指向它自己，
// 所以 compose 部署必须传 http://app:8080，不能用宿主机的 localhost:8080。
func startAgents(agentBase, image, prefix string, count int, user, password, network string, dryRun bool) error {
	for i := 1; i <= count; i++ {
		name := fmt.Sprintf("hermitix-orbit-%s-%d", prefix, i)
		args := []string{"run", "-d", "--name", name, "--restart", "unless-stopped"}
		if network != "" {
			args = append(args, "--network", network)
		}
		args = append(args,
			"-e", "PLATFORM_URL="+agentBase,
			"-e", fmt.Sprintf("AGENT_NODE_NAME=%s-%d", prefix, i),
			"-e", "AGENT_USERNAME="+user,
			"-e", "AGENT_PASSWORD="+password,
			image)
		if dryRun {
			report.Info("将执行：docker %s", strings.Join(args, " "))
			continue
		}
		_ = shell.Run("", "docker", "rm", "-f", name) // 幂等重建，失败无所谓
		if err := shell.Run("", "docker", args...); err != nil {
			return fmt.Errorf("启动 %s 失败: %w", name, err)
		}
		report.Info("已启动容器 %s（节点 %s-%d）", name, prefix, i)
	}
	return nil
}

// ---------- 小工具 ----------

// callJSON 打一个接口并解出信封的 data；连接失败返回空 map（调用方按需容错）。
//
// 支持 GET/POST/PUT/DELETE 四种，够 agent_up / lab 用。写操作不看返回码：
// 「建不建由调用方决定、失败信息由后续断言暴露」是这两个任务的既定风格
// （Python 版同样只看 data）。
func callJSON(client *http.Client, method, url, token string, body map[string]any) map[string]any {
	var resp http.Response
	var err error
	switch method {
	case "GET":
		resp, err = client.Get(url, authHeader(token))
	case "POST":
		resp, err = client.PostJSON(url, body, authHeader(token))
	case "PUT":
		resp, err = client.PutJSON(url, body, authHeader(token))
	case "DELETE":
		resp, err = client.Delete(url, authHeader(token))
	default:
		return map[string]any{}
	}
	if err != nil {
		return map[string]any{}
	}
	return http.EnvelopeData(resp)
}

func authHeader(token string) map[string]string {
	if token == "" {
		return nil
	}
	return map[string]string{"Authorization": "Bearer " + token}
}

// asList 把接口返回归一成列表：本身是数组、或分页的 {list:[…]}。
func asList(data map[string]any) []map[string]any {
	if list, ok := data["list"].([]any); ok {
		return toRows(list)
	}
	// 有些内核接口的 data 直接就是数组（EnvelopeData 已归一进 "list" 键）
	return nil
}

// flagInt 取 `--key n` / `--key=n` 为整数，缺省用 fallback。
func flagInt(args []string, name string, fallback int) int {
	raw := flagOr(args, name, "")
	if raw == "" {
		return fallback
	}
	var v int
	if _, err := fmt.Sscanf(raw, "%d", &v); err != nil {
		return fallback
	}
	return v
}
