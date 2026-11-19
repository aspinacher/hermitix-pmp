// gtkruntime —— 为 GTK4 构建产物收集"最小 DLL 随包集"(docs/15 §5.5 未决项)。
//
// 从 exe 出发递归走 PE 导入表:每个依赖 DLL 若能在 gvsbuild 运行时里
// 找到就拷进输出目录,并把它的导入继续入队,直到闭包封闭。
// Windows 系统 DLL(KERNEL32/USER32 一族)任何机器都有,自动跳过。
//
// 结果:bin/gtk-runtime/ 只含实际用到的 DLL——绿色版"拷过去就能跑"
// 的载体;完整 gvsbuild bin 有 67 个 DLL 共 118MB(含 GStreamer),
// 最小闭包通常只有其零头。
//
// 用法: go run ./tools/lib/gtkruntime [-exe bin/hermitix-load-gtk.exe] [-out bin/gtk-runtime]
// gvsbuild 运行时按 docs/15 §5.4 的 winget portable 包定位。
package main

import (
	"debug/pe"
	"flag"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
)

// dllNameRe 匹配导入表里的 DLL 名(ASCII 名字表,含下划线/连字符/点)。
var dllNameRe = regexp.MustCompile("(?i)[a-z0-9_+.-]+[.]dll")

// systemDLLs 不需要随包:Windows 自带。小写比较,匹配前缀。
var systemPrefixes = []string{
	"kernel32", "user32", "gdi32", "shell32", "advapi32", "ole32", "oleaut32",
	"ws2_32", "msvcrt", "ntdll", "comctl32", "comdlg32", "shlwapi", "winmm",
	"imm32", "dwmapi", "uxtheme", "d3d11", "dxgi", "opengl32", "glu32",
	"bcrypt", "crypt32", "secur32", "rpcrt4", "setupapi", "version", "wintrust",
	"user32", "gdiplus", "iphlpapi", "dnsapi", "dbghelp", "psapi", " normaliz",
	"msimg32", "winmm", "shcore", "runtimeobject", "wldp", "userenv",
}

func isSystemDLL(name string) bool {
	base := strings.TrimSuffix(strings.ToLower(name), ".dll")
	for _, p := range systemPrefixes {
		if strings.HasPrefix(base, strings.TrimSpace(p)) {
			return true
		}
	}
	return false
}

func main() {
	exe := flag.String("exe", "bin/hermitix-load-gtk.exe", "被收集依赖的 exe(相对仓库根)")
	outRel := flag.String("out", "bin/gtk-runtime", "DLL 输出目录(相对仓库根)")
	flag.Parse()

	root, err := repoRoot()
	if err != nil {
		fatal("%v", err)
	}
	exePath := abs(root, *exe)
	outDir := abs(root, *outRel)

	local := os.Getenv("LOCALAPPDATA")
	if local == "" {
		fatal("取不到 LOCALAPPDATA")
	}
	pkgs := filepath.Join(local, "Microsoft", "WinGet", "Packages")
	gtkBins, _ := filepath.Glob(filepath.Join(pkgs, "wingtk.gvsbuild.GTK4_*", "bin"))
	if len(gtkBins) == 0 {
		fatal("没找到 gvsbuild 运行时(按 docs/15 §5.4 安装)")
	}
	from := gtkBins[0]

	_ = os.MkdirAll(outDir, 0o755)

	// BFS:从 exe 的导入表开始,逐层把命中的 DLL 拷进 out 并继续走它的导入。
	queue := []string{exePath}
	seen := map[string]bool{}
	copied := 0
	var missing []string
	for len(queue) > 0 {
		cur := queue[0]
		queue = queue[1:]
		imports, err := importsOf(cur, from)
		if err != nil {
			fmt.Printf("(跳过 %s: %v)\n", filepath.Base(cur), err)
			continue
		}
		for _, imp := range imports {
			name := strings.ToLower(imp)
			if seen[name] {
				continue
			}
			seen[name] = true
			if isSystemDLL(name) {
				continue
			}
			src := filepath.Join(from, imp)
			if _, err := os.Stat(src); err != nil {
				missing = append(missing, imp)
				continue
			}
			dst := filepath.Join(outDir, imp)
			if err := copyFile(src, dst); err != nil {
				fatal("拷贝 %s 失败: %v", imp, err)
			}
			copied++
			queue = append(queue, dst)
		}
	}

	var total int64
	files, _ := os.ReadDir(outDir)
	for _, f := range files {
		if st, err := f.Info(); err == nil {
			total += st.Size()
		}
	}
	fmt.Printf("已收集 %d 个 DLL 到 %s(共 %.1f MB)\n", copied, outDir, float64(total)/1024/1024)
	if len(missing) > 0 {
		sort.Strings(missing)
		fmt.Printf("注意: %d 个导入在 gvsbuild bin 里没有(通常是系统 DLL 的非常见名),请确认:\n", len(missing))
		for _, m := range missing {
			fmt.Println("  " + m)
		}
	}
	fmt.Println("验证绿色版: 把 PATH 里的 GTK 目录去掉,只留 " + *outRel + ",exe 应能正常起窗。")
}

// importsOf 读一个 PE 的导入 DLL 名单。
//
// 混合策略:先走标准导入表(debug/pe);为 0 时回退到字符串扫描。
// 原因(实测):Go 链接器内部链接 cgo 时写的导入表 debug/pe 解析不出
// (ImportedLibraries 返回空),但 DLL 名字以 ASCII 形式躺在导入表里;
// 而 gvsbuild 的 DLL 是 MinGW 标准链接,标准解析有效——闭包仍收敛。
// 字符串扫描可能多收"只是被提过名字"的 DLL,拦截手段是:
// 只收**在 gvsbuild bin 里真实存在**的名字,多收的代价是多拷一两个
// 小 DLL,换来"绿色版能跑"这个硬目标。
func importsOf(path, from string) ([]string, error) {
	f, err := pe.Open(path)
	if err != nil {
		return nil, err
	}
	libs, err := f.ImportedLibraries()
	f.Close()
	if err != nil || len(libs) > 0 {
		return libs, err
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	matches := dllNameRe.FindAllString(string(data), -1)
	uniq := map[string]bool{}
	for _, m := range matches {
		if _, err := os.Stat(filepath.Join(from, m)); err == nil {
			uniq[strings.ToLower(m)] = true
		}
	}
	out := make([]string, 0, len(uniq))
	for name := range uniq {
		out = append(out, name)
	}
	sort.Strings(out)
	return out, nil
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

func abs(root, rel string) string {
	if filepath.IsAbs(rel) {
		return rel
	}
	return filepath.Join(root, rel)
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

func fatal(format string, args ...any) {
	fmt.Printf("!!! "+format+"\n", args...)
	os.Exit(1)
}
