// buildprotocols —— 把 protocols/ 下的协议插件编成 bin/plugins/*.dll。
//
// 背景(用户架构要求):HTTP/TCP 等各种协议都应以插件形式存在,
// 至少覆盖 LoadRunner 支持的协议面。协议插件是 C 源码(用宿主
// LoadLibrary 装载,产物不依赖任何运行时),这个工具负责把它们
// 编译成 DLL 放进 exe 同级的 plugins/ 目录——"加一个协议 =
// 丢一个 DLL 进 plugins/,引擎不改一行、不重编"(pkg/proto 的承诺)。
//
// 用法:
//
//	go run ./tools/lib/buildprotocols           # 编译全部
//	go run ./tools/lib/buildprotocols tcp udp   # 只编译指定的
//
// gcc 缺席时不失败:协议插件是可选项(内置驱动 http/tcp 仍可用),
// 打印指引让用户知道怎么装(与 docs/15 §5.4 的 WinLibs 同一路径)。
package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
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

	srcRoot := filepath.Join(root, "protocols")
	if _, err := os.Stat(srcRoot); err != nil {
		fmt.Println("!!! 找不到 protocols/ 目录")
		return 1
	}

	// 只编指定协议;没给就扫全部子目录。
	want := map[string]bool{}
	for _, a := range args {
		want[a] = true
	}
	var dirs []string
	ents, _ := os.ReadDir(srcRoot)
	for _, e := range ents {
		if !e.IsDir() {
			continue
		}
		if len(want) > 0 && !want[e.Name()] {
			continue
		}
		dirs = append(dirs, e.Name())
	}
	sort.Strings(dirs)
	if len(dirs) == 0 {
		fmt.Println("(没有要编译的协议)")
		return 0
	}

	gcc := findGCC()
	if gcc == "" {
		fmt.Println("!!! 未找到 gcc——协议插件无法编译。")
		fmt.Println("    按 docs/15 §5.4 安装 WinLibs 后可跑:")
		fmt.Println("      winget install BrechtSanders.WinLibs.POSIX.UCRT --source winget")
		fmt.Println("    (内置驱动 http/tcp 不受影响,引擎仍可用)")
		return 0 // 不失败:协议插件是可选件
	}

	outDir := filepath.Join(root, "bin", "plugins")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		fmt.Printf("!!! 建 %s 失败: %v\n", outDir, err)
		return 1
	}

	ok := true
	for _, name := range dirs {
		src := filepath.Join(srcRoot, name)
		var srcs []string
		fes, _ := os.ReadDir(src)
		for _, fe := range fes {
			if !fe.IsDir() && filepath.Ext(fe.Name()) == ".c" {
				srcs = append(srcs, filepath.Join(src, fe.Name()))
			}
		}
		if len(srcs) == 0 {
			continue
		}
		sort.Strings(srcs)
		dll := filepath.Join(outDir, name+".dll")
		args := append([]string{"-shared", "-O2", "-o", dll}, srcs...)
		// 需要 ws2_32 的协议(按目录名粗判)加库:Winsock 系列。
		if needsWinsock(name) {
			args = append(args, "-lws2_32")
		}
		fmt.Printf("\n>>> 编译协议插件 %s\n    $ gcc %s\n", name, strings.Join(args, " "))
		cmd := exec.Command(gcc, args...)
		cmd.Dir = root
		cmd.Stdout = os.Stdout
		cmd.Stderr = os.Stderr
		if err := cmd.Run(); err != nil {
			fmt.Printf("!!! %s 编译失败\n", name)
			ok = false
			continue
		}
		fmt.Printf("--- %s → %s\n", name, dll)
	}
	if ok {
		fmt.Printf("\n========== 协议插件构建结果: 通过 ==========\n")
		return 0
	}
	fmt.Printf("\n========== 协议插件构建结果: 失败 ==========\n")
	return 1
}

// needsWinsock Winsock 系协议要链 ws2_32。tcp/udp/dns 走 Winsock
// (DNS 查询本身就是 UDP);未来加 smtp/ftp 等同理——这里是按目录名
// 的约定,新增协议时同步加进来。
func needsWinsock(name string) bool {
	switch name {
	case "tcp", "udp", "dns", "websocket", "smtp", "pop3", "ftp", "imap", "ldap":
		return true
	}
	return false
}

// findGCC PATH 优先,再翻 WinGet Packages(WinLibs portable 包,
// winget 装的不会进 PATH——与 build.py gtk 同一套路)。
func findGCC() string {
	if p, err := exec.LookPath("gcc"); err == nil {
		return p
	}
	local := os.Getenv("LOCALAPPDATA")
	if local == "" {
		return ""
	}
	hits, _ := filepath.Glob(filepath.Join(local, "Microsoft", "WinGet", "Packages",
		"BrechtSanders.WinLibs.POSIX.UCRT_*", "mingw64", "bin", "gcc.exe"))
	if len(hits) == 0 {
		return ""
	}
	sort.Strings(hits)
	return hits[0]
}

func repoRoot() (string, error) {
	dir, err := os.Getwd()
	if err != nil {
		return "", err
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
