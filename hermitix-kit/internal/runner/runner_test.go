package runner

import (
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"hermitix-kit/internal/config"
)

func fakeResolvers(r *Runner, jdkDir, mvnPath string) {
	r.SetResolvers(
		func() (string, error) { return jdkDir, nil },
		func() (string, error) { return mvnPath, nil },
	)
}

// seedProject 构造测试项目;path 必须是相对 kitRoot 的路径(注册表契约)。
func seedProject(relPath string, targets ...config.RunTarget) *config.Project {
	return &config.Project{Name: "demo", Path: relPath, RunTargets: targets}
}

func TestTargetFor(t *testing.T) {
	p := seedProject("x",
		config.RunTarget{Name: "cli", Main: "m.Cli"},
		config.RunTarget{Name: "serve", Main: "m.Cli", PrependTarget: true})
	rt, err := TargetFor(p, "")
	if err != nil || rt.Name != "cli" {
		t.Fatalf("缺省应取第一个:%v err=%v", rt, err)
	}
	rt, err = TargetFor(p, "serve")
	if err != nil || rt.Main != "m.Cli" || !rt.PrependTarget {
		t.Fatalf("按名取目标不符:%+v err=%v", rt, err)
	}
	if _, err := TargetFor(p, "nope"); err == nil || !strings.Contains(err.Error(), "cli, serve") {
		t.Fatalf("未知目标应列出可用名:%v", err)
	}
	if _, err := TargetFor(seedProject("y"), "cli"); err == nil {
		t.Fatal("未定义 run 目标应报错")
	}
}

func TestPlanJarMode(t *testing.T) {
	dir := t.TempDir() // kit 根;项目路径相对它
	jdk := t.TempDir()
	mvn := filepath.Join(t.TempDir(), "mvn")
	r := New(dir, mustReg(4096))
	fakeResolvers(r, jdk, mvn)
	proj := seedProject(".", config.RunTarget{Name: "cli", Main: "m.Cli", Jar: "app.jar"})

	// jar 存在 → 无前置步骤
	os.MkdirAll(filepath.Join(dir, "target"), 0o755)
	jar := filepath.Join(dir, "target", "app.jar")
	os.WriteFile(jar, []byte("x"), 0o644)
	p, err := r.Plan(proj, &proj.RunTargets[0], []string{"run", "s.groovy"}, Options{})
	if err != nil {
		t.Fatalf("Plan 失败:%v", err)
	}
	if len(p.PreSteps) != 0 || p.Kind != "jar" {
		t.Fatalf("jar 已存在不应有前置:%+v", p.PreSteps)
	}
	argv, err := p.FinalArgv()
	if err != nil {
		t.Fatal(err)
	}
	got := strings.Join(argv, " ")
	for _, want := range []string{"-jar", "app.jar", "-Dfile.encoding=UTF-8", "run", "s.groovy"} {
		if !strings.Contains(got, want) {
			t.Fatalf("argv 缺 %q:%s", want, got)
		}
	}
	if !strings.HasPrefix(got, filepath.Join(jdk, "bin")) {
		t.Fatalf("java 应来自注入的 JDK:%s", got)
	}

	// jar 缺失 → 前置 mvn package
	os.Remove(jar)
	p, err = r.Plan(proj, &proj.RunTargets[0], nil, Options{})
	if err != nil {
		t.Fatal(err)
	}
	if len(p.PreSteps) != 1 || p.PreSteps[0][0] != mvn {
		t.Fatalf("缺 jar 应有前置构建:%v", p.PreSteps)
	}

	// --build 强制重建
	os.WriteFile(jar, []byte("x"), 0o644)
	p, _ = r.Plan(proj, &proj.RunTargets[0], nil, Options{Build: true})
	if len(p.PreSteps) != 1 {
		t.Fatal("--build 应强制前置构建")
	}

	// 未配 jar → 报错
	proj2 := seedProject(".", config.RunTarget{Name: "cli", Main: "m.Cli"})
	if _, err := r.Plan(proj2, &proj2.RunTargets[0], nil, Options{}); err == nil {
		t.Fatal("未配 jar 应报错")
	}
}

func TestPlanClasspathAndPrepend(t *testing.T) {
	dir := t.TempDir()
	r := New(dir, mustReg(4096))
	fakeResolvers(r, t.TempDir(), "mvn")
	proj := seedProject(".",
		config.RunTarget{Name: "serve", Main: "m.Main", PrependTarget: true})

	p, err := r.Plan(proj, &proj.RunTargets[0], []string{"-w", "."}, Options{Classpath: true})
	if err != nil {
		t.Fatal(err)
	}
	if len(p.PreSteps) != 2 { // install + build-classpath
		t.Fatalf("classpath 模式缺省应有两个前置:%v", p.PreSteps)
	}
	// cp.txt 生成后不再前置
	os.MkdirAll(filepath.Join(dir, "target"), 0o755)
	os.WriteFile(filepath.Join(dir, "target", "cp.txt"), []byte("a.jar;b.jar"), 0o644)
	p, _ = r.Plan(proj, &proj.RunTargets[0], nil, Options{Classpath: true})
	if len(p.PreSteps) != 0 {
		t.Fatalf("cp.txt 已存在不应有前置:%v", p.PreSteps)
	}
	argv, err := p.FinalArgv()
	if err != nil {
		t.Fatal(err)
	}
	got := strings.Join(argv, " ")
	if !strings.Contains(got, "-cp") || !strings.Contains(got, "a.jar;b.jar") {
		t.Fatalf("classpath argv 不符:%s", got)
	}
	// serve 的目标名回传为最后一个参数(PrependTarget:主类之后第一个程序参数)
	if argv[len(argv)-1] != "serve" {
		t.Fatalf("目标名应回传为主类后的第一个程序参数:%v", argv[len(argv)-3:])
	}
}

func TestExecuteToDryRun(t *testing.T) {
	dir := t.TempDir()
	r := New(dir, mustReg(4096))
	fakeResolvers(r, t.TempDir(), "mvn")
	proj := seedProject(".", config.RunTarget{Name: "cli", Main: "m.Cli", Jar: "app.jar"})
	p, err := r.Plan(proj, &proj.RunTargets[0], nil, Options{DryRun: true})
	if err != nil {
		t.Fatal(err)
	}
	var sb strings.Builder
	code, err := r.ExecuteTo(p, &sb)
	if err != nil || code != 0 {
		t.Fatalf("dry-run 应当 0:%d %v", code, err)
	}
	if !strings.Contains(sb.String(), "预演") {
		t.Fatalf("dry-run 输出不符:%s", sb.String())
	}
}

func TestStamp(t *testing.T) {
	dir := t.TempDir()
	srcDir := filepath.Join(dir, "src", "main", "java")
	os.MkdirAll(srcDir, 0o755)
	os.MkdirAll(filepath.Join(dir, "target"), 0o755)
	jar := filepath.Join(dir, "target", "app.jar")
	java := filepath.Join(srcDir, "A.java")
	os.WriteFile(jar, []byte("j"), 0o644)
	os.WriteFile(java, []byte("c"), 0o644)

	// 时间间隔取 1 小时级:远大于任何文件系统时间戳粒度,不与真实写入时间竞态
	base := time.Now()
	set := func(p string, at time.Time) {
		t.Helper()
		if err := os.Chtimes(p, at, at); err != nil {
			t.Fatalf("Chtimes %s:%v", p, err)
		}
	}
	// jar 比源码新 1 小时 → 不 stale
	set(java, base.Add(-2*time.Hour))
	set(jar, base.Add(-1*time.Hour))
	if res := Stamp(dir); res.Stale {
		t.Fatalf("jar 新不应过期:%+v", res)
	}
	// 源码比 jar 新 1 小时 → stale 且带漂移秒数
	set(java, base)
	res := Stamp(dir)
	if !res.Stale || res.DriftSecs < 3500 {
		t.Fatalf("源码更新应判过期:%+v", res)
	}
	// jar 缺失 → stale 带原因
	os.Remove(jar)
	res = Stamp(dir)
	if !res.Stale || res.Reason == "" {
		t.Fatalf("jar 缺失应判过期并说明:%+v", res)
	}
	// .java 不存在 → stale 带原因
	os.RemoveAll(filepath.Join(dir, "src"))
	if res := Stamp(dir); !res.Stale {
		t.Fatal("无源码应判过期")
	}
}

type nopCloser struct{ io.Writer }
