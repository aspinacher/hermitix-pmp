package mockops

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"hermitix-kit/internal/config"
)

// stubJdk 造一个假 JDK 目录并注入 findJdk25,测试完恢复。
func stubJdk(t *testing.T, dir string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Join(dir, "bin"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "bin", "java.exe"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	old := findJdk25
	findJdk25 = func() (string, error) { return dir, nil }
	t.Cleanup(func() { findJdk25 = old })
}

// TestFatJarPath_PomFirst pom 坐标优先,fallback 兜底,占位名殿后——蓝本同口径。
func TestFatJarPath_PomFirst(t *testing.T) {
	root := t.TempDir()
	// 无 pom 无 target → 占位名
	if got := fatJarPath(root); filepath.Base(got) != "hermitix-mock.jar" {
		t.Fatalf("占位名不符: %s", got)
	}
	// target 里有 jar、无 pom → 最新非 original jar
	if err := os.MkdirAll(filepath.Join(root, "target"), 0o755); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"original-old.jar", "real-1.0.jar"} {
		if err := os.WriteFile(filepath.Join(root, "target", name), []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if got := filepath.Base(fatJarPath(root)); got != "real-1.0.jar" {
		t.Fatalf("应回落 target 最新非 original jar,得到 %s", got)
	}
	// 有 pom → 坐标拼名
	pom := "<project>\n  <artifactId>hermitix-mock</artifactId>\n  <version>1.1.2</version>\n</project>\n"
	if err := os.WriteFile(filepath.Join(root, "pom.xml"), []byte(pom), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := filepath.Base(fatJarPath(root)); got != "hermitix-mock-1.1.2.jar" {
		t.Fatalf("pom 坐标应优先,得到 %s", got)
	}
}

// TestResolveLite_ParamsDriven runModes/metricsPort 从 params 来,缺省回蓝本九模式/19999。
func TestResolveLite_ParamsDriven(t *testing.T) {
	root := t.TempDir()
	proj := &config.Project{Name: "t", Path: "fake"}
	env, err := ResolveLite(root, proj)
	if err == nil {
		t.Fatal("目录不存在应报错")
	}
	if err := os.MkdirAll(filepath.Join(root, "fake"), 0o755); err != nil {
		t.Fatal(err)
	}
	env, err = ResolveLite(root, proj)
	if err != nil {
		t.Fatalf("ResolveLite 失败: %v", err)
	}
	if env.MetricsPort != defaultMetricsPort || len(env.Modes) != len(defaultModes) {
		t.Fatalf("缺省值不符: port=%d modes=%d", env.MetricsPort, len(env.Modes))
	}
	proj2 := &config.Project{Name: "t", Path: "fake", Params: map[string]any{
		"metricsPort": "20001",
		"runModes":    []string{"httpServer", "fileServer"},
	}}
	env2, err := ResolveLite(root, proj2)
	if err != nil {
		t.Fatalf("带 params 的 ResolveLite 失败: %v", err)
	}
	if env2.MetricsPort != 20001 || !env2.IsMode("fileServer") || env2.IsMode("tcpServer") {
		t.Fatalf("params 覆盖未生效: %+v", env2)
	}
	proj3 := &config.Project{Name: "t", Path: "fake", Params: map[string]any{"metricsPort": "70000"}}
	if _, err := ResolveLite(root, proj3); err == nil {
		t.Fatal("非法 metricsPort 应报错")
	}
}

// TestJavaArgs_DBeforeJar -D 必须在 -jar 之前;--mode 在 jar 之后;extra 收尾。
func TestJavaArgs_DBeforeJar(t *testing.T) {
	e := &Env{FatJar: "X.jar"}
	got := e.javaArgs("httpServer", []string{"--port=8081"}, "-Dhermitix.fileRoot=tmp")
	join := strings.Join(got, " ")
	if !strings.HasPrefix(join, "-Dhermitix.log.mode=httpServer -Dhermitix.fileRoot=tmp -jar X.jar --mode=httpServer --port=8081") {
		t.Fatalf("参数顺序不符: %s", join)
	}
}

// TestCollectActions 连写检测:clean + package 连写要被抓到(蓝本硬规则)。
func TestCollectActions(t *testing.T) {
	if got := collectActions("clean", []string{"package"}); len(got) != 2 {
		t.Fatalf("clean+package 应检出 2 个 action,得到 %v", got)
	}
	if got := collectActions("test", []string{"-e", "foo"}); len(got) != 1 {
		t.Fatalf("普通参数不算 action,得到 %v", got)
	}
}

// TestMvnPlan 各 action 的 goals 与蓝本 hutil build 一致(package/install 跳测,test 支持 -t)。
func TestMvnPlan(t *testing.T) {
	e := &Env{}
	o := BuildOpts{TestClass: "FooTest", Profiles: []string{"micronaut"}}
	if got := e.mvnPlan("test", o); len(got) != 1 || strings.Join(got[0], " ") != "-Pmicronaut test -Dtest=FooTest" {
		t.Fatalf("test 计划不符: %v", got)
	}
	if got := e.mvnPlan("package", o); strings.Join(got[0], " ") != "-Pmicronaut package -DskipTests" {
		t.Fatalf("package 计划不符: %v", got)
	}
	if got := e.mvnPlan("clean", BuildOpts{}); strings.Join(got[0], " ") != "clean" {
		t.Fatalf("clean 计划不符: %v", got)
	}
	if got := e.mvnPlan("coverage", BuildOpts{}); strings.Join(got[0], " ") != "test" {
		t.Fatalf("coverage 应复用 test 阶段(jacoco 挂在 pom),得到 %v", got)
	}
}

// TestNewestGoModTime 透传依赖的过期判定:新源码晚于产物才会触发重建。
func TestNewestGoModTime(t *testing.T) {
	dir := t.TempDir()
	if !newestGoModTime(dir).IsZero() {
		t.Fatal("空目录应返回零值时间")
	}
	p := filepath.Join(dir, "a.go")
	if err := os.WriteFile(p, []byte("package main"), 0o644); err != nil {
		t.Fatal(err)
	}
	if newestGoModTime(dir).Before(time.Now().Add(-time.Minute)) {
		t.Fatal("新写的源码应给出当前时间附近的时间戳")
	}
}

// TestSmokeErrorMessage 失败报告的口径固定,调用方(CI)靠它人读。
func TestSmokeErrorMessage(t *testing.T) {
	err := &SmokeError{Passed: 38, Total: 40}
	if !strings.Contains(err.Error(), "38/40") || !strings.Contains(err.Error(), "2 项失败") {
		t.Fatalf("报错口径不符: %s", err.Error())
	}
}
