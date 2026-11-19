package cmdutil

import (
	"fmt"
	"path/filepath"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/runner"
)

func newRunCmd() *cobra.Command {
	var f struct {
		project   string
		target    string
		build     bool
		classpath bool
		dryRun    bool
		force     bool
	}
	cmd := &cobra.Command{
		Use:     "run --project <项目> [--target <目标>] -- [程序参数...]",
		Short:   "统一启动入口:按 projects.yml 的 run 目标启动项目",
		GroupID: "common",
		Long: `统一启动入口(为 orbit 集成预留)。
项目怎么启动全部来自 config/projects.yml 的 run: 段(主类/jar/是否回传目标名),
新增项目的启动能力 = 加一段配置,不改核心代码;orbit 集成时直接消费本入口。
JDK 25 定位、UTF-8、jar/classpath 双模式、产物缺失自动构建,与 hx seed run 同一引擎。
程序参数要放在 -- 之后;--target 缺省取 run: 段的第一个目标。`,
		RunE: func(cmd *cobra.Command, args []string) error {
			if f.project == "" {
				return envErr("--project 必填;可用项目见 config/projects.yml")
			}
			dash := cmd.ArgsLenAtDash()
			progArgs := []string{}
			if dash >= 0 {
				progArgs = args[dash:]
			} else if len(args) > 0 {
				return envErr("程序参数请放在 -- 之后:hx run --project %s -- <参数...>", f.project)
			}
			kitRoot, reg, err := loadKitRegistry()
			if err != nil {
				return err
			}
			proj, err := reg.Get(f.project)
			if err != nil {
				return &exitCodeError{code: 2, err: err}
			}
			rt, err := runner.TargetFor(proj, f.target)
			if err != nil {
				return &exitCodeError{code: 2, err: err}
			}
			r := runner.New(kitRoot, reg)
			plan, err := r.Plan(proj, rt, progArgs, runner.Options{
				Build: f.build, Classpath: f.classpath, DryRun: f.dryRun, Force: f.force,
			})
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
		},
	}
	cmd.Flags().StringVarP(&f.project, "project", "p", "", "目标项目名(config/projects.yml 里的键,必填)")
	cmd.Flags().StringVarP(&f.target, "target", "t", "", "启动目标名;缺省取 run: 段第一个")
	cmd.Flags().BoolVar(&f.build, "build", false, "强制重新构建(否则仅产物缺失时才构建)")
	cmd.Flags().BoolVar(&f.classpath, "classpath", false, "用 target/classes + 依赖 classpath 启动,而不是 jar")
	cmd.Flags().BoolVar(&f.dryRun, "dry-run", false, "只准备并打印命令,不真正启动")
	cmd.Flags().BoolVar(&f.force, "force", false, "可用内存低于阈值时强行执行构建(慎用)")
	return cmd
}
