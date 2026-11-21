package tasks

import (
	"fmt"
	"sort"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// deploy --changed：全量 deploy 的**增量版**（S-214 余①，2026-11-11 登记）。
//
// 此前是两条命令各管一段：全量 deploy（构建 + 重建镜像 + 等就绪，分钟级）与
// deploy_plugins --changed（只换插件 jar + 热加载，秒级）——先跑哪个、什么时候该
// 换道，靠人记。本命令把判定合成一条：
//
//	改动面 = 已提交改动（基准＝上次发布的提交）∪ 工作区未提交改动
//	├─ 宿主侧（内核/前端/构建配置）也改了 → 转全量 deploy：宿主 jar 变了影响
//	│   所有插件的装载（类加载、SQL 目录、路由记号），只换插件不安全
//	├─ 只改了插件 → mvn compile → 逐个 build_plugin → deploy_plugins（秒级）
//	└─ 都没改（只有 docs/tools 等部署无关文件）→ 明说「无需部署」，不装忙
//
// 与 --fresh 互斥：--fresh 是连数据卷一起删的全量重建，没有「增量」语义。
// 容器必须**正在跑**：增量发布靠热加载运行中的实例，容器不在跑时先全量 deploy。
func runDeployChanged(opts []config.Option, args []string) error {
	if hasFlag(args, "--fresh") {
		return fmt.Errorf("--fresh 与 --changed 互斥：--fresh 是连数据卷一起删的全量重建，请直接用 deploy --fresh")
	}
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	committed, err := computeChanged(flagValue(args, "--base"))
	if err != nil {
		return err
	}
	wtPlugins, err := workingTreePluginIDs()
	if err != nil {
		return err
	}
	wtHost, wtHostFiles, err := hostWorktreeChanged()
	if err != nil {
		return err
	}
	pluginIDs, hostChanged, hostFiles := classifyDeploySurface(committed, wtPlugins, wtHost, wtHostFiles)

	report.Header("deploy --changed：改动面判定")
	reportChanged(&changedPlugins{
		Base: committed.Base, Plugins: pluginIDs,
		HostChanged: hostChanged, HostFiles: hostFiles, Files: committed.Files,
	}, pluginIDs)

	if !hostChanged && len(pluginIDs) == 0 {
		report.Info("改动面不含宿主与插件（可能只有 docs/tools 等部署无关文件）→ 无需部署")
		return nil
	}
	if hostChanged {
		report.Info("宿主侧有改动 → 插件热加载不够，转全量 deploy（重建宿主 jar + 镜像）")
		return runDeployFull(opts, args)
	}

	// 增量的前提是容器在跑：热加载与 docker compose cp 都以它为前提。
	base := fmt.Sprintf("http://127.0.0.1:%d", envInt("APP_PORT", 8080))
	if err := probeHealth(base); err != nil {
		return fmt.Errorf("容器不在跑（%v）——增量发布要热加载运行中的实例，请先跑一次全量 deploy", err)
	}

	report.Header("仅插件改动：增量打包 + 发布")
	// 先编译（build_plugin 用的是 target/classes 里的类——源码改了不编译，打进去的是旧类），
	// compile 是 Maven 的增量编译，比全量 package 便宜得多。
	if err := runMaven(cfg, "compile"); err != nil {
		return fmt.Errorf("mvn compile 失败：%w", err)
	}
	for _, id := range pluginIDs {
		if err := runBuildPlugin(id, "", ""); err != nil {
			return err
		}
	}
	// S-310：无热加载——插件变更一律走完整 deploy
	// S-310：无热加载增量链——插件变更一律走完整 deploy（构建→打包→compose 重建→重启）
	return runDeployFull(nil, nil)
}

// classifyDeploySurface 把「已提交 ∪ 工作区」的改动面归成增量发布的结论：
// 要重打的插件 id（去重排序）、宿主是否要重建、（诊断用）宿主命中的文件。
// 独立成纯函数是为可单测——这个判定是增量发布的心脏，判错就是「改了没生效」。
func classifyDeploySurface(committed *changedPlugins, wtPlugins []string, wtHost bool, wtHostFiles []string) (ids []string, hostChanged bool, hostFiles []string) {
	seen := map[string]bool{}
	for _, id := range committed.Plugins {
		if !seen[id] {
			seen[id] = true
			ids = append(ids, id)
		}
	}
	for _, id := range wtPlugins {
		if !seen[id] {
			seen[id] = true
			ids = append(ids, id)
		}
	}
	sort.Strings(ids)
	hostChanged = committed.HostChanged || wtHost
	hostFiles = append(hostFiles, committed.HostFiles...)
	hostFiles = append(hostFiles, wtHostFiles...)
	sort.Strings(hostFiles)
	return ids, hostChanged, hostFiles
}

// probeHealth 单次探活：容器在跑且应用就绪才算通过（增量发布的入口前提）。
func probeHealth(base string) error {
	client := http.NewClient(3 * time.Second)
	resp, err := client.Get(base+"/health", nil)
	if err != nil {
		return err
	}
	if resp.StatusCode != 200 {
		return fmt.Errorf("/health 回 HTTP %d", resp.StatusCode)
	}
	return nil
}
