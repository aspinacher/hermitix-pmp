package cmdutil

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/runner"
	"hermitix-kit/internal/smoke"
)

// seedProjectName seed 域命令绑定的项目(projects.yml 的键)。
const seedProjectName = "hermitix-seed"

func newSeedCmd() *cobra.Command {
	seed := &cobra.Command{
		Use:     "seed",
		Short:   "hermitix-seed 域命令(run/serve/stamp/smoke)",
		GroupID: "seed",
		Long: `hermitix-seed 的域命令(蓝本 seed tools 的 hx-run / hx-stamp / hx-smoke)。
启动方式来自 config/projects.yml 的 run: 段,冒烟清单来自 smoke: 段——
配置化是通用化核心:换项目只改配置。hx run --project hermitix-seed 是 run/serve 的通用等价形态。`,
	}
	seed.AddCommand(newSeedRunCmd(), newSeedServeCmd(), newSeedStampCmd(), newSeedSmokeCmd())
	return seed
}

// runSeedTarget 启动 seed 的一个目标(target 为空取 run: 段第一个)。
func runSeedTarget(target string, progArgs []string, o runner.Options) error {
	kitRoot, reg, err := loadKitRegistry()
	if err != nil {
		return err
	}
	proj, err := reg.Get(seedProjectName)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	rt, err := runner.TargetFor(proj, target)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	r := runner.New(kitRoot, reg)
	plan, err := r.Plan(proj, rt, progArgs, o)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	code, err := r.Execute(plan)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	if code != 0 {
		return &exitCodeError{code: code, err: fmt.Errorf("启动的进程以退出码 %d 结束(日志 %s)", code, filepath.ToSlash(plan.LogPath))}
	}
	return nil
}

func newSeedRunCmd() *cobra.Command {
	var f struct{ build, classpath, dryRun, force bool }
	cmd := &cobra.Command{
		Use:   "run [flags] <target> [程序参数...]",
		Short: "启动 seed(目标来自 projects.yml 的 run 段,如 cli/serve)",
		Args:  cobra.MinimumNArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			// 目标名之后的参数原样透传给主类,不再按 cobra 开关解析
			return runSeedTarget(args[0], args[1:], runner.Options{
				Build: f.build, Classpath: f.classpath, DryRun: f.dryRun, Force: f.force,
			})
		},
	}
	cmd.Flags().SetInterspersed(false) // 首个位置参数之后全部视为程序参数(无返回值,直接调)
	cmd.Flags().BoolVar(&f.build, "build", false, "强制重新构建(否则仅产物缺失时才构建)")
	cmd.Flags().BoolVar(&f.classpath, "classpath", false, "用 target/classes + 依赖 classpath 启动,而不是 jar")
	cmd.Flags().BoolVar(&f.dryRun, "dry-run", false, "只准备并打印命令,不真正启动")
	cmd.Flags().BoolVar(&f.force, "force", false, "可用内存低于阈值时强行执行构建(慎用)")
	return cmd
}

func newSeedServeCmd() *cobra.Command {
	var f struct{ build, classpath, dryRun, force bool }
	cmd := &cobra.Command{
		Use:   "serve [程序参数...]",
		Short: "启动 seed Web 服务(run 目标 serve)",
		RunE: func(cmd *cobra.Command, args []string) error {
			return runSeedTarget("serve", args, runner.Options{
				Build: f.build, Classpath: f.classpath, DryRun: f.dryRun, Force: f.force,
			})
		},
	}
	cmd.Flags().SetInterspersed(false)
	cmd.Flags().BoolVar(&f.build, "build", false, "强制重新构建(否则仅产物缺失时才构建)")
	cmd.Flags().BoolVar(&f.classpath, "classpath", false, "用 target/classes + 依赖 classpath 启动")
	cmd.Flags().BoolVar(&f.dryRun, "dry-run", false, "只准备并打印命令,不真正启动")
	cmd.Flags().BoolVar(&f.force, "force", false, "可用内存低于阈值时强行执行构建(慎用)")
	return cmd
}

func newSeedStampCmd() *cobra.Command {
	var asJSON bool
	cmd := &cobra.Command{
		Use:   "stamp",
		Short: "源码与 jar 新旧比对(过期退 1)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			kitRoot, reg, err := loadKitRegistry()
			if err != nil {
				return err
			}
			proj, err := reg.Get(seedProjectName)
			if err != nil {
				return &exitCodeError{code: 2, err: err}
			}
			root := filepath.Join(kitRoot, filepath.FromSlash(proj.Path))
			res := runner.Stamp(root)
			if asJSON {
				enc := json.NewEncoder(os.Stdout)
				enc.SetEscapeHTML(false)
				if err := enc.Encode(res); err != nil {
					return err
				}
			} else {
				jarText := res.Jar
				if jarText == "" {
					jarText = "(未找到 target/*.jar)"
				}
				fmt.Println("最新源码改动:", res.NewestSrc)
				fmt.Println("已构建 jar  :", jarText)
				if res.Reason != "" {
					fmt.Println("  ·", res.Reason)
				} else {
					fmt.Println("✓ Java 产物比源码新,可以放心验证。")
				}
			}
			if res.Stale {
				return &exitCodeError{code: 1, err: fmt.Errorf("产物过期——先 hx build --project %s 或 hx seed run --build 再验证(蓝本 hx-stamp 契约:过期退 1)", seedProjectName)}
			}
			return nil
		},
	}
	cmd.Flags().BoolVar(&asJSON, "json", false, "以 JSON 输出")
	return cmd
}

func newSeedSmokeCmd() *cobra.Command {
	var verbose bool
	cmd := &cobra.Command{
		Use:   "smoke",
		Short: "全 CLI 冒烟(命令清单进 projects.yml)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			kitRoot, reg, err := loadKitRegistry()
			if err != nil {
				return err
			}
			proj, err := reg.Get(seedProjectName)
			if err != nil {
				return &exitCodeError{code: 2, err: err}
			}
			if proj.Smoke == nil {
				return &exitCodeError{code: 2, err: fmt.Errorf("项目 %s 未定义 smoke 段(config/projects.yml)", seedProjectName)}
			}
			fmt.Printf("seed 冒烟开始(命令清单:config/projects.yml → %s.smoke)\n", seedProjectName)
			res, err := smoke.Run(proj, proj.Smoke, smoke.Deps{
				Runner:   runner.New(kitRoot, reg),
				ProjRoot: filepath.Join(kitRoot, filepath.FromSlash(proj.Path)),
				Verbose:  verbose,
				LogDir:   filepath.Join(kitRoot, ".tmp"),
			})
			if err != nil {
				return err
			}
			fmt.Printf("\n冒烟结果:通过 %d,失败 %d,跳过 %d\n", res.Passed, res.Failed, res.Skipped)
			if res.Failed > 0 {
				return &exitCodeError{code: 1, err: fmt.Errorf("冒烟有 %d 步失败(日志见 .tmp/)", res.Failed)}
			}
			fmt.Println("全部冒烟步骤在真实工作区跑通。")
			return nil
		},
	}
	cmd.Flags().BoolVarP(&verbose, "verbose", "v", false, "同步透传每步子进程输出(默认静默只报结论,明细看 .tmp/ 日志)")
	return cmd
}
