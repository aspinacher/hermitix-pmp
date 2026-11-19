package cmdutil

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/exec"
	"hermitix-kit/internal/memguard"
	"hermitix-kit/internal/project"
)

type buildFlags struct {
	project string
	module  string
	force   bool
	dryRun  bool
}

func newBuildCmd() *cobra.Command {
	var f buildFlags
	cmd := &cobra.Command{
		Use:     "build",
		Short:   "构建项目模块(mvn/cargo/go,内置内存守护)",
		GroupID: "common",
		RunE: func(cmd *cobra.Command, args []string) error {
			return runBuild(f)
		},
	}
	cmd.Flags().StringVarP(&f.project, "project", "p", "", "目标项目名(config/projects.yml 里的键,必填)")
	cmd.Flags().StringVarP(&f.module, "module", "m", "", "只构建指定模块;缺省按配置顺序全部模块串行构建")
	cmd.Flags().BoolVar(&f.force, "force", false, "可用内存低于阈值时强行构建(慎用)")
	cmd.Flags().BoolVar(&f.dryRun, "dry-run", false, "只打印将要执行的命令,不真正构建")
	return cmd
}

func runBuild(f buildFlags) error {
	if f.project == "" {
		return envErr("--project 必填;可用项目见 config/projects.yml")
	}
	cwd, _ := os.Getwd()
	exe, _ := os.Executable()
	kitRoot := project.FindKitRoot(cwd, filepath.Dir(exe))
	if kitRoot == "" {
		return envErr("找不到 hermitix-kit 根(向上没有 config/projects.yml);请在 kit 仓库内运行,或把二进制放回 kit 目录树")
	}
	reg, err := project.Load(kitRoot)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	proj, err := reg.Get(f.project)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}
	mods, err := reg.Modules(proj, f.module)
	if err != nil {
		return &exitCodeError{code: 2, err: err}
	}

	// 内存守护(降载纪律):重构建前查可用内存;不足即拒,--force 覆盖。
	// dry-run 不占内存,免检。
	if !f.dryRun {
		if err := memguard.Guard(uint64(reg.ThresholdMB()), f.force); err != nil {
			return &exitCodeError{code: 2, err: err}
		}
	}

	// JDK 25 惰性定位:有 maven 模块才需要
	needJdk := false
	for _, m := range mods {
		if m.Builder == "maven" {
			needJdk = true
			break
		}
	}
	var jdk string
	if needJdk {
		jdk, err = exec.FindJdk25()
		if err != nil {
			return envErr("%v", err)
		}
	}

	fmt.Printf("项目 %s(%s),%d 个模块,串行构建\n", proj.Name, filepath.ToSlash(proj.Path), len(mods))
	for _, m := range mods {
		argv, workdir, env, err := prepareModule(kitRoot, proj, m, jdk)
		if err != nil {
			return &exitCodeError{code: 2, err: err}
		}
		if f.dryRun {
			fmt.Printf("[dry-run] 模块 %s:%s(workdir %s)\n", m.Name, strings.Join(argv, " "), filepath.ToSlash(workdir))
			continue
		}
		logPath := filepath.Join(kitRoot, ".tmp",
			fmt.Sprintf("build-%s-%s-%s.log", proj.Name, m.Name, time.Now().Format("20060102-150405")))
		fmt.Printf("▶ 模块 %s:%s\n  日志:%s\n", m.Name, strings.Join(argv, " "), filepath.ToSlash(logPath))
		code, err := exec.RunLogged(argv, workdir, env, logPath)
		if err != nil {
			return err
		}
		if code != 0 {
			return &exitCodeError{code: code, err: fmt.Errorf("模块 %s 构建失败(退出码 %d),日志:%s", m.Name, code, filepath.ToSlash(logPath))}
		}
		fmt.Printf("✔ 模块 %s 完成\n", m.Name)
	}
	if f.dryRun {
		fmt.Println("dry-run 结束:未执行任何构建。")
	} else {
		fmt.Printf("构建完成:%s 全部模块通过。\n", proj.Name)
	}
	return nil
}

// prepareModule 把一个模块的定义落成最终命令/工作目录/环境(命令与项目定义在此汇合)。
func prepareModule(kitRoot string, proj *config.Project, m *config.Module, jdk string) (argv []string, dir string, env []string, err error) {
	argv = buildArgv(m)
	argv[0], err = resolveTool(argv[0])
	if err != nil {
		return nil, "", nil, err
	}
	dir = filepath.Join(kitRoot, filepath.FromSlash(proj.Path))
	if m.Workdir != "" {
		dir = filepath.Join(dir, filepath.FromSlash(m.Workdir))
	}
	if fi, err := os.Stat(dir); err != nil || !fi.IsDir() {
		return nil, "", nil, fmt.Errorf("模块 %s 的工作目录不存在:%s", m.Name, filepath.ToSlash(dir))
	}
	if m.Builder == "maven" {
		env = exec.ChildEnv(jdk)
		env = append(env, "MAVEN_OPTS="+exec.MergeMavenOpts(os.Getenv("MAVEN_OPTS")))
	}
	return argv, dir, env, nil
}

// buildArgv 纯函数:模块定义 → 最终 argv(BuildCmd 覆盖缺省命令,BuildArgs 一律追加)。
func buildArgv(m *config.Module) []string {
	var argv []string
	if len(m.BuildCmd) > 0 {
		argv = append([]string(nil), m.BuildCmd...)
	} else {
		argv = defaultBuildCmd(m.Builder)
	}
	return append(argv, m.BuildArgs...)
}

// defaultBuildCmd 各构建器的缺省命令。新增构建器 = 这里加一条 +
// config.allowedBuilders 加一个白名项,两处齐了才算完整支持。
func defaultBuildCmd(builder string) []string {
	switch builder {
	case "maven":
		return []string{"mvn", "-B", "-DskipTests", "package"}
	case "cargo":
		return []string{"cargo", "build"}
	case "go":
		return []string{"go", "build", "./..."}
	default:
		return []string{builder}
	}
}

// resolveTool 把 argv[0] 解析成可执行的绝对路径:mvn 走 wrapper 定位
// (PATH 上没有 mvn 也行),其余按 PATH。
func resolveTool(name string) (string, error) {
	if name == "mvn" {
		return exec.FindMvn()
	}
	return exec.LookTool(name)
}
