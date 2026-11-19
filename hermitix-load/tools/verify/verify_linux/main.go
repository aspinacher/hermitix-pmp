// verify_linux —— 在 linux 容器里跑测试，让"编译过"变成"真的跑过"。
//
// 为什么需要它：项目在 Windows 上开发，交叉编译产 linux agent。
// 结果是**另一平台的代码只能编译、不能执行**：
// internal/tray 的 !windows stub、pkg/proto 的 linux stub 测试，
// 在本机从来没有被执行过一次。"编译过"与"跑过"的差别，
// 在平台相关代码上特别容易吃下去（docs/19 §6.1 那个坑就是这么活下来的）。
//
// Docker 用 daocloud 镜像源：docker.io 在本机不可达
// （registry-1.docker.io 超时），而 daocloud 上有 golang:1.27-alpine 的本地副本。
// docker/dockerd 不可用时的行为与 py 版一致：命令失败 → 退出码 1，
// 由调用方（regress_all 的 linux 追加段）决定要不要把它算进总失败。
//
// 用法：
//
//	go run ./tools/verify/verify_linux                  # 跑全部单测
//	go run ./tools/verify/verify_linux ./pkg/proto/...  # 只跑指定包
//	go run ./tools/verify/verify_linux --binary         # 跑 linux agent 二进制的冒烟
package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

// daocloud 的本地副本，docker.io 直连在本机不通（见头注释）。
const image = "docker.m.daocloud.io/library/golang:1.27-alpine"

// 冒烟脚本：验交叉编译出来的 agent 在 linux 上**真能跑**。
// 编译通过与能跑是两件事——本项目就吃过这个教训
// （docs/19 §6.1：生产代码编得过，测试代码编不过，而没人发现）。
// 这里的判据全是行为：能打印版本、能加载场景、能跑出迭代。
// 注意：落盘再 grep，不在管道里续行——sh 对反斜杠续行的理解与源码里的
// 字节不一致会报 syntax error: unexpected "|"（踩过），所以整段一行到底。
const smoke = `
set -e
cd /src
echo "--- file ---"
file bin/hermitix-load-linux-amd64 | head -1
echo "--- version ---"
./bin/hermitix-load-linux-amd64 version
echo "--- help ---"
./bin/hermitix-load-linux-amd64 help | head -4
echo "--- run 一个真实场景 ---"
mkdir -p bin/smoke
cp examples/yaml/scen-j4.yaml bin/smoke/scen.yaml
cp examples/yaml/j4-lua-parity.yaml bin/smoke/
timeout 40 ./bin/hermitix-load-linux-amd64 run bin/smoke/scen.yaml > bin/smoke/out.log 2>&1
grep -aE '已加载场景|压测开始|总迭代|总错误率' bin/smoke/out.log | head -5
rm -rf bin/smoke
echo "--- ldd（应为 not a dynamic executable）---"
ldd bin/hermitix-load-linux-amd64 2>&1 | head -1
`

func main() {
	root := repoRoot()
	if st, err := os.Stat(root); err != nil || !st.IsDir() {
		fmt.Printf("!!! 仓库路径不存在: %s\n", root)
		os.Exit(1)
	}

	if hasFlag("--binary") {
		os.Exit(smokeBinary(root))
	}

	// 包过滤：非 "-" 开头的参数当 go test 的包列表，空则全仓
	var pkgs []string
	for _, a := range os.Args[1:] {
		if !strings.HasPrefix(a, "-") {
			pkgs = append(pkgs, a)
		}
	}
	if len(pkgs) == 0 {
		pkgs = []string{"./..."}
	}

	// -v 挂仓库进容器：必须是 Windows 风格绝对路径（D:\workspace\hermitix-load），
	// Git Bash 的 /d/workspace/hermitix-load 是 MSYS 伪路径，Docker 不认（踩过）。
	cmd := exec.Command("docker", "run", "--rm",
		"-v", root+":/src",
		"-w", "/src",
		image,
		"go", "test", "-count=1", "-vet=off")
	cmd.Args = append(cmd.Args, pkgs...)
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr

	fmt.Printf("=== 在 linux 容器里跑：%s\n", strings.Join(pkgs, " "))
	fmt.Printf("    镜像 %s\n", image)
	if err := cmd.Run(); err != nil {
		rc := 1
		if ee, ok := err.(*exec.ExitError); ok {
			rc = ee.ExitCode()
		}
		fmt.Printf("\n!!! linux 侧测试失败（退出码 %d）\n", rc)
		os.Exit(1)
	}
	fmt.Println("\n=== linux 侧测试通过 ===")
}

// smokeBinary 跑交叉编译出来的 linux agent，验它真能执行。
func smokeBinary(root string) int {
	exe := filepath.Join(root, "bin", "hermitix-load-linux-amd64")
	if !exists(exe) {
		fmt.Printf("!!! 找不到 %s，先跑 tools\\build\\build.cmd cross\n", exe)
		return 1
	}

	fmt.Printf("=== linux agent 冒烟：%s\n", exe)
	cmd := exec.Command("docker", "run", "--rm",
		"-v", root+":/src",
		"-w", "/src",
		image, "sh", "-c", smoke)
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Run(); err != nil {
		rc := 1
		if ee, ok := err.(*exec.ExitError); ok {
			rc = ee.ExitCode()
		}
		fmt.Printf("\n!!! linux agent 冒烟失败（退出码 %d）\n", rc)
		return 1
	}
	fmt.Println("\n=== linux agent 冒烟通过 ===")
	return 0
}

func hasFlag(name string) bool {
	for _, a := range os.Args[1:] {
		if a == name {
			return true
		}
	}
	return false
}

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

// repoRoot 向上找 go.mod。不用固定上跳层数——脚本挪进子目录后，
// 写死几级就会悄悄指错目录，而症状是"找不到场景文件"。
func repoRoot() string {
	dir, _ := os.Getwd()
	here := dir
	for {
		if _, err := os.Stat(filepath.Join(dir, "go.mod")); err == nil {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			fmt.Printf("!!! 找不到仓库根（向上找不到 go.mod）：%s\n", here)
			os.Exit(1)
		}
		dir = parent
	}
}
