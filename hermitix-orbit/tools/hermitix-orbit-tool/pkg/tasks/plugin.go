package tasks

import (
	"archive/zip"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// 插件打包与检查，逐条对齐 tools/scripts/tools/plugin.py：
//   - Java 插件（清单 api[].handler 有值）→ <id>.jar：
//     handler 所在包下**已编译的类**（来自 target/classes，先 mvn compile）
//     + module.json + db/ lib/ sql/
//   - 旧脚本插件（无 handler）→ <id>.zip（过渡兼容，当前 13 个插件全走 jar）
//   - frontend/ 不进包：前端源码由宿主前端工程统一构建

const (
	manifestName    = "module.json"
	frontendDirName = "frontend"
)

// pluginSrcRoot 插件源码根目录。
// pluginSrcRoot 插件**源码**根（与产物根 target/plugins 相对）——按交付物分树后为 app/modules。
func pluginSrcRoot() string { return filepath.Join(RepoRoot(), "app", "modules") }

// pluginsOutDir 插件产物目录。
// pluginsOutDir 插件 jar 的输出目录：跟 Maven 产物一起放 target/ 下（本地产物，不入库）。
func pluginsOutDir() string { return filepath.Join(RepoRoot(), "target", "plugins") }

// classesDir 已编译类的目录。
func classesDir() string { return filepath.Join(RepoRoot(), "target", "classes") }

// pluginDirs 列出全部插件源码目录（含 plugin.json 的直接子目录，按名排序）。
func pluginDirs(srcRoot string) ([]string, error) {
	entries, err := os.ReadDir(srcRoot)
	if err != nil {
		if os.IsNotExist(err) {
			return nil, nil
		}
		return nil, err
	}
	var dirs []string
	for _, e := range entries {
		if e.IsDir() && isFile(filepath.Join(srcRoot, e.Name(), manifestName)) {
			dirs = append(dirs, e.Name())
		}
	}
	sort.Strings(dirs)
	return dirs, nil
}

// pluginHandlers 读清单里声明的处理器类全名列表。
func pluginHandlers(pluginDir string) ([]string, error) {
	data, err := os.ReadFile(filepath.Join(pluginDir, manifestName))
	if err != nil {
		return nil, fmt.Errorf("插件清单不存在：%s", relToRoot(filepath.Join(pluginDir, manifestName)))
	}
	var manifest struct {
		API []struct {
			Handler string `json:"handler"`
		} `json:"api"`
	}
	if err := json.Unmarshal(data, &manifest); err != nil {
		return nil, fmt.Errorf("解析 %s 失败: %w", relToRoot(filepath.Join(pluginDir, manifestName)), err)
	}
	var handlers []string
	for _, entry := range manifest.API {
		if entry.Handler != "" {
			handlers = append(handlers, entry.Handler)
		}
	}
	return handlers, nil
}

// buildPluginOne 把单个插件打成产物，返回产物路径。
func buildPluginOne(pluginDir, outDir, compiledClasses string) (string, error) {
	manifestPath := filepath.Join(pluginDir, manifestName)
	if !isFile(manifestPath) {
		return "", fmt.Errorf("插件清单不存在：%s", relToRoot(manifestPath))
	}
	// T-11：插件目录有 pom.xml ⇒ Maven 模块——jar 由 reactor 的 mvn package 产出（与 Go 组装产物
	// 逐条目等价，32 册 §四.1 试点断言），这里只采纳拷贝到发布契约路径 target/plugins/<id>.jar。
	if isFile(filepath.Join(pluginDir, "pom.xml")) {
		if err := os.MkdirAll(outDir, 0o755); err != nil {
			return "", err
		}
		return adoptMavenJar(pluginDir, outDir)
	}
	handlers, err := pluginHandlers(pluginDir)
	if err != nil {
		return "", err
	}
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return "", err
	}

	if len(handlers) == 0 {
		return buildScriptZip(pluginDir, outDir)
	}
	return buildJavaJar(pluginDir, handlers, outDir, compiledClasses)
}

// adoptMavenJar 采纳 Maven 模块产物（T-11：插件 jar 改由 Maven 产出）。
//
// deploy 流程＝「mvn package（reactor：宿主 + 各插件模块）→ build_plugin 收编」——模块 jar 在
// app/modules/<id>/target/<id>-<version>.jar，拷到 target/plugins/<id>.jar（发布契约路径）。
// 缺失 ⇒ 明确报错指路（单独跑 build_plugin 前先 mvn package）。
func adoptMavenJar(pluginDir, outDir string) (string, error) {
	id := filepath.Base(pluginDir)
	jar, err := newestMavenJar(pluginDir, id)
	if err != nil {
		return "", err
	}
	out := filepath.Join(outDir, id+".jar")
	if err := copyFile(jar, out); err != nil {
		return "", err
	}
	return out, nil
}

// newestMavenJar 取模块 target 下该插件的最新产物 jar（版本号随 pom 演进，glob 兜住；
// -sources / -javadoc 附件 jar 不算产物）。
func newestMavenJar(pluginDir, id string) (string, error) {
	hits, _ := filepath.Glob(filepath.Join(pluginDir, "target", id+"-*.jar"))
	var newest string
	var newestMod int64
	for _, hit := range hits {
		base := filepath.Base(hit)
		if strings.HasSuffix(base, "-sources.jar") || strings.HasSuffix(base, "-javadoc.jar") {
			continue
		}
		info, err := os.Stat(hit)
		if err != nil {
			continue
		}
		if info.ModTime().UnixNano() >= newestMod {
			newest = hit
			newestMod = info.ModTime().UnixNano()
		}
	}
	if newest == "" {
		return "", fmt.Errorf("Maven 模块产物缺失（%s 下无 %s-*.jar）——先跑 mvn package（deploy 流程自带），或检查该模块是否构建成功", relToRoot(pluginDir), id)
	}
	return newest, nil
}


// buildJavaJar 打 Java 插件 jar：handler 所在包的已编译类 + 清单 + db/lib/sql。
func buildJavaJar(pluginDir string, handlers []string, outDir, compiledClasses string) (string, error) {
	id := filepath.Base(pluginDir)
	packages := map[string]bool{}
	for _, handler := range handlers {
		at := strings.LastIndex(handler, ".")
		if at <= 0 {
			continue
		}
		packages[strings.ReplaceAll(handler[:at], ".", "/")] = true
	}
	sorted := make([]string, 0, len(packages))
	for p := range packages {
		sorted = append(sorted, p)
	}
	sort.Strings(sorted)

	out := filepath.Join(outDir, id+".jar")
	archive, err := os.Create(out)
	if err != nil {
		return "", err
	}
	writer := zip.NewWriter(archive)

	var missing []string
	for _, pkg := range sorted {
		source := filepath.Join(compiledClasses, pkg)
		if !isDir(source) {
			missing = append(missing, pkg)
			continue
		}
		if err := writeTree(writer, source, pkg); err != nil {
			_ = writer.Close()
			_ = archive.Close()
			return "", err
		}
	}
	if err := writeFile(writer, filepath.Join(pluginDir, manifestName), manifestName); err != nil {
		_ = writer.Close()
		_ = archive.Close()
		return "", err
	}
	for _, extra := range []string{"db", "lib", "sql"} {
		directory := filepath.Join(pluginDir, extra)
		if !isDir(directory) {
			continue
		}
		if err := writeTree(writer, directory, extra); err != nil {
			_ = writer.Close()
			_ = archive.Close()
			return "", err
		}
	}

	if err := writer.Close(); err != nil {
		_ = archive.Close()
		return "", err
	}
	if err := archive.Close(); err != nil {
		return "", err
	}
	if len(missing) > 0 {
		return "", fmt.Errorf("%s: 未找到已编译的包（先执行 mvn compile）：%v", id, missing)
	}
	return out, nil
}

// buildScriptZip 打旧脚本插件 zip（过渡兼容：无 handler 的清单）。
func buildScriptZip(pluginDir, outDir string) (string, error) {
	id := filepath.Base(pluginDir)
	var scripts []string
	err := filepath.Walk(pluginDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		if strings.HasSuffix(path, ".groovy") {
			scripts = append(scripts, path)
		}
		return nil
	})
	if err != nil {
		return "", err
	}
	if len(scripts) == 0 {
		return "", fmt.Errorf("插件目录下没有 .groovy 脚本：%s", relToRoot(pluginDir))
	}
	sort.Strings(scripts)

	out := filepath.Join(outDir, id+".zip")
	archive, err := os.Create(out)
	if err != nil {
		return "", err
	}
	writer := zip.NewWriter(archive)
	for _, source := range scripts {
		rel, err := filepath.Rel(pluginDir, source)
		if err != nil {
			continue
		}
		if err := writeFile(writer, source, filepath.ToSlash(rel)); err != nil {
			continue
		}
	}
	if err := writeFile(writer, filepath.Join(pluginDir, manifestName), manifestName); err != nil {
		_ = writer.Close()
		_ = archive.Close()
		return "", err
	}
	if err := writer.Close(); err != nil {
		_ = archive.Close()
		return "", err
	}
	return out, archive.Close()
}

// ---------- 任务：build-plugin ----------

type buildPluginTask struct{}

func (buildPluginTask) Run(opts []config.Option) error {
	return runBuildPlugin("", "", "")
}

func (buildPluginTask) RunWith(opts []config.Option, args []string) error {
	id := flagValue(args, "--id")
	srcRoot := flagValue(args, "--src-root")
	outDir := flagValue(args, "--out-dir")
	// --changed：只打**改动到的**那几个插件（S-214）。与 --id 互斥。
	if hasFlag(args, "--changed") {
		if id != "" {
			return fmt.Errorf("--changed 与 --id 不能同时用（前者按改动面算，后者指定单个）")
		}
		ids, err := changedPluginIDs(flagValue(args, "--base"))
		if err != nil {
			return err
		}
		if len(ids) == 0 {
			report.Info("没有插件改动，无需重打")
			return nil
		}
		for _, one := range ids {
			if err := runBuildPlugin(one, srcRoot, outDir); err != nil {
				return err
			}
		}
		return nil
	}
	return runBuildPlugin(id, srcRoot, outDir)
}

func (buildPluginTask) Desc() string {
	return "生成插件产物（app/modules 下全部插件；--changed 只打改动到的）"
}

func init() { Register("build_plugin", buildPluginTask{}) }

// changedPluginIDs 算出「本次要重打的插件 id 列表」。
//
// **判据 = 工作区改动 ∪ 相对 base 的已提交改动**——开发中的常态是「改动还没提交」，
// 只看已提交 diff 会漏掉正在写的东西（症状：改了没生效）。
//
// **宿主改了的话，一律全量**：宿主 jar 变了会影响所有插件的装载（类加载、SQL 目录
// 初始化顺序、路由记号），此时只换几个插件 jar 是不安全的。
func changedPluginIDs(base string) ([]string, error) {
	changed, err := computeChanged(base)
	if err != nil {
		return nil, err
	}
	ids := resolveChangedPlugins(changed)

	work, err := workingTreePluginIDs()
	if err != nil {
		return nil, err
	}
	for _, id := range work {
		if pluginExists(id) && !containsString(ids, id) {
			ids = append(ids, id)
		}
	}

	hostChanged, hostFiles, err := hostWorktreeChanged()
	if err != nil {
		return nil, err
	}
	if hostChanged {
		report.Info("工作区宿主侧也改了（%d 个文件）→ 本次**全量**重打：%s",
			len(hostFiles), truncate(strings.Join(hostFiles, ", "), 200))
		names, err := pluginDirs(pluginSrcRoot())
		if err != nil {
			return nil, err
		}
		return names, nil
	}

	reportChanged(changed, ids)
	sort.Strings(ids)
	return ids, nil
}

func runBuildPlugin(id, srcRoot, outDir string) error {
	if srcRoot == "" {
		srcRoot = pluginSrcRoot()
	}
	if outDir == "" {
		outDir = pluginsOutDir()
	}
	compiledClasses := classesDir()

	report.Header("生成插件包")

	var targets []string
	if id != "" {
		pluginDir := filepath.Join(srcRoot, id)
		if !isFile(filepath.Join(pluginDir, manifestName)) {
			report.Fail("插件不存在或缺少 %s：%s", manifestName, relToRoot(pluginDir))
			return fmt.Errorf("插件不存在：%s", id)
		}
		targets = []string{pluginDir}
	} else {
		names, err := pluginDirs(srcRoot)
		if err != nil {
			report.Fail("读取插件目录失败：%s", err)
			return err
		}
		if len(names) == 0 {
			report.Fail("未找到任何插件：%s", relToRoot(srcRoot))
			return fmt.Errorf("未找到任何插件：%s", relToRoot(srcRoot))
		}
		for _, name := range names {
			targets = append(targets, filepath.Join(srcRoot, name))
		}
	}

	failures := 0
	for _, pluginDir := range targets {
		out, err := buildPluginOne(pluginDir, outDir, compiledClasses)
		if err != nil {
			report.Info("%s: 打包失败，跳过：%s", filepath.Base(pluginDir), err)
			failures++
			continue
		}
		kind := "Java jar"
		if strings.HasSuffix(out, ".zip") {
			kind = "脚本 zip"
		}
		report.Info("%s: %s -> %s", filepath.Base(pluginDir), kind, relToRoot(out))
	}
	if failures > 0 {
		return fmt.Errorf("%d 个插件打包失败", failures)
	}
	return nil
}

// ---------- 任务：inspect-plugin ----------

type inspectPluginTask struct{}

func (inspectPluginTask) Run(opts []config.Option) error {
	return runInspectPlugin("")
}

func (inspectPluginTask) RunWith(opts []config.Option, args []string) error {
	path := flagValue(args, "--path")
	if path == "" {
		if id := flagValue(args, "--id"); id != "" {
			path = filepath.Join(pluginsOutDir(), id+".jar")
		}
	}
	return runInspectPlugin(path)
}

func (inspectPluginTask) Desc() string { return "查看插件包内容并校验格式" }

func init() { Register("inspect_plugin", inspectPluginTask{}) }

func runInspectPlugin(path string) error {
	report.Header("插件包内容")
	if path == "" {
		report.Fail("请用 --path 指定插件包，或用 --id 指定插件 id")
		return fmt.Errorf("缺少 --path 或 --id")
	}
	if !isFile(path) {
		report.Fail("插件包不存在：%s", relToRoot(path))
		return fmt.Errorf("插件包不存在：%s", relToRoot(path))
	}

	names, err := zipEntries(path)
	if err != nil {
		report.Fail("读取插件包失败：%s", err)
		return err
	}
	hasManifest := false
	for _, name := range names {
		if name == manifestName {
			hasManifest = true
			break
		}
	}
	if !hasManifest {
		report.Fail("插件包缺少 %s", manifestName)
		return fmt.Errorf("插件包缺少 %s", manifestName)
	}

	manifestData, err := readZipEntry(path, manifestName)
	if err != nil {
		report.Fail("读取 %s 失败：%s", manifestName, err)
		return err
	}
	var manifest struct {
		ID      string `json:"id"`
		Name    string `json:"name"`
		Version string `json:"version"`
	}
	if err := json.Unmarshal(manifestData, &manifest); err != nil {
		report.Fail("解析 %s 失败：%s", manifestName, err)
		return err
	}

	var scripts, classes, rootScripts []string
	for _, name := range names {
		switch {
		case strings.HasSuffix(name, ".groovy"):
			scripts = append(scripts, name)
			if !strings.Contains(strings.Trim(name, "/"), "/") {
				rootScripts = append(rootScripts, name)
			}
		case strings.HasSuffix(name, ".class"):
			classes = append(classes, name)
		}
	}
	isJava := strings.HasSuffix(path, ".jar")

	report.Info("插件 id=%s name=%s version=%s", manifest.ID, manifest.Name, manifest.Version)
	report.Info("条目 %d：脚本 %d，class %d", len(names), len(scripts), len(classes))

	ok := true
	if isJava {
		if len(classes) == 0 {
			report.Fail("Java 插件 jar 里没有 .class")
			ok = false
		}
	} else if len(classes) > 0 {
		report.Fail("脚本插件包不应包含 .class（编译在装载时完成）")
		ok = false
	}
	if len(rootScripts) > 0 {
		shown := rootScripts
		if len(shown) > 5 {
			shown = shown[:5]
		}
		report.Fail("脚本应位于包目录层级下，却在包根：%v", shown)
		ok = false
	}

	listed := classes
	if len(listed) == 0 {
		listed = scripts
	}
	sort.Strings(listed)
	if len(listed) > 10 {
		listed = listed[:10]
	}
	for _, name := range listed {
		fmt.Printf("  - %s\n", name)
	}
	total := len(classes)
	if total == 0 {
		total = len(scripts)
	}
	if total > 10 {
		fmt.Printf("  ...（其余 %d 个）\n", total-10)
	}
	if !ok {
		return fmt.Errorf("插件包格式不合法：%s", relToRoot(path))
	}
	return nil
}

// writeFile 把磁盘文件写入 zip（保留目录条目，让 jar 结构与 Maven 产物一致）。
func writeFile(writer *zip.Writer, source, name string) error {
	info, err := os.Stat(source)
	if err != nil {
		return err
	}
	header, err := zip.FileInfoHeader(info)
	if err != nil {
		return err
	}
	header.Name = name
	header.Method = zip.Deflate
	if info.IsDir() {
		header.Name = strings.TrimSuffix(name, "/") + "/"
		header.Method = zip.Store
		_, err = writer.CreateHeader(header)
		return err
	}
	reader, err := os.Open(source)
	if err != nil {
		return err
	}
	defer func() { _ = reader.Close() }()
	target, err := writer.CreateHeader(header)
	if err != nil {
		return err
	}
	_, err = io.Copy(target, reader)
	return err
}

// writeTree 递归写入整个目录（root 下的内容挂到 prefix 之下）。
func writeTree(writer *zip.Writer, root, prefix string) error {
	entries, err := os.ReadDir(root)
	if err != nil {
		return err
	}
	for _, e := range entries {
		source := filepath.Join(root, e.Name())
		name := prefix + "/" + e.Name()
		if err := writeFile(writer, source, name); err != nil {
			return err
		}
		if e.IsDir() {
			if err := writeTree(writer, source, name); err != nil {
				return err
			}
		}
	}
	return nil
}

// flagValue 取某个标志的值（支持 "--k v" 与 "--k=v"）——tasks 包内的命令行参数解析。
func flagValue(args []string, name string) string {
	for i := 0; i < len(args); i++ {
		if args[i] == name && i+1 < len(args) {
			return args[i+1]
		}
		if strings.HasPrefix(args[i], name+"=") {
			return strings.TrimPrefix(args[i], name+"=")
		}
	}
	return ""
}

// readZipEntry 读 zip 内单个条目内容。
func readZipEntry(path, name string) ([]byte, error) {
	reader, err := zip.OpenReader(path)
	if err != nil {
		return nil, err
	}
	defer func() { _ = reader.Close() }()
	for _, f := range reader.File {
		if f.Name == name {
			rc, err := f.Open()
			if err != nil {
				return nil, err
			}
			defer func() { _ = rc.Close() }()
			return io.ReadAll(rc)
		}
	}
	return nil, fmt.Errorf("条目不存在：%s", name)
}
