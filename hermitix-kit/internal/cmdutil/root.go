// Package cmdutil hx 的命令装配层:把 cobra 命令与内部实现接起来。
//
// 命令模型(规范 §6):hx <domain> <action>,domain ∈ {load, mock, seed, orbit, common}。
// 首批命令(doctor/build/tools)都属于 common 域;P2 各项目工具迁入时挂到
// 各自 domain 组——新增命令的步骤见 README「如何新增子命令」。
//
// 退出码契约(与 seed hx 蓝本对齐):0 成功;1 一般失败;2 环境缺失/拒绝执行;
// hx build 透传子进程退出码。
package cmdutil

import (
	"errors"
	"fmt"
	"os"

	"github.com/spf13/cobra"
)

// exitCodeError 携带约定退出码的错误:Execute 按它决定进程退出值。
type exitCodeError struct {
	code int
	err  error
}

func (e *exitCodeError) Error() string {
	if e.err == nil {
		return fmt.Sprintf("退出码 %d", e.code)
	}
	return e.err.Error()
}

func (e *exitCodeError) Unwrap() error { return e.err }

// envErr 环境类错误(缺工具/内存守护拒绝),退出码 2。
func envErr(format string, args ...any) error {
	return &exitCodeError{code: 2, err: fmt.Errorf(format, args...)}
}

// NewRootCommand 装配 hx 根命令与首批子命令。
// 对标 cobra 官方模式(root + AddGroup 分组 + AddCommand):
// https://cobra.dev / https://github.com/spf13/cobra
func NewRootCommand() *cobra.Command {
	root := &cobra.Command{
		Use:     "hx",
		Short:   "hermitix 公共辅助工具箱",
		Version: Version, // 发布时由 scripts/release.ps1 经 -ldflags 注入(version.go)
		Long: `hx —— hermitix 公共辅助工具箱(Go 实现,规范 §6)。

命令模型:hx <domain> <action>,domain ∈ {load, mock, seed, orbit, common}。
通用命令(common 域):
  hx doctor        环境体检:jdk25/maven/go/cargo/git/可用内存
  hx build         构建项目模块(mvn/cargo/go,内置内存守护)
  hx tools list    辅助工具注册表(数据源 config/tools.yml)
  hx file          文件操作:read/find/replace/append/copy/delete(验证式替换)
  hx deps          Maven 中央仓库版本查询(带重试)
  hx probe sse     SSE 流探针(流式落盘,联调排障)
  hx run           统一启动入口(projects.yml 的 run 目标;orbit 集成预留)

seed 域命令(hermitix-seed,蓝本 tools/cmd/hx-run/hx-stamp/hx-smoke):
  hx seed run      启动 seed(cli/serve;JDK25+UTF-8+jar/classpath 双模式)
  hx seed stamp    源码与 jar 新旧比对(过期退 1)
  hx seed smoke    全 CLI 冒烟(命令清单进 projects.yml)

mock 域命令(hermitix-mock,蓝本 mock 仓 tools/hutil——高频原生、低频配置化透传):
  hx mock run <mode>     起挡板进程(九模式;-b 后台;-l 日志;监控端口预检)
  hx mock build <action> Maven 构建(test/coverage/compile/clean/package/install/all/java-version)
  hx mock test           全量单测(= hx mock build test)
  hx mock e2e-smoke      端到端冒烟(真实进程,八模式 40 项基线)
  hx mock <低频动作>      按 projects.yml 的 actions 表透传(cov/docs/packaging/dist/...)

项目定义在 config/projects.yml:新增项目只加配置,不改核心代码。

htpc 域命令(hermitix-htpc,蓝本 scripts/gate3.sh):
  hx htpc gate3     门3 全套核验:16 插件关键端点批量真跑(33 项 PASS/FAIL)
`,
		SilenceUsage:  true,
		SilenceErrors: true, // 统一在 Execute 打印,便于控制退出码
	}
	root.AddGroup(&cobra.Group{ID: "common", Title: "通用命令"})
	root.AddGroup(&cobra.Group{ID: "seed", Title: "seed 域命令(hermitix-seed)"})
	root.AddGroup(&cobra.Group{ID: "mock", Title: "mock 域命令(hermitix-mock)"})
	root.AddGroup(&cobra.Group{ID: "htpc", Title: "htpc 域命令(hermitix-htpc)"})
	root.AddCommand(
		newDoctorCmd(), newBuildCmd(), newToolsCmd(),
		newFileCmd(), newDepsCmd(), newProbeCmd(), newRunCmd(),
		newSeedCmd(), newMockCmd(), newHtpcCmd(),
	)
	return root
}

// Execute 运行根命令并返回进程退出码(供 main 的 os.Exit 使用)。
func Execute() int {
	ForceUtf8()
	if err := NewRootCommand().Execute(); err != nil {
		var ec *exitCodeError
		if errors.As(err, &ec) {
			if ec.err != nil {
				fmt.Fprintln(os.Stderr, "hx:", ec.err)
			}
			return ec.code
		}
		fmt.Fprintln(os.Stderr, "hx:", err)
		return 1
	}
	return 0
}
