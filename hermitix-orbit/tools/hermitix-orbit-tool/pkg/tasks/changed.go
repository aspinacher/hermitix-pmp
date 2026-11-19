package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// 增量发布的**改动面判据**（S-214）。
//
// 为什么需要：插件是**独立可打包**的单元——改一个插件的源码，理想情况只重打那一个
// jar、只验那一个域，不必重打 25 个插件、不必重建宿主镜像、不必跑全量测试。
//
// 但「哪些插件改了」这件事必须**机器判**，不能靠人记：判错了会漏打（改了没生效，
// 症状是「改了没用」）或多打（白花时间，不算错但慢）。
//
// **判据**：git 改动面里落在 `app/plugins/<id>/` 下的文件 → 那个插件要重打。
// 取 diff 的基准可用 `--base` 指定（默认 `origin/main`），与 `coverage_diff` 同一口径。

// changedPlugins 是一次「改动面」的结论。
type changedPlugins struct {
	// Base 是 diff 的基准（git 修订或分支名）。
	Base string
	// Plugins 是受影响的插件 id（已排序、去重）。
	Plugins []string
	// HostChanged 为真表示**宿主**（内核 + 前端 + 构建配置）也改了——
	// 宿主改了就得重建宿主 jar，插件热加载不够。
	HostChanged bool
	// HostFiles 是判定「宿主变了」时命中的文件（给人看，说明为什么）。
	HostFiles []string
	// Files 是参与判定的全部改动文件（给人看）。
	Files []string
}

// pluginSrcPrefix 是插件源码在仓库里的相对路径前缀。
const pluginSrcPrefix = "app/plugins/"

// 宿主侧改动会**牵连**到宿主 jar 的路径前缀。
var hostChangePrefixes = []string{
	"app/backend/",              // 内核源码 + 资源 + 前端源码
	"pom.xml",                     // 构建配置（依赖、shade 排除、插件源码根）
	"docker-compose.yml",          // 编排
	"Dockerfile",                  // 镜像
	"app/frontend/", // 前端工程（独立列出，便于阅读）
}

// computeChanged 算出「相对 base 的改动面」：哪些插件要重打、宿主是否也要重建。
//
// **base 选什么很关键**：增量发布的语义是「**相对上次发布**改了什么」，不是「相对
// 某个分支改了什么」。用 `origin/main` 当默认基准是错的——实测它落后 HEAD **357 个
// 提交**（1154 个文件），于是每次都说「全改」，增量形同虚设。
//
// 故默认基准＝**上次发布的那个提交**——由部署时写进容器的 `APP_GIT_COMMIT` 给出
// （`deploy` 注入，容器自报，见 `/health` 与 `docker compose exec app echo $APP_GIT_COMMIT`）。
// 取不到（没部署过 / 容器不在）→ 回落到 `origin/main`，并在日志里说清用了哪个基准。
func computeChanged(base string) (*changedPlugins, error) {
	if base == "" {
		base = lastDeployedCommit()
	}
	if base == "" {
		base = "origin/main"
		report.Info("取不到上次发布的提交（容器不在？），回落基准：%s", base)
	}
	root := RepoRoot()

	// 用 `diff --name-only` 拿改动面；`...`（三点）＝与 base 的 merge-base 比，
	// 这样本地分支上的提交也算数（两点比的是共同祖先，会漏掉分支上的新提交）。
	out, err := gitOutput(root, "diff", "--name-only", base+"...HEAD")
	if err != nil {
		// 再试一次两点式：base 是本地分支名时三点式可能失败。
		out, err = gitOutput(root, "diff", "--name-only", base)
		if err != nil {
			return nil, fmt.Errorf("算改动面失败（git diff %s...HEAD）：%w", base, err)
		}
	}

	result := &changedPlugins{Base: base}
	seen := map[string]bool{}
	for _, line := range strings.Split(out, "\n") {
		f := strings.TrimSpace(strings.ReplaceAll(line, "\\", "/"))
		if f == "" {
			continue
		}
		result.Files = append(result.Files, f)

		if strings.HasPrefix(f, pluginSrcPrefix) {
			rest := strings.TrimPrefix(f, pluginSrcPrefix)
			id := rest
			if idx := strings.Index(rest, "/"); idx > 0 {
				id = rest[:idx]
			}
			if id != "" && !seen[id] {
				seen[id] = true
				result.Plugins = append(result.Plugins, id)
			}
			continue
		}

		for _, prefix := range hostChangePrefixes {
			if strings.HasPrefix(f, prefix) {
				result.HostChanged = true
				result.HostFiles = append(result.HostFiles, f)
				break
			}
		}
	}

	sort.Strings(result.Plugins)
	sort.Strings(result.HostFiles)
	return result, nil
}

// lastDeployedCommit 取「上次发布到容器里的那个提交」。
//
// 读法：容器环境变量 `APP_GIT_COMMIT`（`deploy` 注入）。读不到就问容器自己
// （`docker compose exec app printenv APP_GIT_COMMIT`）——宿主上没这个变量时
// 容器里可能有（变量是部署时注入的，不是宿主继承的）。
func lastDeployedCommit() string {
	if v := strings.TrimSpace(os.Getenv("APP_GIT_COMMIT")); v != "" {
		return v
	}
	cName, cBase := composeCommand()
	cArgs := append(cBase, "exec", "-T", "app", "printenv", "APP_GIT_COMMIT")
	out, err := shell.Output(RepoRoot(), cName, cArgs...)
	if err != nil {
		return ""
	}
	return strings.TrimSpace(out)
}

// pluginExists 判插件 id 在插件源码目录里是否真有那个目录。
func pluginExists(id string) bool {
	return isDir(filepath.Join(pluginSrcRoot(), id))
}

// resolveChangedPlugins 算出要重打的插件 id 列表，并把**不存在的插件**剔除。
//
// 为什么要剔：改动面里可能出现**已删除**的插件目录（`git diff` 会列出被删的文件）。
// 对着它打包会报「插件不存在」而中断整批——那是噪声，不是错误：删掉的插件
// 本来就不用重打（它的旧 jar 该由 `deploy` 清理）。
func resolveChangedPlugins(changed *changedPlugins) []string {
	out := make([]string, 0, len(changed.Plugins))
	for _, id := range changed.Plugins {
		if pluginExists(id) {
			out = append(out, id)
			continue
		}
		report.Info("插件 %s 的目录已不存在（已删除？），跳过重打", id)
	}
	return out
}

// reportChanged 打印改动面结论（人看的那份）。
func reportChanged(changed *changedPlugins, pluginIDs []string) {
	report.Info("改动基准：%s", changed.Base)
	report.Info("改动文件 %d 个", len(changed.Files))
	if len(pluginIDs) > 0 {
		report.Info("受影响的插件 %d 个：%s", len(pluginIDs), strings.Join(pluginIDs, ", "))
	} else {
		report.Info("受影响的插件：无")
	}
	if changed.HostChanged {
		report.Info("**宿主也改了**（%d 个文件）→ 须重建宿主 jar：%s",
			len(changed.HostFiles), truncate(strings.Join(changed.HostFiles, ", "), 200))
	} else {
		report.Info("宿主未改 → 可只换插件 jar，走插件热加载")
	}
}

// workingTreePluginIDs 列出**工作区**（未提交）里被改动的插件。
//
// 与 computeChanged 的区别：那个比的是「已提交的改动 vs base」，这个看的是
// 「还没提交的工作区改动」。开发中的常态是**改动还没提交**——只按 diff base 算
// 会漏掉正在写的东西，故增量打包要先看工作区。
func workingTreePluginIDs() ([]string, error) {
	root := RepoRoot()
	// `status --porcelain` 的输出形如 ` M path` / `?? path` / `R  old -> new`。
	out, err := gitOutput(root, "status", "--porcelain")
	if err != nil {
		return nil, fmt.Errorf("读工作区状态失败：%w", err)
	}
	seen := map[string]bool{}
	var ids []string
	for _, line := range strings.Split(out, "\n") {
		if len(line) < 4 {
			continue
		}
		path := strings.TrimSpace(line[3:])
		// 重命名写成 `old -> new`，取新路径
		if idx := strings.Index(path, " -> "); idx >= 0 {
			path = path[idx+4:]
		}
		path = strings.ReplaceAll(path, "\\", "/")
		if !strings.HasPrefix(path, pluginSrcPrefix) {
			continue
		}
		rest := strings.TrimPrefix(path, pluginSrcPrefix)
		id := rest
		if idx := strings.Index(rest, "/"); idx > 0 {
			id = rest[:idx]
		}
		if id != "" && !seen[id] {
			seen[id] = true
			ids = append(ids, id)
		}
	}
	sort.Strings(ids)
	return ids, nil
}

// hostWorktreeChanged 判工作区里宿主侧是否被改动。
func hostWorktreeChanged() (bool, []string, error) {
	root := RepoRoot()
	out, err := gitOutput(root, "status", "--porcelain")
	if err != nil {
		return false, nil, fmt.Errorf("读工作区状态失败：%w", err)
	}
	var files []string
	for _, line := range strings.Split(out, "\n") {
		if len(line) < 4 {
			continue
		}
		path := strings.ReplaceAll(strings.TrimSpace(line[3:]), "\\", "/")
		for _, prefix := range hostChangePrefixes {
			if strings.HasPrefix(path, prefix) {
				files = append(files, path)
				break
			}
		}
	}
	return len(files) > 0, files, nil
}

// pluginTestClasses 列出「某个插件对应的测试类」。
//
// **怎么对应**：插件的 Java 包与测试的包**同名同层**（`app/plugins/<id>/` 下的
// `com/bb_docs/hermitix/orbit/<pkg>/` ↔ `app/backend/src/test/java/com/bb_docs/hermitix/orbit/<pkg>/`），
// 故按目录扫 `*Tests.java` 即可——不用另维护一张映射表（那张表必然与代码漂移）。
//
// 例外：有些插件的测试不在同名目录下（如 plan 插件的测试在 `com/bb_docs/hermitix/orbit/plan/`，
// 但插件包名是 `com.bb_docs.hermitix.orbit.plan`，是对得上的）。扫不到时返回空切片，
// 由调用方决定是「全量跑」还是「跳过」。
func pluginTestClasses(id string) []string {
	pkg := pluginJavaPackage(id)
	if pkg == "" {
		return nil
	}
	dir := filepath.Join(RepoRoot(), "app", "backend", "src", "test", "java", filepath.FromSlash(pkg))
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil
	}
	var names []string
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), "Tests.java") {
			continue
		}
		names = append(names, strings.TrimSuffix(e.Name(), ".java"))
	}
	sort.Strings(names)
	return names
}

// pluginJavaPackage 取插件的 Java 包名（如 `com/bb_docs/hermitix/orbit/ops`）。
//
// 取法：扫插件目录下的 .java 文件，看它的**包声明**（比从路径推更准——路径上的
// 目录名未必等于包名）。
func pluginJavaPackage(id string) string {
	dir := filepath.Join(pluginSrcRoot(), id)
	var found string
	_ = filepath.Walk(dir, func(path string, info os.FileInfo, err error) error {
		if err != nil || found != "" {
			return nil
		}
		if info.IsDir() || !strings.HasSuffix(path, ".java") {
			return nil
		}
		data, err := os.ReadFile(path)
		if err != nil {
			return nil
		}
		for _, line := range strings.Split(string(data), "\n") {
			line = strings.TrimSpace(line)
			if strings.HasPrefix(line, "package ") {
				pkg := strings.TrimSuffix(strings.TrimSpace(strings.TrimPrefix(line, "package ")), ";")
				found = strings.ReplaceAll(pkg, ".", "/")
				return nil
			}
			// 只看文件头几行：包声明在文件开头
			if !strings.HasPrefix(line, "package ") && line != "" && !strings.HasPrefix(line, "//") &&
				!strings.HasPrefix(line, "/*") && !strings.HasPrefix(line, "*") {
				return nil
			}
		}
		return nil
	})
	return found
}

// changedTestSelector 算出「改动面涉及的测试类」，供 `mvn test -Dtest=` 用。
//
// **为什么要有**：改了插件 A 就该跑 A 的测试，不该每次全量（`03_必要覆盖.md` 的
// 复测判定表就是这么定的）。但「哪些测试属于 A」得机器算——人记会漏，漏了就
// 「该跑的没跑」，比多跑更危险。
//
// 返回空切片＝没有可定位的测试类（调用方应回落到全量，而不是「跑零个」）。
func changedTestSelector(ids []string) []string {
	var out []string
	for _, id := range ids {
		out = append(out, pluginTestClasses(id)...)
	}
	sort.Strings(out)
	return out
}

// ensureDir 建目录（幂等）。
func ensureDir(path string) error {
	return os.MkdirAll(path, 0o755)
}
