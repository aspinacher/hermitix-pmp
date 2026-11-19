// Package runner hx run / hx seed run 的共享启动引擎:
// 定位 JDK 25 与 Maven,组装 jar / classpath 两种启动模式(蓝本 hx-run 语义),
// 构建前置步骤带内存守护(降载纪律)。项目差异全部来自 config/projects.yml 的 run: 段。
package runner

import (
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"time"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/exec"
	"hermitix-kit/internal/memguard"
	"hermitix-kit/internal/project"
)

// Options 启动选项。
type Options struct {
	Build     bool // 强制重新构建(否则仅产物缺失时才构建)
	Classpath bool // 用 target/classes + 依赖 classpath,而不是 jar
	DryRun    bool // 只准备并打印命令,不真正启动
	Force     bool // 内存守护拒绝时强行放行
}

// Plan 一次启动的完整计划:先跑 PreSteps(构建),再按 Kind 组装最终命令。
type Plan struct {
	Dir        string
	Env        []string
	Base       []string // java + JVM 参数(UTF-8 三件套,Windows 默认 GBK 的实测教训)
	Kind       string   // jar | classpath
	JarPath    string
	CPFile     string
	ClassesDir string
	Main       string
	ProgArgs   []string
	PreSteps   [][]string // 前置构建命令(已解析出 mvn 绝对路径)
	LogPath    string     // 主命令日志(.tmp/)
	PreLogFmt  string     // 前置日志文件名模板(含 %d)
	DryRun     bool
	Force      bool
	Threshold  uint64
}

// Runner 启动引擎。
type Runner struct {
	kitRoot  string
	threshMB int
	findJdk  func() (string, error)
	findMvn  func() (string, error)
}

// New 构造引擎;阈值取注册表配置。
func New(kitRoot string, reg *project.Registry) *Runner {
	return &Runner{
		kitRoot:  kitRoot,
		threshMB: reg.ThresholdMB(),
		findJdk:  exec.FindJdk25,
		findMvn:  exec.FindMvn,
	}
}

// SetResolvers 注入工具定位(单测用)。
func (r *Runner) SetResolvers(jdk func() (string, error), mvn func() (string, error)) {
	r.findJdk, r.findMvn = jdk, mvn
}

// TargetFor 按名取启动目标;name 为空取第一个(文档化行为:配置顺序即缺省顺序)。
func TargetFor(proj *config.Project, name string) (*config.RunTarget, error) {
	if len(proj.RunTargets) == 0 {
		return nil, fmt.Errorf("项目 %s 未定义 run 目标(projects.yml 的 run: 段),无法启动", proj.Name)
	}
	if name == "" {
		return &proj.RunTargets[0], nil
	}
	for i := range proj.RunTargets {
		if proj.RunTargets[i].Name == name {
			return &proj.RunTargets[i], nil
		}
	}
	var names []string
	for _, rt := range proj.RunTargets {
		names = append(names, rt.Name)
	}
	return nil, fmt.Errorf("项目 %s 没有启动目标 %q;可用:%s", proj.Name, name, strings.Join(names, ", "))
}

// Plan 组装启动计划。产物缺失或 --build 时给出前置构建步骤。
func (r *Runner) Plan(proj *config.Project, rt *config.RunTarget, progArgs []string, o Options) (*Plan, error) {
	root := filepath.Join(r.kitRoot, filepath.FromSlash(proj.Path))
	jdk, err := r.findJdk()
	if err != nil {
		return nil, err
	}
	java := filepath.Join(jdk, "bin", exec.ExeName("java"))
	ts := time.Now().Format("20060102-150405")
	p := &Plan{
		Dir: root,
		Env: exec.ChildEnv(jdk),
		Base: []string{java,
			"-Dstdout.encoding=UTF-8",
			"-Dstderr.encoding=UTF-8",
			"-Dfile.encoding=UTF-8",
		},
		Main:      rt.Main,
		DryRun:    o.DryRun,
		Force:     o.Force,
		Threshold: uint64(r.threshMB),
		LogPath: filepath.Join(r.kitRoot, ".tmp",
			fmt.Sprintf("run-%s-%s.log", proj.Name, ts)),
		PreLogFmt: filepath.Join(r.kitRoot, ".tmp",
			fmt.Sprintf("prepare-%s-%s-%%d.log", proj.Name, ts)),
	}
	if rt.PrependTarget {
		// 多目标复用同一主类(如 serve 复用 cli 主类)时,目标名要回传当子命令
		p.ProgArgs = append([]string{rt.Name}, progArgs...)
	} else {
		p.ProgArgs = append([]string{}, progArgs...)
	}
	if o.Classpath {
		p.Kind = "classpath"
		p.CPFile = filepath.Join(root, "target", "cp.txt")
		p.ClassesDir = filepath.Join(root, "target", "classes")
		if o.Build || !exists(p.CPFile) {
			mvn, err := r.findMvn()
			if err != nil {
				return nil, err
			}
			p.PreSteps = [][]string{
				{mvn, "-q", "-DskipTests", "install"},
				{mvn, "-q", "dependency:build-classpath", "-Dmdep.outputFile=" + p.CPFile},
			}
		}
	} else {
		p.Kind = "jar"
		if rt.Jar == "" {
			return nil, fmt.Errorf("目标 %s 未配置 jar 文件名,只能 --classpath 模式启动", rt.Name)
		}
		p.JarPath = filepath.Join(root, "target", rt.Jar)
		if o.Build || !exists(p.JarPath) {
			mvn, err := r.findMvn()
			if err != nil {
				return nil, err
			}
			p.PreSteps = [][]string{{mvn, "-q", "-DskipTests", "package"}}
		}
	}
	return p, nil
}

// FinalArgv 组装最终 argv(classpath 模式要读 cp.txt,故在构建之后才能定)。
func (p *Plan) FinalArgv() ([]string, error) {
	argv := append([]string{}, p.Base...)
	switch p.Kind {
	case "jar":
		argv = append(argv, "-jar", p.JarPath)
	case "classpath":
		data, err := os.ReadFile(p.CPFile)
		if err != nil {
			return nil, fmt.Errorf("读取 classpath 失败(%s):%w——classpath 模式需要前置构建先生成它", p.CPFile, err)
		}
		cp := p.ClassesDir + string(os.PathListSeparator) + strings.TrimSpace(string(data))
		argv = append(argv, "-cp", cp, p.Main)
	default:
		return nil, fmt.Errorf("未知启动模式 %q", p.Kind)
	}
	return append(argv, p.ProgArgs...), nil
}

// Describe 人读的命令串(超长参数折叠,classpath 一行几千字符没法看——蓝本同款处理)。
func (p *Plan) Describe() string {
	argv, err := p.FinalArgv()
	if err != nil {
		// classpath 缓存还没生成时给占位描述,照样能预演
		argv = append(append([]string{}, p.Base...), "<cp 从 "+filepath.ToSlash(p.CPFile)+">", p.Main)
		argv = append(argv, p.ProgArgs...)
	}
	parts := make([]string, len(argv))
	for i, a := range argv {
		if len(a) < 60 {
			parts[i] = a
		} else {
			parts[i] = fmt.Sprintf("<…%d 字符>", len(a))
		}
	}
	return strings.Join(parts, " ")
}

// ExecuteTo 执行计划:前置构建(带内存守护)→ 主命令。
// console 为 nil 时按丢弃处理(DryRun 打印走它);冒烟传 io.Discard 只留结论。
// 返回子进程退出码;我们自身的失败(环境/内存守护)返回 -1 + 错误。
func (r *Runner) ExecuteTo(p *Plan, console io.Writer) (int, error) {
	if console == nil {
		console = io.Discard
	}
	if p.DryRun {
		for i, step := range p.PreSteps {
			fmt.Fprintf(console, "[dry-run] 前置构建 %d:%s(workdir %s)\n", i+1, strings.Join(step, " "), filepath.ToSlash(p.Dir))
		}
		fmt.Fprintf(console, "命令(预演,未执行):%s\n", p.Describe())
		fmt.Fprintf(console, "日志:%s\n", filepath.ToSlash(p.LogPath))
		return 0, nil
	}
	if len(p.PreSteps) > 0 {
		// 前置构建是重活:先过内存守护(降载纪律),探测失败时只有 force 放行
		if err := memguard.Guard(p.Threshold, p.Force); err != nil {
			return -1, err
		}
		env := append(append([]string{}, p.Env...),
			"MAVEN_OPTS="+exec.MergeMavenOpts(os.Getenv("MAVEN_OPTS")))
		for i, step := range p.PreSteps {
			fmt.Fprintf(console, "前置构建 %d/%d:%s\n", i+1, len(p.PreSteps), strings.Join(step, " "))
			code, err := exec.RunLoggedTo(step, p.Dir, env, fmt.Sprintf(p.PreLogFmt, i+1), console)
			if err != nil {
				return -1, err
			}
			if code != 0 {
				return code, nil // 退出码透传:构建失败按子进程码退出
			}
		}
		fmt.Fprintln(console, "构建完成。")
	}
	argv, err := p.FinalArgv()
	if err != nil {
		return -1, err
	}
	return exec.RunLoggedTo(argv, p.Dir, p.Env, p.LogPath, console)
}

// Execute 用当前进程输出执行(常规路径)。
func (r *Runner) Execute(p *Plan) (int, error) { return r.ExecuteTo(p, os.Stdout) }

func exists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}
