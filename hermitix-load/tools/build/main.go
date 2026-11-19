// hermitix-load 构建辅助工具(Go 版,替代 build.py/test.py)。
//
// CLAUDE.md 规则 1:禁用 bash/PowerShell/cmd 直连命令,一律走本工具。
// 入口是 tools/build/build.cmd / test.cmd / java.cmd——.cmd 只负责
// 定位 go.exe(Git Bash 与 cmd 的 PATH 里都没有)并 `go run ./tools/build`。
//
// 子命令:
//   (无) / all    go vet ./... + 编译 CLI 与工具到 bin/(默认)
//   build         仅编译
//   vet           仅静态检查
//   cross         交叉编译 linux/amd64 + linux 侧 vet(含测试代码)
//   gtk           编译 GTK4 原生桌面应用 bin/hermitix-load-gtk.exe(需 GTK 工具链)
//   test [参数…]  go test,默认 -cover ./...
//   java [动作]   gate/build/test/clean,见 java.go
//
// 为什么用 cwd 向上找仓库根而不是可执行文件位置:本工具经
// `go run` 启动,exe 在临时目录;而项目惯例是从仓库根(或其子目录)运行,
// cwd 向上找 go.mod 与 python 版语义一致。
package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

var projectRoot string

func main() {
	os.Exit(run(os.Args[1:]))
}

func run(args []string) int {
	root, err := repoRoot()
	if err != nil {
		fmt.Println("!!!", err)
		return 1
	}
	projectRoot = root

	// go vet 的中文报错在 GBK 终端会乱码;工具自身输出一律 UTF-8,
	// 由 .cmd 入口 chcp 65001 保证显示。
	if os.Getenv("GOTOOLCHAIN") == "" {
		os.Setenv("GOTOOLCHAIN", "local")
	}

	action := "all"
	if len(args) > 0 {
		action = args[0]
	}

	switch action {
	case "all":
		// 重构后的"全部构建"(docs/23 §1):Java 引擎 + Go 工具 + Rust 代理/桌面。
		// 顺序:工具(其余的依赖) → Java → Rust。
		ok := vetAll() && buildTools() && buildJava() && buildRust()
		fmt.Println("\n========== 构建结果: " + passFail(ok) + " ==========")
		return ok0(ok)
	case "vet":
		return ok0(vetAll())
	case "build":
		return ok0(buildJava())
	case "tools":
		return ok0(buildTools())
	case "rust":
		return ok0(buildRust())
	case "verify":
		// **发布前一键全验**:构建 + 单测 + 双冒烟。任何一步失败即停——
		// 提交前跑这一条,等效于"单测绿 + 链路活 + 分布式差值 0"。
		fmt.Println(">>> [1/5] 静态检查 + 工具")
		if !vetAll() || !buildTools() {
			return ok0(false)
		}
		fmt.Println(">>> [2/5] Java 构建 + 180 测试")
		if runJava([]string{"build"}) != 0 || runJava([]string{"test"}) != 0 {
			return ok0(false)
		}
		fmt.Println(">>> [3/5] Rust 代理/桌面")
		if !buildRust() {
			return ok0(false)
		}
		fmt.Println(">>> [4/5] 引擎服务链冒烟")
		if !runCmd("引擎服务链冒烟", nil, findGo(), "run", "./tools/lib/smoke") {
			return ok0(false)
		}
		fmt.Println(">>> [5/5] 分布式链路冒烟")
		if !runCmd("分布式链路冒烟", nil, findGo(), "run", "./tools/lib/smoke", "-dist") {
			return ok0(false)
		}
		fmt.Println("\n========== 全验通过:可提交 ==========")
		return 0
	case "package":
		// LoadRunner 式安装包:一份安装,角色启动时选(一体/执行/控制)。
		// 含 jlink 裁剪 JRE——目标机器免装 JDK。
		return ok0(buildPackage())
	case "desktop":
		// 一键起桌面:serve(后台,随机端口+发现文件)+ GTK 桌面(前台)。
		// 桌面退出即收 serve——用户不需要手动开两个终端。
		return ok0(runDesktop())
	case "smoke":
		// 新栈引擎服务链的端到端冒烟(serve+zip+report+秒桶样本)——
		// 单测验证不了的"接起来还活着"就靠它。
		return ok0(runCmd("引擎服务链冒烟", nil, findGo(), "run", "./tools/lib/smoke"))
	case "smoke-dist":
		// 分布式全链冒烟(controller+agent+serve+汇聚差值 0)。
		return ok0(runCmd("分布式链路冒烟", nil, findGo(), "run", "./tools/lib/smoke", "-dist"))
	case "test":
		return runTests(args[1:])
	case "java":
		return runJava(args[1:])
	default:
		fmt.Printf("未知子命令: %s(可用 all/verify/vet/build/tools/rust/package/desktop/smoke/smoke-dist/test/java)\n", action)
		return 1
	}
}

func ok0(ok bool) int {
	if ok {
		return 0
	}
	return 1
}

func passFail(ok bool) string {
	if ok {
		return "通过"
	}
	return "失败"
}

// findGo:PATH 优先,找不到再按固定候选——与 python 版同一张候选表。
func findGo() string {
	if p, err := exec.LookPath("go"); err == nil {
		return p
	}
	for _, c := range goCandidates() {
		if st, err := os.Stat(c); err == nil && !st.IsDir() {
			return c
		}
	}
	return "go"
}

func goCandidates() []string {
	local := os.Getenv("LOCALAPPDATA")
	return []string{
		filepath.Join(local, "Programs", "go", "bin", "go.exe"),
		`C:\Program Files\Go\bin\go.exe`,
		`C:\Go\bin\go.exe`,
	}
}

func repoRoot() (string, error) {
	dir, err := os.Getwd()
	if err != nil {
		return "", fmt.Errorf("取工作目录失败: %w", err)
	}
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir, nil
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return "", fmt.Errorf("向上找不到 go.mod(从 %s)", dir)
		}
		dir = parent
	}
}

// runCmd 执行命令并回显(捕获输出,统一 UTF-8 语义)。
// 返回是否成功。
func runCmd(desc string, env []string, args ...string) bool {
	fmt.Printf("\n>>> %s\n    $ %s\n", desc, strings.Join(args, " "))
	cmd := exec.Command(args[0], args[1:]...)
	cmd.Dir = projectRoot
	cmd.Env = os.Environ()
	if env != nil {
		cmd.Env = append(cmd.Env, env...)
	}
	out, err := cmd.CombinedOutput()
	if len(out) > 0 {
		fmt.Println(strings.TrimRight(string(out), "\r\n"))
	}
	if err != nil {
		fmt.Printf("!!! %s 失败(%v)\n", desc, err)
		return false
	}
	fmt.Printf("--- %s 通过\n", desc)
	return true
}

func binPath(name string) string {
	return filepath.Join(projectRoot, "bin", name)
}

func vetAll() bool {
	return runCmd("静态检查 go vet", nil, findGo(), "vet", "./...")
}

// buildJava 编译 Java 引擎(委托 java.cmd build——JDK 定位等逻辑都在那)。
func buildJava() bool {
	return runJava([]string{"build"}) == 0
}

// buildRust 编译 Rust 的代理与桌面(cargo build,release 模式留给打包期)。
//
// 前置:desktop-rs 的 gtk4 绑定要 PKG_CONFIG_PATH 指向 gvsbuild 的
// lib/pkgconfig——与 Go 版 buildGTK 的前置同源,找不到时给可行动的提示。
func buildRust() bool {
	cargo := findCargo()
	if cargo == "" {
		fmt.Println("!!! 找不到 cargo(rustup)。安装: winget install Rustlang.Rustup")
		return false
	}
	gtk := findGtkPkgConfig()
	env := []string{}
	if gtk != "" {
		env = append(env, "PKG_CONFIG_PATH="+gtk)
		env = append(env, "GTK4_DIR="+filepath.Dir(filepath.Dir(gtk)))
	}
	_ = os.MkdirAll(filepath.Join(projectRoot, "bin"), 0o755)
	ok1 := runCmd("编译 Rust 代理到 bin/", env, cargo, "build",
		"--release", "--manifest-path",
		filepath.Join(projectRoot, "agent-rs", "Cargo.toml"))
	if ok1 {
		src := filepath.Join(projectRoot, "agent-rs", "target", "release", "hermitix-load-agent.exe")
		_ = copyFile(src, filepath.Join(projectRoot, "bin", "hermitix-load-agent.exe"))
	}
	ok2 := runCmd("编译 Rust 桌面到 bin/", env, cargo, "build",
		"--release", "--manifest-path",
		filepath.Join(projectRoot, "desktop-rs", "Cargo.toml"))
	if ok2 {
		src := filepath.Join(projectRoot, "desktop-rs", "target", "release", "hermitix-load-desktop.exe")
		_ = copyFile(src, filepath.Join(projectRoot, "bin", "hermitix-load-desktop.exe"))
	}
	return ok1 && ok2
}

// runDesktop 一键起 serve + GTK 桌面。工作目录 = 仓库根(场景列表
// 与 engine.json 都落在它下面);桌面退出后收掉 serve。
func runDesktop() bool {
	// **产物新鲜度自检**:bin/ 是 build.cmd rust 拷的快照——源码改了
	// 而没重跑 rust 的话,桌面起的是旧代码(实测:菜单/表单/收尾补拉
	// 全不在,冒烟测的也不是刚改的东西)。入口自洽:src 比 bin 新就
	// 自动重建,把"先 all"的纪律变成机器检查。
	if staleBin("agent-rs/src", filepath.Join(projectRoot, "bin", "hermitix-load-agent.exe")) ||
		staleBin("desktop-rs/src", filepath.Join(projectRoot, "bin", "hermitix-load-desktop.exe")) {
		fmt.Println(">>> 检测到 Rust 源码比 bin/ 新——自动重建(release)……")
		if !buildRust() {
			return false
		}
	}

	java := findJavaRuntime()
	if java == "" {
		fmt.Println("!!! 找不到 java(候选: GraalVM .jdks / PATH)")
		return false
	}
	desktop := filepath.Join(projectRoot, "bin", "hermitix-load-desktop.exe")
	if _, err := os.Stat(desktop); err != nil {
		fmt.Println("!!! bin/hermitix-load-desktop.exe 不存在——先 tools\\build\\build.cmd rust")
		return false
	}

	// Java 引擎产物同理:java/build 落后 java/src 就快速重编(秒级)
	if staleDir("java/src", filepath.Join(projectRoot, "java", "build")) {
		fmt.Println(">>> 检测到 Java 源码比 java/build 新——自动重编……")
		if runJava([]string{"build"}) != 0 {
			return false
		}
	}

	cp := filepath.Join(projectRoot, "java", "build") + ";" + thirdpartyOf()
	serve := exec.Command(java,
		"-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
		"--enable-native-access=ALL-UNNAMED",
		"-cp", cp, "com.bb_docs.hermitix.load.serve.Main", "--dir", projectRoot)
	_ = os.MkdirAll(filepath.Join(projectRoot, "out"), 0o755)
	logf, err := os.Create(filepath.Join(projectRoot, "out", "serve.log"))
	if err != nil {
		fmt.Println("!!! 建 serve 日志失败:", err)
		return false
	}
	serve.Stdout = logf
	serve.Stderr = logf
	if err := serve.Start(); err != nil {
		fmt.Println("!!! serve 启动失败:", err)
		return false
	}
	defer func() {
		_ = serve.Process.Kill()
		_ = logf.Close()
	}()

	// 等 serve 就绪(engine.json 出现)
	ready := false
	for i := 0; i < 40; i++ {
		if _, err := os.Stat(filepath.Join(projectRoot, "engine.json")); err == nil {
			ready = true
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	if !ready {
		fmt.Println("!!! serve 20 秒未就绪(看 out/serve.log)")
		return false
	}
	fmt.Println("serve 已就绪(out/serve.log 有日志);启动桌面……")

	// 桌面前台;GTK 的 bin 要在 PATH(运行期 DLL)
	gtk := findGtkPkgConfig()
	env := os.Environ()
	if gtk != "" {
		gtkBin := filepath.Dir(gtk) // lib/pkgconfig → lib
		gtkBin = filepath.Dir(gtkBin) + string(os.PathSeparator) + "bin"
		env = append(env, "PATH="+gtkBin+string(os.PathListSeparator)+os.Getenv("PATH"))
	}
	desk := exec.Command(desktop)
	desk.Dir = projectRoot // 桌面从这里读 engine.json
	desk.Env = env
	desk.Stdout = os.Stdout
	desk.Stderr = os.Stderr
	if err := desk.Run(); err != nil {
		fmt.Println("桌面已退出:", err)
	}
	fmt.Println("桌面退出,serve 已收(发现文件随之清理)。")
	return true
}

// staleBin 判断 dir 下最新源码是否比产物新(src 改了而产物没重建)。
func staleBin(srcRel, artifact string) bool {
	info, err := os.Stat(artifact)
	if err != nil {
		return true // 没产物=必然要建
	}
	srcDir := filepath.Join(projectRoot, filepath.FromSlash(srcRel))
	var newest time.Time
	_ = filepath.Walk(srcDir, func(path string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		if fi.ModTime().After(newest) {
			newest = fi.ModTime()
		}
		return nil
	})
	return newest.After(info.ModTime())
}

// staleDir 目录版(java/src vs java/build)。
func staleDir(srcRel, buildDir string) bool {
	info, err := os.Stat(buildDir)
	if err != nil {
		return true
	}
	srcDir := filepath.Join(projectRoot, filepath.FromSlash(srcRel))
	var newest time.Time
	_ = filepath.Walk(srcDir, func(path string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		if fi.ModTime().After(newest) {
			newest = fi.ModTime()
		}
		return nil
	})
	return newest.After(info.ModTime())
}

// findJavaRuntime 找 java.exe(与 smoke 同一候选表)。
func findJavaRuntime() string {
	candidates := []string{
		filepath.Join(os.Getenv("USERPROFILE"), ".jdks", "graalvm-ce-25.0.2", "bin", "java.exe"),
		"java.exe",
	}
	for _, c := range candidates {
		if p, err := exec.LookPath(c); err == nil {
			return p
		}
		if _, err := os.Stat(c); err == nil {
			return c
		}
	}
	return ""
}

// thirdpartyOf 拼 java/thirdparty 下的 jar(引擎 classpath)。
func thirdpartyOf() string {
	base := filepath.Join(projectRoot, "java", "thirdparty")
	entries, _ := os.ReadDir(base)
	var jars []string
	for _, e := range entries {
		if strings.HasSuffix(e.Name(), ".jar") {
			jars = append(jars, filepath.Join(base, e.Name()))
		}
	}
	return strings.Join(jars, string(os.PathListSeparator))
}

// findCargo 在 PATH 与 %USERPROFILE%\.cargo\bin 找 cargo.exe。
func findCargo() string {
	if p, err := exec.LookPath("cargo"); err == nil {
		return p
	}
	p := filepath.Join(os.Getenv("USERPROFILE"), ".cargo", "bin", "cargo.exe")
	if _, err := os.Stat(p); err == nil {
		return p
	}
	return ""
}

// findGtkPkgConfig 找 gvsbuild 的 pkgconfig 目录(winget 安装位置)。
func findGtkPkgConfig() string {
	if os.Getenv("PKG_CONFIG_PATH") != "" {
		return os.Getenv("PKG_CONFIG_PATH")
	}
	matches, _ := filepath.Glob(filepath.Join(os.Getenv("LOCALAPPDATA"),
		"Microsoft", "WinGet", "Packages", "wingtk.gvsbuild.GTK4_*", "lib", "pkgconfig"))
	if len(matches) > 0 {
		return matches[0]
	}
	return ""
}

func copyFile(src, dst string) error {
	data, err := os.ReadFile(src)
	if err != nil {
		return err
	}
	return os.WriteFile(dst, data, 0o755)
}

func buildTools() bool {
	// verify 脚本与调用方按"bin/mockserver.exe、bin/stopgui.exe 存在"找它们;
	// compare 在 acceptance_demo 里以 go run 兜底,这里编出 exe 是 faster path。
	_ = os.MkdirAll(filepath.Join(projectRoot, "bin"), 0o755)
	ok1 := runCmd("编译 mockserver 到 bin/", nil, findGo(), "build",
		"-o", binPath("mockserver.exe"), "./tools/mock/mockserver")
	ok2 := runCmd("编译 stopgui 到 bin/", nil, findGo(), "build",
		"-o", binPath("stopgui.exe"), "./tools/lib/stopgui")
	ok3 := runCmd("编译 compare 到 bin/", nil, findGo(), "build",
		"-o", binPath("compare.exe"), "./tools/lib/compare")
	return ok1 && ok2 && ok3
}

func crossLinux() bool {
	env := []string{"GOOS=linux", "GOARCH=amd64"}
	_ = os.MkdirAll(filepath.Join(projectRoot, "bin"), 0o755)
	if !runCmd("交叉编译 linux/amd64", env, findGo(), "build",
		"-o", binPath("hermitix-load-linux-amd64"), "./cmd/hermitix-load") {
		return false
	}
	fmt.Println("\n>>> linux 侧静态检查(含测试代码)")
	return runCmd("linux 侧 go vet", env, findGo(), "vet", "./...")
}

// —— GTK4 原生桌面应用构建路径 ——

// gtkEnv 定位 winget 安装的 portable 包(gcc + GTK4 运行时)。
// 两个包缺一个都到不了编译,报错点名缺哪个(docs/15 §5.4)。
func gtkEnv() ([]string, bool) {
	local := os.Getenv("LOCALAPPDATA")
	if local == "" {
		fmt.Println("!!! 取不到 LOCALAPPDATA,无法定位 GTK 工具链")
		return nil, false
	}
	pkgs := filepath.Join(local, "Microsoft", "WinGet", "Packages")
	gccDirs, _ := filepath.Glob(filepath.Join(pkgs, "BrechtSanders.WinLibs.POSIX.UCRT_*", "mingw64", "bin"))
	gtkDirs, _ := filepath.Glob(filepath.Join(pkgs, "wingtk.gvsbuild.GTK4_*", "bin"))
	var missing []string
	if len(gccDirs) == 0 {
		missing = append(missing, "WinLibs gcc")
	}
	if len(gtkDirs) == 0 {
		missing = append(missing, "GTK4 运行时")
	}
	if len(missing) > 0 {
		fmt.Println("!!! 缺少 GTK4 工具链组件: " + strings.Join(missing, "、"))
		fmt.Println("    按 docs/15 §5.4 的 winget 命令安装后重试。")
		return nil, false
	}
	sort.Strings(gccDirs)
	sort.Strings(gtkDirs)
	env := []string{
		"CGO_ENABLED=1",
		"PKG_CONFIG_PATH=" + filepath.Join(gtkDirs[0], "lib", "pkgconfig"),
		"PATH=" + gccDirs[0] + string(os.PathListSeparator) + gtkDirs[0] + string(os.PathListSeparator) + os.Getenv("PATH"),
	}
	return env, true
}

func buildGTK() bool {
	// 为什么独立一条命令:默认构建保住 CGO_ENABLED=0 的纯静态交付
	// (绿色版、无网可编、linux agent 同源),GTK 壳需要 CGO+GTK 环境。
	env, ok := gtkEnv()
	if !ok {
		return false
	}
	_ = os.MkdirAll(filepath.Join(projectRoot, "bin"), 0o755)
	if !runCmd("编译 GTK4 原生壳到 bin/hermitix-load-gtk.exe", env, findGo(), "build",
		"-tags", "gtk", "-o", binPath("hermitix-load-gtk.exe"), "./cmd/hermitix-load") {
		return false
	}
	// 桌面启动器:双击即跑(bin/hermitix-loaddesktop.exe → gui --native)。
	// 默认构建不产它:它只在 gtk 交付物里有意义。
	if !runCmd("编译桌面启动器到 bin/hermitix-loaddesktop.exe", env, findGo(), "build",
		"-o", binPath("hermitix-loaddesktop.exe"), "./cmd/hermitix-loaddesktop") {
		return false
	}
	// vet -tags gtk:兜住"标签后的代码会烂"——默认构建、IDE、cross
	// 都碰不到 gtk 标签后的文件,没有这条它们烂了没人知道。
	if !runCmd("GTK 标签静态检查 go vet -tags gtk", env, findGo(), "vet", "-tags", "gtk", "./...") {
		return false
	}
	// 绿色版随包 DLL:从 exe 递归走导入闭包,拷进 bin/gtk-runtime。
	// 完整 gvsbuild bin 118MB,最小闭包约 30 个 DLL(33MB);
	// 交付 = hermitix-load-gtk.exe + gtk-runtime/,不要求目标机装 GTK。
	return runCmd("收集最小随包 DLL 到 bin/gtk-runtime", env, findGo(), "run", "./tools/lib/gtkruntime")
}

// runTests 对齐 test.py:默认 -cover ./...,参数透传。
func runTests(extra []string) int {
	if len(extra) == 0 {
		extra = []string{"-cover", "./..."}
	}
	fmt.Printf("\n>>> 运行测试: %s\n", strings.Join(extra, " "))
	cmd := exec.Command(findGo(), append([]string{"test"}, extra...)...)
	cmd.Dir = projectRoot
	out, err := cmd.CombinedOutput()
	if len(out) > 0 {
		fmt.Println(strings.TrimRight(string(out), "\r\n"))
	}
	if err != nil {
		fmt.Printf("\n!!! 测试失败(%v)\n", err)
		return 1
	}
	fmt.Println("\n--- 测试通过")
	return 0
}
