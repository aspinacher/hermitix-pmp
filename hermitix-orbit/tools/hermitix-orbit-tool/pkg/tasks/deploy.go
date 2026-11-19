package tasks

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// deploy：构建产物 → 重建并启动**全栈**容器（应用 + MySQL + Redis + 对象存储 + 可观测栈）。
//
// 规范要求每个大阶段结束重建一次容器再进下一阶段，本任务把
// 「构建 → 清理 → 重建 → 等就绪」封成一条命令——**构建这一步由本任务自己跑**
// （`clean package` + `build_plugin`），不要指望调用方先手动打包（见 runDeploy 里的说明）。
//
// **镜像内不编译**：产物在宿主机做好，`.dockerignore` 只放行 `target/hermitix-orbit.jar` 与
// `target/plugins/`，镜像只把两样摆进 JRE（见 Dockerfile）。错配风险由本任务的「先构建」消除。
//
// 已知的项目假定（换项目要改这里）：编排文件固定为仓库根 docker-compose.yml、
// 可观测栈的 profile 名固定 observability、探活端口取 --port 或 APP_PORT。
// 都是单点常量，改起来一目了然，暂不为此加配置键。
type deployTask struct{}

func (deployTask) Run(opts []config.Option) error { return runDeploy(opts, nil) }

func (deployTask) RunWith(opts []config.Option, args []string) error { return runDeploy(opts, args) }

func (deployTask) Desc() string {
	return "构建产物 + 重建并启动全栈容器（--changed 增量：只换改动到的插件）"
}

func init() { Register("deploy", deployTask{}) }

// runDeploy 是 deploy 的入口：--changed 走增量判定（S-214 余①），其余走全量。
func runDeploy(opts []config.Option, args []string) error {
	if hasFlag(args, "--changed") {
		return runDeployChanged(opts, args)
	}
	return runDeployFull(opts, args)
}

// runDeployFull 全量 deploy：构建全部产物 → 重建镜像 → 等就绪 → 核对指纹。
func runDeployFull(opts []config.Option, args []string) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	fresh := hasFlag(args, "--fresh")
	noBuild := hasFlag(args, "--no-build")
	noObservability := hasFlag(args, "--no-observability")
	// 复用现成产物（默认**不**复用）：默认会先 `clean package` + `build_plugin`。
	reuseArtifacts := hasFlag(args, "--reuse-artifacts")
	// 探活端口：APP_PORT > deploy 自己的默认 **8080**。
	// 不用 cfg.App.Port——那是**冒烟**用的端口（18080），拿它探活必然超时
	// （实测：应用 healthy 但 deploy 报「未在 180s 内就绪」，探错端口）。
	port := envInt("APP_PORT", 8080)

	compose := filepath.Join(RepoRoot(), "docker-compose.yml")
	if !isFile(compose) {
		return fmt.Errorf("缺少编排文件：%s", compose)
	}

	// **先构建产物，再建镜像**——本任务的说明是「构建 → 清理 → 重建 → 等就绪」，
	// 那就必须真的构建。此前只 `ensureArtifacts()` 检查存在性，于是「改了前端/后端 →
	// deploy → 容器里没变」：镜像是拿上一次的 jar 做的，容器里跑的是旧代码，而日志照样说
	// 「部署完成」。这类「看起来成功、其实用旧货」的失败最难查，必须由工具堵死。
	//
	// **不再用 `mvn clean`**（2026-11-08，S-211 之后）：① clean 会把 `target/` 整个删掉——
	// 而**后台跑着的测试**正在用 `target/test-tmp/` 里的 SQLite 库，Windows 上文件被占、
	// 删不掉 → `mvn clean` 直接失败，**部署与测试撞车**（后台执行一落地就撞上，实测过一次）。
	// （S-232 P1 后连「清 target/classes/static」也不再需要——前端产物已出库到 target/frontend-dist/，
	// mvn 里再没有会累积的前端哈希文件。）
	//
	// **-DskipTests**：deploy 只负责「构建产物 → 重建容器」，**全量测试是 `mvn test` 的事**
	// （S-22 实测：全量测试是这一步最慢的一段，跑在每次 deploy 里纯属浪费）。
	// 要验逻辑先 `mvn test`，要验形态再 `deploy`——两件事分开。
	if reuseArtifacts {
		report.Info("按 --reuse-artifacts 跳过构建，直接复用现有 target/ 产物")
	} else {
		report.Header("构建产物")
		// **前端先构建**（S-232 P1 分离部署）：产物落在 `target/frontend-dist/`（仓库外、不入库、
		// 不进 jar），后端容器经 compose 卷把它挂到 `/app/web`（`WEB_DIR`）——前端与后端各自发版。
		// deploy 每次都重新构建 ⇒ 挂给容器的必是刚构建的那份；「改了前端没跑 build → jar 里是旧页面
		// 且无任何报错」的老坑随产物出库一起消失（产物不再入库，无从陈旧）。
		if err := runBuildFrontend(nil); err != nil {
			return fmt.Errorf("前端构建失败：%w", err)
		}
		// 产物就位检查：卷挂的就是这个目录，缺 index.html 说明构建半路失败——
		// 宁可现在报错，也不要起一个「后端探活健康、页面全 404」的栈（waitHealth 探的是 /health）。
		if err := ensureFrontendDist(); err != nil {
			return err
		}
		// 后端 jar：static/ 已出库（S-232 P1），package 一次即可——原先「两遍 package + 清
		// target/classes/static」的舞蹈只为对抗「前端产物写进 Java 源码树」，锚点搬家后连根消失。
		if err := runMaven(cfg, "-DskipTests", "package"); err != nil {
			return fmt.Errorf("mvn package 失败：%w", err)
		}
		report.Info("生成插件产物（target/plugins/<id>.jar）")
		if err := runBuildPlugin("", "", ""); err != nil {
			return fmt.Errorf("生成插件产物失败：%w", err)
		}
	}

	// 产物必须齐：.dockerignore 只放行 target/hermitix-orbit.jar 与 target/plugins/，
	// 缺一个就是构建期失败（比跑到一半才报更直白）。
	if err := ensureArtifacts(); err != nil {
		return err
	}

	// **镜像自检**（S-239）：本次部署要起的镜像里缺的，经国内镜像源补拉——
	// 否则 compose up 会在半路因 Docker Hub 不通而失败（2026-11-12 实测：
	// 重置后的 Docker Desktop 镜像全空）。按 profile 过滤，别替用不到的 profile 白拉。
	activeProfiles := map[string]bool{}
	if !noObservability {
		activeProfiles["observability"] = true
	}
	if err := ensureImages(compose, activeProfiles); err != nil {
		return err
	}

	if fresh {
		report.Header("清理旧容器与数据卷")
		// 数据卷一起删 = 数据库 / 缓存 / 对象存储全部干净重来
		cName, cBase := composeCommand()
		cArgs := append(cBase, "-f", compose, "--profile", "observability", "down", "-v", "--remove-orphans")
		_ = shell.Run(RepoRoot(), cName, cArgs...)
	}

	report.Header("重建并启动容器")
	// 构建信息注入（S-122）：git 提交 + 构建时刻经环境变量传下去，compose 的 `${APP_*}`
	// 插值后给应用容器，「关于」页据此展示。取不到 git（非仓库）则留空，不影响部署。
	gitHead := ""
	if out, err := shell.Output(RepoRoot(), "git", "rev-parse", "--short", "HEAD"); err == nil {
		gitHead = out
	}
	os.Setenv("APP_GIT_COMMIT", gitHead)
	os.Setenv("APP_BUILD_TIME", time.Now().Format("2006-01-02 15:04:05"))
	// 就绪窗口先算好：容器部署**专用**（deploy.waitSec，默认 180s）——20+ 插件逐个建表 +
	// 注册路由实测约 2.5 分钟（smoke.waitSec 90s 是本地起 jar 的口径，套用会误报未就绪）。
	// **`--fresh` 要更长的窗口**（2026-11-08 实测踩到）：重建数据卷 ⇒ 所有表都是新建，
	// 实测 fresh 建表 + 启动约 190s 刚好越过 180s——应用其实已起来，deploy 却报「未就绪」，
	// **报错与应用状态相反**，最容易被误判成部署失败而重跑。故 fresh 单独给更长窗口。
	waitSec := cfg.Deploy.WaitSec
	if fresh {
		waitSec = freshWaitSec(cfg.Deploy.WaitSec)
	}
	// **全局参数必须放在子命令之前**：`-f` / `--profile` 是 compose 的顶层参数，
	// 放到 `up` 后面会报 `unknown shorthand flag: 'f' in -f`（compose v5 实测）。
	// 顺序：docker compose -f <file> [--profile P] up [up 的参数]（composeUpArgs 封装）。
	cName, cBase := composeCommand()
	// **S-22 余项：两段式 up**——
	// 段1 全栈起（**不带 --force-recreate**）：db / redis / grafana 等在就不动（不再每轮跟着
	// app 一起重建 + 闪断），缺失才补起；可观测栈默认随全栈起（部署完即有图表、压测样本也有落库目标）。
	profile := ""
	if !noObservability {
		profile = "observability"
	}
	if err := shell.Run(RepoRoot(), cName, composeUpArgs(cBase, compose, profile, nil, false, false, 0)...); err != nil {
		return fmt.Errorf("docker compose up（全栈）失败：%w", err)
	}
	// 段2 只重建 app：镜像每轮 deploy 都换（新 jar），必须 --force-recreate；--build 同前。
	// **就绪改事件驱动（S-22 余项）**：--wait 由 compose 等容器 healthcheck 通过才返回，
	// 取代「固定窗口轮询 /health」——不再有「窗口耗尽报失败、应用其实已起来」的错位；
	// 窗口语义由 --wait-timeout 承接（口径不变）。
	upApp := composeUpArgs(cBase, compose, "", []string{"app"}, !noBuild, true, waitSec)
	if err := shell.Run(RepoRoot(), cName, upApp...); err != nil {
		return fmt.Errorf("docker compose up（重建 app，等就绪超时 %ds）失败：%w；查看日志：docker compose logs -f app", waitSec, err)
	}

	base := fmt.Sprintf("http://127.0.0.1:%d", port)

	// **版本核对**（部署后的第一件事）：容器自报的构建指纹必须与宿主产物一致。
	// 不做这一步，就可能在「一切正常」的日志下跑着旧代码——曾真实发生：deploy 报「部署完成」，
	// 容器里却是几小时前的 jar，改了前端界面毫无变化，排查时先怀疑代码再怀疑构建，绕了很久。
	// **无条件核对**：复用产物时才是最该核对的（镜像可能还是上一轮的），
	// 所以这里不设开关。核对很便宜（读两个文件 + 一次 /health），没有理由省。
	if err := verifyBuildHash(base); err != nil {
		return err
	}
	// 插件 jar 指纹核对（S-274）：宿主 target/plugins/*.jar ↔ 容器逐个 sha256 一致。
	if err := verifyAllPluginDigests(); err != nil {
		return err
	}
	extra := ""
	if !noObservability {
		extra = "（含可观测栈：Prometheus / Grafana / InfluxDB）"
	}
	report.Info("部署完成：%s%s（首次打开进入「创建管理员」；日志：docker compose logs -f app）", base, extra)
	return nil
}

// ensureFrontendDist 确认前端产物已就位（S-232 P1 分离部署）。
//
// deploy 流程＝「构建前端 → 打后端 jar → 起容器」；容器经 compose 卷把 `target/frontend-dist/`
// 挂到 `/app/web`（`WEB_DIR`）托管页面。卷挂的是宿主目录，构建若半路失败目录里就没有
// index.html ⇒ 起出来的是「后端探活健康、页面全 404」的栈——waitHealth 探的是 /health，
// 发现不了。故在打包前显式确认一次，把失败提前到最直观的位置。
func ensureFrontendDist() error {
	index := filepath.Join(RepoRoot(), "target", "frontend-dist", "index.html")
	if !isFile(index) {
		return fmt.Errorf("前端产物缺失（%s 不存在）——构建可能半路失败；可单独跑 hermitix-orbit-tool build_frontend 复现排查", index)
	}
	return nil
}

// composeUpArgs 组装一段 `docker compose up` 的参数（S-22 余项：只重建 app + 就绪事件驱动）。
//
// 段语义由 services 决定：全栈段（services 空 = 所有服务）**不带 --force-recreate**——
// 已存在的服务原样保留、缺失的补起；app 段（services=["app"]）带 --force-recreate——
// 镜像每轮 deploy 都重建，app 必须换新，其余服务不动不闪断。
// wait=true 时带 --wait --wait-timeout <sec>：就绪等待由 compose 等容器 healthcheck
// （事件驱动）承接，窗口语义（deploy.waitSec / fresh 加长）由 timeout 承接。
// **全局参数（-f / --profile）必须在子命令之前**（compose v5 实测：放到 up 后报
// `unknown shorthand flag: 'f' in -f`）。
func composeUpArgs(cBase []string, compose, profile string, services []string, build, wait bool, waitSec int) []string {
	args := append([]string(nil), cBase...)
	args = append(args, "-f", compose)
	if profile != "" {
		args = append(args, "--profile", profile)
	}
	args = append(args, "up", "-d", "--remove-orphans")
	if len(services) > 0 {
		args = append(args, "--force-recreate")
	}
	if build {
		args = append(args, "--build")
	}
	if wait {
		args = append(args, "--wait", "--wait-timeout", strconv.Itoa(waitSec))
	}
	return append(args, services...)
}

// freshWaitSec 「重建数据卷」时的等待窗口（秒）。
//
// **为什么要单独给**：重建 ⇒ 所有表都是**新建**（普通 deploy 走 `create table if not exists`，
// 表在、秒过）。实测 fresh 的建表 + 启动约 **190s**，而默认窗口是 180s——
// 于是**应用已经起来了**（`/health` 200、Jetty 已 Started），deploy 却报「未就绪」：
// **报错与应用状态相反**，最容易被误判成部署失败而重跑一遍。
//
// **取 2 倍**（不足则补到 10 分钟）：宁等多等，也别在服务其实活着时报失败。
func freshWaitSec(base int) int {
	doubled := base * 2
	if doubled < 600 {
		return 600
	}
	return doubled
}

// envInt 读环境变量为整数，取不到用 fallback。
func envInt(name string, fallback int) int {
	if raw := os.Getenv(name); raw != "" {
		var v int
		if _, err := fmt.Sscanf(raw, "%d", &v); err == nil {
			return v
		}
	}
	return fallback}

// ensureArtifacts 确认宿主机产物就位：`target/hermitix-orbit.jar` 与 `plugins/`。
//
// 缺失时**直接报错并指路**，不进 compose build——容器内已经没有补偿路径
// （不再编译 Java、不再调 build_plugin），缺产物只会让镜像缺 jar，起来才是运行时炸。
func ensureArtifacts() error {
	jar := filepath.Join(RepoRoot(), "target", "hermitix-orbit.jar")
	if !isFile(jar) {
		return fmt.Errorf("缺少产物 %s：请先执行 --task package", "target/hermitix-orbit.jar")
	}
	plugins := filepath.Join(RepoRoot(), "target", "plugins")
	if !isDir(plugins) {
		return fmt.Errorf("缺少产物目录 %s：请先执行 --task package", "target/plugins/")
	}
	if entries, err := os.ReadDir(plugins); err != nil || len(entries) == 0 {
		return fmt.Errorf("插件产物为空：请先执行 --task package")
	}
	report.Info("产物就位：target/hermitix-orbit.jar + target/plugins/（%d 项）", mustReadDir(plugins))
	return nil
}

// mustReadDir 读目录项数；失败按 0（调用方只是打印用）。
func mustReadDir(dir string) int {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0
	}
	return len(entries)
}

// verifyBuildHash 版本核对：容器自报的构建指纹（运行中 jar 的 sha256）必须与**宿主刚构建的
// 产物**逐字节一致。
//
// 容器里跑的就是 `COPY target/hermitix-orbit.jar /app/app.jar` 那一份，所以这个等式必然成立；
// 不成立即说明镜像是拿别的 jar 做的（没重建 / 用了缓存 / 产物被换过）。这类失败的现象是
// 「改了没生效」，与原因隔着镜像层，最难查——所以在**部署这一步**就把它拦下来。
func verifyBuildHash(base string) error {
	want, err := sha256File(filepath.Join(RepoRoot(), "target", "hermitix-orbit.jar"))
	if err != nil {
		return fmt.Errorf("算宿主产物指纹失败：%w", err)
	}
	client := http.NewClient(5 * time.Second)
	resp, err := client.Get(base+"/health", nil)
	if err != nil {
		return fmt.Errorf("读 /health 失败：%w", err)
	}
	var envelope struct {
		Data struct {
			BuildHash string `json:"buildHash"`
		} `json:"data"`
	}
	if err := json.Unmarshal(resp.Body, &envelope); err != nil {
		return fmt.Errorf("解析 /health 失败：%w", err)
	}
	got := envelope.Data.BuildHash
	if got == "" {
		return fmt.Errorf("版本核对失败：容器没有上报 buildHash——镜像里的应用过旧（还没有构建指纹），" +
			"请确认镜像已用新产物重建")
	}
	if got != want {
		return fmt.Errorf("版本核对失败：容器跑的不是宿主刚构建的那份产物（容器 %s ≠ 宿主 %s）——"+
			"多半是镜像没重建；带 --reuse-artifacts 时也请确认产物没被换过", short(got), short(want))
	}
	report.Info("版本核对通过：容器与宿主产物一致（%s）", short(want))
	return nil
}

// sha256File 算文件的 sha256（十六进制小写）。
func sha256File(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// short 取指纹前 12 位——报错里够认出「不是同一份」，又不必刷屏。
func short(hash string) string {
	if len(hash) <= 12 {
		return hash
	}
	return hash[:12]
}
