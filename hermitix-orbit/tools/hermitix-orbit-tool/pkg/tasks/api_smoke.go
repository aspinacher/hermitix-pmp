package tasks

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/fixtures"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// api-smoke：打**已部署的服务**，把各插件的关键接口走一遍（功能测试主力）。
//
// 2026-10-17 起：接口测试一律打容器里的服务（--base 必填），本机不再起进程。
// 对齐历史 Python 冒烟族（api_smoke/api_smoke_body/smoke_*，已随 T-20 退役），
// 总规模约 3150 行，因此分步迁移：先把「起服务 → 登录 → 查询基建」跑通，
// 再逐业务域（缺陷 / 看板 / 文档 / 运维中心 / 性能 / 通知 / SSO…）填断言。
//
// 与 smoke 的分工：
//   smoke     验**产物本身**（jar 能起来、少量关键接口通）
//   api-smoke 验**插件业务接口**（用真实 plugins-src 目录，把每个插件的
//              核心链路打一遍——编译期只保证类存在，列名/占位符/字段名
//              与前端是否对得上，只有运行到才知道）

// Checks 记录每项检查结果，最后统一打印。
type Checks struct {
	rows   []checkRow
	client *http.Client
	base   string
	token  string
	// mockHostOverride 覆盖「冒烟 mock 播报给平台的主机名」（见 mock_host.go）。
	// 空 = 按 base 自动推断。对应配置 `smoke.mockHost`。
	mockHostOverride string

	// noRedirectClient 惰建：SSO 授权端点要「不跟随重定向」才能拿到 302 与 Location
	noRedirectClient *http.Client

	// fx 是测试数据（账号 / 固件 / 场景）。测试数据与代码分离，见 pkg/fixtures。
	fx       *fixtures.Data
	entities fixtures.Entities
}

// account 取冒烟账号；找不到返回零值（调用方用 .Username == "" 判空）。
func (c *Checks) account(username string) fixtures.Account {
	if c.fx == nil {
		return fixtures.Account{}
	}
	a, _ := c.fx.Account(username)
	return a
}

// entity 取固件字段（entities.yaml 的 "模块.字段"，如 "defect.title"）。
// 取不到返回空串——调用方按原有字面量的语义继续，不会因缺数据崩。
func (c *Checks) entity(key string) string {
	if c.fx == nil || c.entities == nil {
		return ""
	}
	return c.entities[key]
}

// workspaceF / workspaceP 是功能 / 性能两个工作类型的工作空间前缀。
// 由 fixtures 的 workspace.projectSlug + aliasF/aliasP 拼出；fixtures 缺失时
// 退回历史默认值，保证 URL 不会退化成 "/api/v1/projects//functional"。
func (c *Checks) workspaceF() string {
	return c.workspace(c.fallback("workspace.aliasF", "functional"))
}

func (c *Checks) workspaceP() string {
	return c.workspace(c.fallback("workspace.aliasP", "performance"))
}

func (c *Checks) workspace(workType string) string {
	return "/api/v1/projects/" + c.fallback("workspace.projectSlug", "pay") + "/" + workType
}

// fallback 取固件字段，取不到（或为空）时用给定默认值。
func (c *Checks) fallback(key, def string) string {
	if v := c.entity(key); v != "" {
		return v
	}
	return def
}

// entityInt 取固件数字字段。
func (c *Checks) entityInt(key string) int64 {
	return numberValueInt(c.entity(key))
}

// entityFloat 取固件小数字段（如工时 2.5）；取不到返回 0。
func (c *Checks) entityFloat(key string) float64 {
	s := strings.TrimSpace(c.entity(key))
	if s == "" {
		return 0
	}
	f, err := strconv.ParseFloat(s, 64)
	if err != nil {
		return 0
	}
	return f
}

// numberValueInt 把字符串转 int64；空串 / 非数字返回 0。
func numberValueInt(s string) int64 {
	if s == "" {
		return 0
	}
	n, err := strconv.ParseInt(strings.TrimSpace(s), 10, 64)
	if err != nil {
		return 0
	}
	return n
}

// EnvelopeView 是「信封 + data + message + code」的便利视图。
type EnvelopeView struct {
	Code    int
	Message string
	Data    map[string]any
	RawBody string
}

// viewOf 把响应解析成视图（解析失败时 Code 为 -1）。
func viewOf(resp http.Response) EnvelopeView {
	view := EnvelopeView{RawBody: resp.RawBody, Code: http.EnvelopeCode(resp)}
	view.Data = http.EnvelopeData(resp)
	if envelope, err := http.DecodeEnvelope(resp); err == nil {
		if message, ok := envelope["message"].(string); ok {
			view.Message = message
		}
	}
	return view
}

type checkRow struct {
	ok     bool
	label  string
	detail string
}

// NewChecks 建一个检查收集器。
func NewChecks(base, token string, client *http.Client) *Checks {
	return &Checks{client: client, base: base, token: token}
}

func (c *Checks) ok(label string) {
	c.rows = append(c.rows, checkRow{ok: true, label: label})
}

func (c *Checks) fail(label, detail string) {
	c.rows = append(c.rows, checkRow{ok: false, label: label, detail: detail})
}

// expect 断言信封业务码；返回 data 便于链式取字段。
// 若响应体本身是数组（无 data 字段），返回的 map 里 "list" 键即为该数组。
func (c *Checks) expect(label string, resp http.Response, wantCode int) map[string]any {
	if code := http.EnvelopeCode(resp); code == wantCode {
		c.ok(label)
	} else {
		c.fail(label, fmt.Sprintf("期望 code=%d，实际 %d：%s", wantCode, code, truncate(resp.RawBody, 200)))
	}
	return http.EnvelopeData(resp)
}

// expectList 断言信封业务码，并把**响应体本身是数组**的情形一并归一：
// 返回 list 切片，既支持 {code,data:{list:[...]}}，也支持 {code,data:[...]}。
// postAcceptAny 断言返回码**落在给定集合内**。
//
// 为什么需要：冒烟要能**重复跑**。「创建」类断言在第一轮是 code=0，后续轮次对象已存在，
// 平台正确回 1005（已存在）——那同样是接口正确，不该判失败。调用方通常还要按名/码查回
// 已存在对象的 id，才能继续后面的断言。
func (c *Checks) postAcceptAny(label, path string, body map[string]any, codes ...int) map[string]any {
	resp := c.post(path, body)
	code := http.EnvelopeCode(resp)
	for _, want := range codes {
		if code == want {
			c.ok(label + "（code=" + strconv.Itoa(code) + "）")
			return http.EnvelopeData(resp)
		}
	}
	c.fail(label, fmt.Sprintf("期望 code ∈ %v，实际 %d：%s", codes, code, truncate(resp.RawBody, 200)))
	return nil
}

func (c *Checks) expectList(label string, resp http.Response, wantCode int) []map[string]any {
	data := c.expect(label, resp, wantCode)
	if list, ok := data["list"].([]any); ok {
		return toRows(list)
	}
	return toRows(asAnySlice(data["list"]))
}

// listRows 取一个列表接口的行：**不预设返回形状**。
//
// 为什么要有它：平台各域的**列表接口形状不统一**——`users` 回 `{list,total}`，
// 而 ops / mock / perf 的执行记录回**裸数组**。写死一种形状，迟早在别的域上炸
// （S-212：perf 批次按 `{list:[]}` 取执行列表，撞上裸数组 → 类型断言 panic，
// 整个批次后半段全跑不到）。EnvelopeData 已把裸数组归一成 `{"list": [...]}`，
// 所以两种形状这里都能取到。
//
// 与 expectList 的区别：expectList 取不到就**静默**返回空切片，适合「列表本来就可能
// 为空」的场景；listRows 取不到形状时**记一条失败**并返回空切片——形状取错是
// 「接口形状变了」的信号，静默当空列表会把「后端回错」伪装成「列表为空」，
// 真正的错误被埋在中间（断言在别处报出一个莫名其妙的结果）。
func (c *Checks) listRows(label, path string) []map[string]any {
	resp := c.get(path)
	data := c.expect(label, resp, 0)
	if list, ok := data["list"].([]any); ok {
		return toRows(list)
	}
	c.fail(label+"（返回的不是列表）",
		fmt.Sprintf("data 里没有 list 字段：%s", truncate(resp.RawBody, 200)))
	return nil
}

// toRows 把 []any 归一成 []map[string]any。
func toRows(list []any) []map[string]any {
	rows := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if row, ok := item.(map[string]any); ok {
			rows = append(rows, row)
		}
	}
	return rows
}

// asAnySlice 把任意类型的安全转成 []any（非切片返回 nil）。
func asAnySlice(value any) []any {
	if list, ok := value.([]any); ok {
		return list
	}
	return nil
}

// truthy 断言布尔条件。
func (c *Checks) truthy(label string, condition bool, detail string) {
	if condition {
		c.ok(label)
	} else {
		c.fail(label, detail)
	}
}

// summary 打印汇总，返回未通过条数。
func (c *Checks) summary() int {
	failed := 0
	for _, r := range c.rows {
		if !r.ok {
			failed++
		}
	}
	width := 0
	for _, r := range c.rows {
		if len(r.label) > width {
			width = len(r.label)
		}
	}
	for _, r := range c.rows {
		mark := "OK  "
		if !r.ok {
			mark = "FAIL"
		}
		extra := "  " + r.detail
		if r.ok {
			extra = ""
		}
		fmt.Printf("  [%s] %-*s%s\n", mark, width, r.label, extra)
	}
	fmt.Printf("\n共 %d 项，失败 %d 项\n", len(c.rows), failed)
	return failed
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}

// ---------- HTTP 便捷方法（带 token） ----------

func (c *Checks) auth() map[string]string {
	return map[string]string{"Authorization": "Bearer " + c.token}
}

func (c *Checks) get(path string) http.Response {
	resp, err := c.client.Get(c.base+path, c.auth())
	if err != nil {
		return http.Response{StatusCode: 0, RawBody: err.Error()}
	}
	return resp
}

func (c *Checks) getExpect(label, path string, wantCode int) map[string]any {
	return c.expect(label, c.get(path), wantCode)
}

func (c *Checks) post(path string, body map[string]any) http.Response {
	resp, err := c.client.PostJSON(c.base+path, body, c.auth())
	if err != nil {
		return http.Response{StatusCode: 0, RawBody: err.Error()}
	}
	return resp
}

func (c *Checks) postExpect(label, path string, body map[string]any, wantCode int) map[string]any {
	return c.expect(label, c.post(path, body), wantCode)
}

func (c *Checks) put(path string, body map[string]any) http.Response {
	resp, err := c.client.PutJSON(c.base+path, body, c.auth())
	if err != nil {
		return http.Response{StatusCode: 0, RawBody: err.Error()}
	}
	return resp
}

func (c *Checks) putExpect(label, path string, body map[string]any, wantCode int) map[string]any {
	return c.expect(label, c.put(path, body), wantCode)
}

func (c *Checks) patch(path string, body map[string]any) http.Response {
	resp, err := c.client.PatchJSON(c.base+path, body, c.auth())
	if err != nil {
		return http.Response{StatusCode: 0, RawBody: err.Error()}
	}
	return resp
}

func (c *Checks) patchExpect(label, path string, body map[string]any, wantCode int) map[string]any {
	return c.expect(label, c.patch(path, body), wantCode)
}

func (c *Checks) del(path string) http.Response {
	resp, err := c.client.Delete(c.base+path, c.auth())
	if err != nil {
		return http.Response{StatusCode: 0, RawBody: err.Error()}
	}
	return resp
}

func (c *Checks) delExpect(label, path string, wantCode int) map[string]any {
	return c.expect(label, c.del(path), wantCode)
}

// ---------- 任务：api-smoke ----------

type apiSmokeTask struct{}

func (apiSmokeTask) Run(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	return runAPISmoke(cfg, nil)
}

func (apiSmokeTask) RunWith(opts []config.Option, args []string) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	return runAPISmoke(cfg, args)
}

func (apiSmokeTask) Desc() string {
	return "起服务把插件接口走一遍；--base 可打已在跑的容器，--only 只跑指定批次"
}

func init() { Register("api_smoke", apiSmokeTask{}) }

// 批次名 →  runner。--only 只跑列出的那几个，未列出的全部跑。
//
// 存在的理由：改了 ops 就去跑 ops，不必把 470 项全跑一遍（每次全量要好几分钟，
// 而绝大多数域根本没碰）。批次之间**有依赖**（计划要在基建之后建），故这里按
// runAPISmokeChecks 的原顺序排列，--only 也按这个顺序执行。
var apiSmokeBatches = []struct {
	name string
	run  func(c *Checks)
}{
	{"infra", runInfraChecks},
	{"business", runBusinessChecks},
	{"auth", runAuthChecks},
	{"platform", runPlatformChecks},
	{"realtime", runRealtimeChecks},
	{"ops", runOpsChecks},
	{"dataset", runDatasetChecks},
	{"wall", runWallChecks},
	{"engine", runEnginePackChecks},
	{"perf", runPerfChecks},
}

// runAPISmoke 跑接口冒烟。
//
// **只打已部署的服务**：`--base` 必填（如 `--base http://app:8080`）。
//
// 2026-10-17 流程变更（用户要求）：接口测试一律**部署到容器后**验容器里的服务，
// **不允许在本机起服务**。本地起一次性进程验出来的东西与生产形态有偏差——
// 中间件、环境变量、插件装载路径、方言执行全都不是真实那份；而容器里跑一遍，
// 这些恰好都是要验的对象。故去掉本地模式，不给 --base 时报错并指路。
func runAPISmoke(cfg *config.Config, args []string) error {
	// --base 必填：不再支持「本地起一次性服务」。
	// 单元测试（mvn test）已在被测 JVM 内覆盖内核逻辑，接口测试要验的是部署形态，
	// 两者分工不重叠。
	targetBase := strings.TrimSpace(flagOr(args, "--base", ""))
	if targetBase == "" {
		return fmt.Errorf("接口测试必须打已部署的服务：请先 --task deploy 起容器，" + "再把地址用 --base 传进来（容器内用 http://app:8080，宿主机用 http://localhost:8080）")
	}
	only := flagOr(args, "--only", "")
	// --changed：按改动面自动选批次（S-214）——改了哪些插件就跑它们相关的批次。
	// 显式的 --only 优先（人明确指定了，别覆盖）。
	if only == "" && hasFlag(args, "--changed") {
		ids, err := changedPluginIDs(flagValue(args, "--base"))
		if err != nil {
			return err
		}
		selected, err := smokeOnlyForPlugins(ids)
		if err != nil {
			return err
		}
		report.Info("按改动面只跑批次：%s（插件：%s）", selected, strings.Join(ids, ", "))
		only = selected
	}
	return smokeAgainst(cfg, strings.TrimRight(targetBase, "/"), only, hasFlag(args, "--keep"))
}

// smokeAgainst 打一个**已经在运行**的服务（典型：容器里的 app）。
//
// 不起进程、不建临时库——数据是**持久的**。所以跑之前要先
// 清场：上一轮冒烟建的机器 / 动作 / 编排还在库里，不删就会撞唯一键（1005 同名已存在），
// 报出假失败。清场只删 fixtures 命中的冒烟对象，不动真实业务数据（`--keep` 可跳过）。

func smokeAgainst(cfg *config.Config, baseURL, only string, keep bool) error {
	if err := assertOwnService(baseURL); err != nil {
		return fmt.Errorf("%s 上不像 hermitix-orbit 服务：%w", baseURL, err)
	}
	report.Info("目标服务：%s（已运行，不在本地起进程）", baseURL)

	token, err := login(baseURL)
	if err != nil {
		return fmt.Errorf("管理员登录失败: %w", err)
	}
	report.Info("已登录")

	fxDir := filepath.Join(RepoRoot(), "tools", "fixtures")
	fx, err := fixtures.Load(fxDir)
	if err != nil {
		return fmt.Errorf("载入测试数据失败: %w", err)
	}
	entities, err := fixtures.LoadEntities(fxDir)
	if err != nil {
		return fmt.Errorf("载入固件数据失败: %w", err)
	}
	report.Info("测试数据：%s，固件 %d 项", fx, len(entities))

	checks := NewChecks(baseURL, token, http.NewClient(60*time.Second))
	checks.mockHostOverride = cfg.Smoke.MockHost
	checks.fx = fx
	checks.entities = entities

	if keep {
		report.Info("--keep：不清场（沿用库里已有的冒烟数据）")
	} else {
		resetSmokeData(checks)
	}

	report.Header("接口冒烟")
	report.Info("目标服务：%s", baseURL)
	drainStalePerfExecutions(checks)
	runBatches(checks, only)
	failed := checks.summary()
	if failed > 0 {
		return fmt.Errorf("%d 项冒烟未通过", failed)
	}
	report.Info("冒烟全部通过")
	return nil
}

// resetSmokeData 删掉上一轮冒烟留下的 ops 对象，并解掉 perf 域残留的领取关系（S-270）。
//
// 只删 fixtures 点名的那几条（ops 域的机器 / 动作 / 编排 / 制品）——按名字删而不是
// 清表：真实业务数据可能与冒烟数据同库，清表会误伤。删失败只警告不中断（空表也报警
// 会让首次运行看起来很糟）。
// smokePoolPrefixes：冒烟自建 perf 池的统一名单（S-274）——perf_pool2 预清与 resetSmokeData 兜底共用，防两处漂移。
func smokePoolPrefixes() []string {
	return []string{"冒烟轮询池", "冒烟最闲池", "冒烟独占池", "冒烟离线释放池"}
}

// smokePoolPrefixMatch：池名是否命中冒烟白名单前缀。
func smokePoolPrefixMatch(name string) bool {
	for _, prefix := range smokePoolPrefixes() {
		if strings.HasPrefix(name, prefix) {
			return true
		}
	}
	return false
}

func resetSmokeData(c *Checks) {
	report.Header("清理上一轮冒烟数据")
	removed := 0
	// 顺序有讲究：**先删引用方，再删被引用方**。pipeline 引用 action 与 node，
	// 若先删 action/node，剩下的 pipeline 会引用不存在的 id，跑起来报「动作不存在」。
	// 制品无入边；run 记录见下。
	//
	// run 要**先收 id 再删**：ops_run 没有列表接口，只有按 pipeline 归集的
	// `pipelines/{id}/runs`。若先把 pipeline 删了，就再也查不到它的 run 了。
	// 而 run 留着会出问题：自增 id 复用后，新 pipeline 查历史会把上一轮的 run
	// 一起带出来——表现为「新建的编排读到上一次的步骤」。
	runIDs := collectRunIDs(c)
	// 直接删列表里的全部对象（nodes / actions / pipelines / artifacts）：
	// 这些表用**物理删**，冒烟建的最后都要清掉，才能让下一轮幂等。
	// ops_run 由 collectRunIDs 先收 id、这里之后删（见下）。
	for _, path := range []string{
		"/api/v1/ops/pipelines", "/api/v1/artifacts",
		"/api/v1/ops/actions", "/api/v1/ops/nodes",
	} {
		rows := c.expectList("GET "+path, c.get(path), 0)
		for _, row := range rows {
			// FP-13：环境资产不进清场——W4 真实引擎包制品（category=ENGINE 且非 smoke- 前缀）
			// 被 engine_pack.artifact_id 引用着，删除守卫会（正确地）挡下并报 1005。
			// 冒烟只清自己建的：SMOKE 类制品 + smoke- 前缀的 ENGINE 类（引擎段自传自清的余量）。
			if path == "/api/v1/artifacts" {
				name := stringValue(row["name"])
				category := stringValue(row["category"])
				if category == "ENGINE" && !strings.HasPrefix(name, "smoke-") {
					continue
				}
			}
			c.delExpect("DELETE "+path+"/{id}", fmt.Sprintf("%s/%d", path, numberValue(row["id"])), 0)
			removed++
		}
	}
	for _, id := range runIDs {
		c.delExpect("DELETE /api/v1/ops/runs/{runId}", fmt.Sprintf("/api/v1/ops/runs/%d", id), 0)
	}
	// **perf 域的领取关系也要解**（S-270）：执行机 claim 池作业时平台落三处状态——
	// perf_execution 置 RUNNING、perf_execution_node 落持有行（谁领了哪单）、
	// executor_node.running_tasks +1；正常由回传（report）「交割」收尾：删持有行 + 计数 -1。
	// 上一轮若死在 claim 与 report 之间（进程被杀 / 断言假红后没走到交割），这三处就漏在库里：
	// 持有行跨轮累积、计数虚高，下一轮 LEAST_BUSY 挑不中最闲机、陈年 PENDING 还会被池外机
	// 领走——池内 / 池外断言假红（--fresh 重建库全绿、非 fresh 必红，即此因）。照 S-242
	// 「先解引用再删」同款：清场先把领取关系交割掉，再谈删别的。两步都幂等：目标不在
	// （全新库 / 上轮已交割）不算失败。
	//
	// 在途口径与心跳 holdings 一致：PENDING / RUNNING / STOPPED 都算还没交割。执行列表
	// 每项目只回最新 100 条，窗口外的陈年漏单靠「从本轮起每轮跑完即交割、不再新增」兜底。
	P := c.workspaceP()
	released := 0
	// 项目可能还没建（全新库 / --only 首跑）：列表不通就整个跳过，与下面 members 的容忍一致。
	if resp := c.get(P + "/executions"); resp.StatusCode == 200 {
		if body := map[string]any{}; json.Unmarshal([]byte(resp.Body), &body) == nil {
			if code, _ := body["code"].(float64); code == 0 {
				for _, row := range c.expectList("GET "+P+"/executions（清场清点）", resp, 0) {
					switch stringValue(row["status"]) {
					case "PENDING", "RUNNING", "STOPPED":
						// 在途：下面交割
					default:
						continue // 已交割的历史执行不动
					}
					eid := numberValue(row["id"])
					// 交割用 FAILED 不用 SUCCESS：清场是「回收在途」，不伪造一次成功压测。
					// 回传口幂等（重复回传整体覆盖）且不看旧状态，重跑不炸；执行已不在（1004）容忍。
					v := viewOf(c.post(fmt.Sprintf("%s/executions/%d/report", P, eid),
						map[string]any{"status": "FAILED"}))
					if v.Code == 0 {
						released++
					} else if v.Code != 1004 {
						c.truthy("POST .../executions/{id}/report（清场交割）", false,
							fmt.Sprintf("executionId=%d code=%d msg=%s", eid, v.Code, v.Message))
					}
				}
			}
		}
	}
	// perf 池兜底清理（S-274）：批中途被杀时 perf_pool2 的 defer 不执行，残留的「冒烟*」池
	// 会漏到下一轮（预清虽能兜住，但全局清场负责让任意时刻的库回到干净基线）。只删冒烟前缀
	// 池（白名单，共享环境不碰用户自建池）；池不存在（全新库/已清）幂等容忍。
	if resp := c.get("/api/v1/ops/pools"); resp.StatusCode == 200 {
		if body := map[string]any{}; json.Unmarshal([]byte(resp.Body), &body) == nil {
			if code, _ := body["code"].(float64); code == 0 {
				pools := 0
				for _, row := range c.expectList("GET /api/v1/ops/pools（清场清点）", resp, 0) {
						if smokePoolPrefixMatch(stringValue(row["name"])) {
						c.delExpect("DELETE /api/v1/ops/pools/{id}（清场兜底）", fmt.Sprintf("/api/v1/ops/pools/%d", numberValue(row["id"])), 0)
						pools++
					}
				}
				if pools > 0 {
					report.Info("清场：删除残留冒烟池 %d 个", pools)
				}
			}
		}
	}
	// 执行机计数复位：offline 的回收（NodeOfflineReleaser）只删持有行**不还计数**（不跨插件写
	// executor 表），走「离线回收」漏掉的 running_tasks 只能靠注册握手归零（注册即置 0）。
	// 按名只动冒烟自己的三台机；全新库还没预建（1004）容忍。
	for _, name := range []string{"pool-smoke-a", "pool-smoke-b", "pool-smoke-c"} {
		v := viewOf(c.post("/api/v1/nodes/register", map[string]any{"name": name}))
		if v.Code != 0 && v.Code != 1004 {
			c.truthy("POST /api/v1/nodes/register（清场复位 "+name+"）", false,
				fmt.Sprintf("code=%d msg=%s", v.Code, v.Message))
		}
	}
	// **infra 域也要清**（ops 之外的重灾区）：systems / projects / users / roles。
	// 只清 ops 时，第二轮全量冒烟会在 `POST /systems` 撞「系统标识已存在」(1005)，
	// 并连锁殃及下游（项目建不了 → 用例/缺陷全挂）。
	//
	// **只删 fixtures 点名的那一批**：admin 与内置角色（ADMIN / VIEWER）一律不删
	// ——删了 admin 自己登不进去，删内置角色会让后续授权断言失去参照。
	//
	// 路径参数按**真实契约**来（踩过两次坑）：
	//   · DELETE /systems/{code}     —— 参数是 **code 不是 id**（传 id 删不中）
	//   · DELETE /projects/{slug}     —— 参数是 slug
	//   · 删 project 前必须**先删成员**（/members/{userId}），否则引用挡着删不干净
	infra := 0
	slug := c.entity("workspace.projectSlug")
	systemCode := c.entity("workspace.systemCode")
	if slug == "" {
		slug = "pay"
	}
	if systemCode == "" {
		systemCode = "it-sys"
	}
	// 冒烟建的账号：fixtures accounts + 已知的冒烟专用后缀（白名单，不用 Contains(name,"")）
	smokeUsers := map[string]bool{}
	if c.fx != nil {
		for _, acct := range c.fx.Accounts.Accounts {
			smokeUsers[acct.Username] = true
		}
	}
	for _, name := range []string{"qa01", "qa-lead", "totp-demo", "captcha-demo",
		"defect-viewer", "board-viewer", "proj-viewer", "it-user", "it-user2"} {
		smokeUsers[name] = true
	}
	for _, row := range c.expectList("GET /api/v1/users", c.get("/api/v1/users"), 0) {
		if name := stringValue(row["username"]); name != "" && smokeUsers[name] {
			c.delExpect("DELETE /api/v1/users/{id}", fmt.Sprintf("/api/v1/users/%d", numberValue(row["id"])), 0)
			infra++
		}
	}
	// 先摘成员再删项目本身。**创建者删不掉**（产品返回 1006「不能移除项目创建者」）——
	// 这是设计使然（否则项目无主），清场时容忍：对应的 delExpect 见下。
	// 全新库上项目还没建（本轮才建），members 列表可能 1004/404——没有项目就没有要清的成员。
	var members []map[string]any
	if resp := c.get("/api/v1/projects/" + slug + "/members"); resp.StatusCode == 200 {
		if body := map[string]any{}; json.Unmarshal([]byte(resp.Body), &body) == nil {
			if code, _ := body["code"].(float64); code == 0 {
				members = c.expectList("GET /api/v1/projects/{slug}/members", resp, 0)
			}
		}
	}
	for _, member := range members {
		uid := numberValue(member["userId"])
		// 创建者 → 容忍 1006；普通成员 → 要求 0。
		// 不猜哪个是创建者（列表未必给这个字段），按**实际返回**分别记账：
		// 两者只要不报「意外错误」就算清到了位。
		if resp := c.del(fmt.Sprintf("/api/v1/projects/%s/members/%d", slug, uid)); resp.StatusCode == 200 {
			body := map[string]any{}
			_ = json.Unmarshal([]byte(resp.Body), &body)
			if code, _ := body["code"].(float64); code == 0 || code == 1006 {
				infra++
				continue
			}
			c.truthy("DELETE /api/v1/projects/{slug}/members/{userId}（清场）", false,
				fmt.Sprintf("code=%v msg=%v", body["code"], body["message"]))
			continue
		}
		c.truthy("DELETE /api/v1/projects/{slug}/members/{userId}（清场）", false, "请求失败")
	}
	// 落库类**幂等清场**：目标可能在、也可能已被上一轮删掉。
	// **0（删到了）与 1004（本来不在）都算达成目的**——只写一个都会在另一种情形成立时报假失败
	// （先前写死 1004，结果这一轮真删成功反而报错）。故按实际返回码分别记账。
	infra += tolerateDelete(c, "DELETE /api/v1/projects/{slug}", "/api/v1/projects/"+slug)
	// 系统用 code 作路径参数（不是 id）
	infra += tolerateDelete(c, "DELETE /api/v1/systems/{code}", "/api/v1/systems/"+systemCode)
	report.Info("清理完成：删除 %d 个 ops 对象 + %d 条运行记录 + %d 笔领取交割 + %d 个 infra 对象", removed, len(runIDs), released, infra)
}

// collectRunIDs 收出全部待删的运行 id（在 pipeline 还在时查）。
func collectRunIDs(c *Checks) []int64 {
	seen := map[int64]bool{}
	var ids []int64
	pipelines := c.expectList("GET /api/v1/ops/pipelines", c.get("/api/v1/ops/pipelines"), 0)
	for _, pipeline := range pipelines {
		pipelineID := numberValue(pipeline["id"])
		for _, run := range c.expectList("GET /api/v1/ops/pipelines/{id}/runs",
			c.get(fmt.Sprintf("/api/v1/ops/pipelines/%d/runs", pipelineID)), 0) {
			if id := numberValue(run["id"]); id > 0 && !seen[id] {
				seen[id] = true
				ids = append(ids, id)
			}
		}
	}
	return ids
}

// runBatches 按序跑批次；only 非空时只跑列出的那几个（逗号分隔）。
func runBatches(c *Checks, only string) {
	if only == "" {
		runAPISmokeChecks(c)
		return
	}
	want := map[string]bool{}
	for _, name := range strings.Split(only, ",") {
		if n := strings.TrimSpace(name); n != "" {
			want[n] = true
		}
	}
	skipped := 0
	for _, batch := range apiSmokeBatches {
		if !want[batch.name] {
			skipped++
			continue
		}
		batch.run(c)
	}
	if skipped > 0 {
		report.Info("按 --only 跳过 %d 个批次（只跑：%s）", skipped, only)
	}
}

// buildAllPlugins 打包全部插件产物（失败即中止）。
func buildAllPlugins(root string) error {
	report.Header("构建插件产物")
	names, err := pluginDirs(pluginSrcRoot())
	if err != nil {
		return err
	}
	// 清掉上一代产物：插件形态会变（zip→jar），残留旧包会被当成两个插件
	outDir := pluginsOutDir()
	if isDir(outDir) {
		entries, err := os.ReadDir(outDir)
		if err == nil {
			for _, e := range entries {
				if strings.HasSuffix(e.Name(), ".jar") || strings.HasSuffix(e.Name(), ".zip") {
					_ = os.Remove(filepath.Join(outDir, e.Name()))
				}
			}
		}
	}
	failures := 0
	for _, name := range names {
		if _, err := buildPluginOne(filepath.Join(pluginSrcRoot(), name), outDir, classesDir()); err != nil {
			report.Info("插件 %s 打包失败，跳过：%s", name, err)
			failures++
		}
	}
	if failures > 0 {
		return fmt.Errorf("%d 个插件打包失败", failures)
	}
	report.Info("%d 个插件产物就绪", len(names))
	return nil
}

// tolerateDelete 清场用：删除请求「成功」或「本来就不存在」都算达成目的，返回 1；其余返回 0 并报失败。
//
// 为什么不直接用 delExpect(…, 0)：清场跑在**非干净库**上（上一轮可能已删、也可能从没建），
// 写死一个期望码必在另一种情形成立时报假失败——本次实测两种都踩到过。
func tolerateDelete(c *Checks, label, path string) int {
	resp := c.del(path)
	body := map[string]any{}
	_ = json.Unmarshal([]byte(resp.Body), &body)
	code, _ := body["code"].(float64)
	// 「本来不在」有两种外显：业务码 1004（HTTP 200 信封）或路由层直接 404——
	// 清场在全新库（项目从没建过）与旧库（上一轮已删）两种形态下跑，都得算达成目的。
	if resp.StatusCode == 200 && code == 0 {
		return 1
	}
	if code == 1004 || resp.StatusCode == 404 {
		return 1
	}
	c.truthy(label+"（清场）", false, fmt.Sprintf("HTTP %d code=%v msg=%v", resp.StatusCode, body["code"], body["message"]))
	return 0
}
