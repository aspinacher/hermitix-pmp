package tasks

import (
	"fmt"
	"os"
	"path/filepath"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// build_frontend：构建前端产物（S-232 P1：把前端构建**进自动化**）。
//
// ## 为什么要有它
//
// 此前**没有任何任务跑前端构建**——`deploy` / `package` 都只跑 `mvn package`，
// 而 Maven **不调用 npm**（`pom.xml` 里没有 frontend-maven-plugin）。
// 于是前端产物靠**人肉** `npm run build` 后写进 `app/backend/src/main/resources/static/`
// （那份目录**已入库**，699 个文件）。
//
// **后果**：改了前端源码但没跑 build ⇒ 打进 jar 的是**旧产物** ⇒
// 「界面没变」而**没有任何报错**（连 `deploy` 的**指纹核对都挡不住**——
// jar 指纹是对的，前端内容是旧的）。这是记忆里那条「前端资产陈旧坑」的根因。
//
// ## 做法
//
// ① `node_modules` 不在 ⇒ 先 `npm ci`（有 lockfile，用 ci 不用 install，保证可复现）；
// ② `npm run build`（Vite 产物落到 `resources/static/`）；
// ③ 报告产物规模。
//
// ## 与「产物不入库」的关系
//
// 分离部署（P1 余项）会把产物**移出 jar、移出 git**。本任务先把**构建**自动化，
// 让「产物从哪来」有唯一入口——那时再改落点即可，不必再动构建链。

type buildFrontendTask struct{}

func (buildFrontendTask) Run(opts []config.Option) error { return runBuildFrontend(opts) }

func (buildFrontendTask) RunWith(opts []config.Option, _ []string) error { return runBuildFrontend(opts) }

func (buildFrontendTask) Desc() string { return "构建前端产物（npm ci + vite build）" }

func init() { Register("build_frontend", buildFrontendTask{}) }

// 前端工程根（宿主前端；插件前端源码在同一 Vite 工程里，见 vite.config.ts）。
func frontendRoot() string {
	return filepath.Join(RepoRoot(), "app", "frontend")
}

// 前端产物的落点（Vite 的 outDir，见 vite.config.ts）。
func frontendOutDir() string {
	return filepath.Join(RepoRoot(), "target", "frontend-dist")
}

func runBuildFrontend(opts []config.Option) error {
	if _, err := config.Load(opts...); err != nil {
		return err
	}
	root := frontendRoot()
	if !isDir(root) {
		return fmt.Errorf("前端工程目录不存在：%s", relToRoot(root))
	}

	report.Header("构建前端")

	// ① 依赖：不在才装（有 lockfile 用 ci，保证可复现）
	if !isDir(filepath.Join(root, "node_modules")) {
		report.Info("安装前端依赖（npm ci）…")
		if err := shell.Run(root, "npm", "ci"); err != nil {
			report.Fail("npm ci 失败：%v", err)
			return err
		}
	} else {
		report.Info("node_modules 已存在，跳过安装")
	}

	// ② 构建
	report.Info("运行 vite build…")
	if err := shell.Run(root, "npm", "run", "build"); err != nil {
		report.Fail("前端构建失败：%v", err)
		return err
	}

	// ③ 报告产物（让人知道「构建出来的到底是什么」）
	out := frontendOutDir()
	count, size := dirStats(out)
	report.Info("前端产物：%s（%d 个文件，%.1f MB）", relToRoot(out), count, float64(size)/(1024*1024))
	return nil
}

// dirStats 统计目录里的文件数与总字节（只算文件，不递归进目录）。
func dirStats(dir string) (int, int64) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, 0
	}
	count := 0
	var size int64
	for _, entry := range entries {
		if entry.IsDir() {
			sub, subSize := dirStats(filepath.Join(dir, entry.Name()))
			count += sub
			size += subSize
			continue
		}
		info, err := entry.Info()
		if err != nil {
			continue
		}
		count++
		size += info.Size()
	}
	return count, size
}
