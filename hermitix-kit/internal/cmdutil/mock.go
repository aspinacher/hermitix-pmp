package cmdutil

import (
	"fmt"
	"strings"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/mockops"
)

// mockProjectName mock 域命令绑定的项目(projects.yml 的键)。
const mockProjectName = "hermitix-mock"

// newMockCmd 装配 hx mock 域命令组。
// 高频动作(run/build/test/e2e-smoke)原生;低频动作按 projects.yml 的 actions 表
// 配置化透传——蓝本 hutil 的 20+ 子命令不逐个重写,由本组的兜底分发直调。
func newMockCmd() *cobra.Command {
	mock := &cobra.Command{
		Use:     "mock",
		Short:   "hermitix-mock 域命令(run/build/test/e2e-smoke + 低频透传)",
		GroupID: "mock",
		Long: `hermitix-mock 的域命令(蓝本:mock 仓 tools/hutil;高频原生、低频配置化透传)。

原生动作:
  hx mock run <mode> [参数]   起挡板进程(九模式;-b 后台;-l 日志;--dry-run 预演)
  hx mock build <action>      Maven 构建(test/coverage/compile/clean/package/install/all/java-version)
  hx mock test [选项]         等价 hx mock build test
  hx mock e2e-smoke           端到端冒烟(真实进程,八模式 40 项基线;先 build clean+package)

低频动作按 config/projects.yml 的 hermitix-mock.actions 段配置化透传
(exec 直调 mock 仓的 hutil,如 cov/docs/packaging/dist/check-all/...);
未登记的动作会报错并列出全部可用项。退出码契约:0 成功;1 失败;2 参数错/环境缺失;
build/test/e2e-smoke/透传均透传子进程退出码。`,
		// 透传动作的参数原样转交,不在 cobra 层解析(如 hx mock cov --all)。
		DisableFlagParsing: true,
		Args:               cobra.ArbitraryArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			if len(args) == 0 || args[0] == "-h" || args[0] == "--help" || args[0] == "help" {
				return cmd.Help()
			}
			return runMockPassthrough(args)
		},
	}
	mock.AddCommand(newMockRunCmd(), newMockBuildCmd(), newMockTestCmd(), newMockE2ESmokeCmd())
	return mock
}

// resolveMock 解析 mock 域环境(全量:含 JDK25;原生四个动作用)。
func resolveMock() (*mockops.Env, error) {
	kitRoot, reg, err := loadKitRegistry()
	if err != nil {
		return nil, err
	}
	proj, err := reg.Get(mockProjectName)
	if err != nil {
		return nil, &exitCodeError{code: 2, err: err}
	}
	env, err := mockops.Resolve(kitRoot, proj)
	if err != nil {
		return nil, &exitCodeError{code: 2, err: err}
	}
	return env, nil
}

// runMockPassthrough 兜底分发:按 projects.yml 的 actions 表透传低频动作。
func runMockPassthrough(args []string) error {
	kitRoot, reg, err := loadKitRegistry()
	if err != nil {
		return err
	}
	proj, err := reg.Get(mockProjectName)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	action, extra := args[0], args[1:]
	if a := proj.Action(action); a != nil {
		env, err := mockops.ResolveLite(kitRoot, proj) // 透传用不到 JDK,不强求环境
		if err != nil {
			return &exitCodeError{code: 2, err: err}
		}
		code, err := env.Passthrough(a, extra)
		if err != nil {
			return &exitCodeError{code: 2, err: err}
		}
		if code != 0 {
			return &exitCodeError{code: code, err: fmt.Errorf("透传动作 %s 以退出码 %d 结束(日志见 kit .tmp/)", action, code)}
		}
		return nil
	}
	return &exitCodeError{code: 2, err: fmt.Errorf("mock 域未知动作 %q。原生:run/build/test/e2e-smoke;可透传:%s(定义见 config/projects.yml 的 hermitix-mock.actions)",
		action, strings.Join(mockActionNames(proj), ", "))}
}

// mockActionNames 已登记的透传动作名(报错与总览用)。
func mockActionNames(proj *config.Project) []string {
	names := make([]string, 0, len(proj.Actions))
	for _, a := range proj.Actions {
		names = append(names, a.Name)
	}
	return names
}

// newMockRunCmd hx mock run:起挡板进程。
// 参数解析自己做(对齐蓝本 hutil run):第一个裸参数必须是模式名;
// 未知「-」开头参数当场拒(漏一个模式名就让挡板用错配置起来,这是不能错的一段);
// 模式名之后的裸参数原样透传给挡板进程。
func newMockRunCmd() *cobra.Command {
	cmd := &cobra.Command{
		Use:   "run [flags] <mode> [额外参数...]",
		Short: "起挡板进程(九模式;-b 后台/-l 日志/--dry-run 预演)",
		// 参数里混着透传给 java 的裸参数,交给 parseMockRunArgs 自己解析
		DisableFlagParsing: true,
		Args:               cobra.ArbitraryArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			for _, a := range args {
				if a == "-h" || a == "--help" {
					return cmd.Help()
				}
			}
			o, mode, extra, err := parseMockRunArgs(args)
			if err != nil {
				return err
			}
			env, err := resolveMock()
			if err != nil {
				return err
			}
			code, err := env.Run(mode, extra, *o)
			if err != nil {
				return &exitCodeError{code: code, err: err}
			}
			if code != 0 {
				if code == 130 {
					return &exitCodeError{code: 130, err: fmt.Errorf("服务被中断停止(退出码 130)")}
				}
				return &exitCodeError{code: code, err: fmt.Errorf("挡板进程以退出码 %d 结束", code)}
			}
			return nil
		},
	}
	return cmd
}

// parseMockRunArgs 蓝本 hutil run.parseArgs 的同款解析(拒绝路径必须先于起进程路径)。
func parseMockRunArgs(args []string) (*mockops.RunOpts, string, []string, error) {
	o := &mockops.RunOpts{}
	mode := ""
	var extra []string
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == "-b" || a == "--background":
			o.Background = true
		case a == "--background=true":
			o.Background = true
		case a == "--background=false":
			o.Background = false
		case a == "-l" || a == "--log":
			if i+1 >= len(args) {
				return nil, "", nil, &exitCodeError{code: 2, err: fmt.Errorf("--log 后要跟日志文件路径")}
			}
			o.LogFile = args[i+1]
			i++
		case strings.HasPrefix(a, "--log="):
			o.LogFile = strings.TrimPrefix(a, "--log=")
		case a == "--dry-run":
			o.DryRun = true
		case strings.HasPrefix(a, "-"):
			return nil, "", nil, &exitCodeError{code: 2, err: fmt.Errorf("未知选项: %s(可用:-b/--background,-l/--log <文件>,--dry-run;模式名后的裸参数原样透传)", a)}
		default:
			if mode == "" {
				mode = a // 第一个裸参数就是模式名(合法性在 env.Run 里按配置校验)
			} else {
				extra = append(extra, a)
			}
		}
	}
	if mode == "" {
		return nil, "", nil, &exitCodeError{code: 2, err: fmt.Errorf("缺少模式名;可用模式见 hx mock run --help 与 config/projects.yml 的 params.runModes")}
	}
	return o, mode, extra, nil
}

// newMockBuildCmd hx mock build:Maven 构建统一入口(蓝本 hutil build 同表同码)。
func newMockBuildCmd() *cobra.Command {
	var o mockops.BuildOpts
	cmd := &cobra.Command{
		Use:   "build <action>",
		Short: "Maven 构建(test/coverage/compile/clean/package/install/all/java-version)",
		Args:  cobra.ExactArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			return runMockBuild(args[0], o)
		},
	}
	bindMockBuildFlags(cmd, &o)
	return cmd
}

// newMockTestCmd hx mock test = hx mock build test(高频动作单列,可发现性优先)。
func newMockTestCmd() *cobra.Command {
	var o mockops.BuildOpts
	cmd := &cobra.Command{
		Use:   "test",
		Short: "跑 mock 全量单测(= hx mock build test)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			return runMockBuild("test", o)
		},
	}
	bindMockBuildFlags(cmd, &o)
	return cmd
}

func bindMockBuildFlags(cmd *cobra.Command, o *mockops.BuildOpts) {
	cmd.Flags().StringVarP(&o.TestClass, "test-class", "t", "", "只跑某个测试类(test/coverage)")
	cmd.Flags().StringArrayVarP(&o.Extra, "extra-args", "e", nil, "透传给 Maven 的额外参数(可重复)")
	cmd.Flags().StringArrayVarP(&o.Profiles, "profile", "P", nil, "Maven profile(可重复)")
	cmd.Flags().BoolVar(&o.Force, "force", false, "可用内存低于阈值时强行构建(慎用)")
	cmd.Flags().BoolVar(&o.DryRun, "dry-run", false, "只打印将执行的命令,不真构建")
}

// runMockBuild 装配阈值并执行;退出码契约:0 成功 / 1 构建失败 / 2 参数错。
func runMockBuild(action string, o mockops.BuildOpts) error {
	kitRoot, reg, err := loadKitRegistry()
	if err != nil {
		return err
	}
	proj, err := reg.Get(mockProjectName)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	o.ThresholdMB = uint64(reg.ThresholdMB())
	env, err := mockops.Resolve(kitRoot, proj)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	_ = kitRoot
	code, err := env.Build(action, o)
	if err != nil {
		return &exitCodeError{code: code, err: err}
	}
	if code != 0 {
		return &exitCodeError{code: code, err: fmt.Errorf("mock build %s 失败(退出码 %d)", action, code)}
	}
	return nil
}

// newMockE2ESmokeCmd hx mock e2e-smoke:真实进程冒烟(40 项基线)。
// 退出码按蓝本 hutil e2e 同款:任何失败(缺 jar/闸冲突/有 FAIL 项)都退 1。
func newMockE2ESmokeCmd() *cobra.Command {
	return &cobra.Command{
		Use:   "e2e-smoke",
		Short: "端到端冒烟(真实进程,八模式 40 项基线;先 build clean+package)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			env, err := resolveMock()
			if err != nil {
				return err
			}
			if err := env.E2ESmoke(); err != nil {
				// 蓝本 hutil e2e 同款:任何失败(缺 jar/闸冲突/有 FAIL 项)都退 1
				return &exitCodeError{code: 1, err: err}
			}
			return nil
		},
	}
}
