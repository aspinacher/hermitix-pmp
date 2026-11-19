package main

import (
	"strings"
	"testing"
)

// TestHasFlag / TestWithoutFlags 锁定三个开关的剥离行为。
//
// 这看着琐碎，但它决定「传给 Java 的参数」——剥不干净会让 Java 收到
// 一个它不认识的 --build，剥太干净又会把用户自己脚本的参数吃掉。
func TestHasFlag(t *testing.T) {
	args := []string{"cli", "run", "s.groovy", "--classpath", "-w", "."}
	if !hasFlag(args, "--classpath") {
		t.Error("--classpath 应被识别")
	}
	if hasFlag(args, "--build") {
		t.Error("--build 不在参数里，不该被识别")
	}
	// 空参数列表不该 panic
	if hasFlag(nil, "--build") {
		t.Error("nil 参数应返回 false")
	}
}

func TestWithoutFlags(t *testing.T) {
	in := []string{"--build", "cli", "run", "s.groovy", "--classpath", "--dry-run", "-w", "."}
	got := withoutFlags(in, "--build", "--classpath", "--dry-run")
	want := []string{"cli", "run", "s.groovy", "-w", "."}
	if strings.Join(got, " ") != strings.Join(want, " ") {
		t.Errorf("剥离后应为 %v，实际 %v", want, got)
	}
	// 不修改入参：调用方可能还要用原列表
	if strings.Join(in, " ") != strings.Join(
		[]string{"--build", "cli", "run", "s.groovy", "--classpath", "--dry-run", "-w", "."}, " ") {
		t.Error("withoutFlags 不应修改入参")
	}
	// 用户脚本自己的参数哪怕以 -- 开头也要保留（只剥这三个开关）
	in2 := []string{"cli", "run", "s.groovy", "--verbose"}
	got2 := withoutFlags(in2, "--build", "--classpath", "--dry-run")
	if strings.Join(got2, " ") != "cli run s.groovy --verbose" {
		t.Errorf("非开关参数应原样保留，实际 %v", got2)
	}
}

// TestJoinDisplayFoldsLongArgs 断言超长参数被折叠。
//
// classpath 通常几千字符，不折叠的话一行日志没法看，也没法复制粘贴去排查。
func TestJoinDisplayFoldsLongArgs(t *testing.T) {
	long := strings.Repeat("x", 5000)
	got := joinDisplay([]string{"java", long, "-jar", "a.jar"})
	if strings.Contains(got, long) {
		t.Error("超长参数应被折叠，不该原样出现")
	}
	if !strings.Contains(got, "5000") {
		t.Errorf("折叠提示应带上原长度，实际 %q", got)
	}
	if !strings.Contains(got, "-jar a.jar") {
		t.Errorf("短参数应原样保留，实际 %q", got)
	}
}

// TestJvmArgs 锁定 UTF-8 三件套与 GUI 的原生访问开关。
// TestJvmArgs 锁定 UTF-8 三件套——Windows 上中文日志不乱码的物理保证。
// UTF-8 三件套少了任何一个，Windows 上中文日志就会乱码——这是本项目
// 「日志中文化」约定的物理保证，必须在测试里钉住。
func TestJvmArgs(t *testing.T) {
	cli := strings.Join(jvmArgs("cli"), " ")
	for _, must := range []string{"-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dfile.encoding=UTF-8"} {
		if !strings.Contains(cli, must) {
			t.Errorf("cli 的 JVM 参数缺少 %s：%s", must, cli)
		}
	}
	if strings.Contains(cli, "--enable-native-access") {
		t.Error("cli 不需要放开原生访问")
	}

}
// TestProgramArgsPassesTargetForServe 锁定 serve 必须把目标名回传。
//
// 这条是实测漏掉的组合：原「四项对账」验过「--classpath cli」和「默认 serve」，
// 就是没验过「--classpath serve」。当时 jar/classpath 两条分支各写一遍这段逻辑，
// classpath 分支漏了 append(cmd, target)，于是 picocli 收到裸的 -w 报
// Unknown options——默认模式一直是好的，只有组合使用才暴露。
func TestProgramArgsPassesTargetForServe(t *testing.T) {
	cases := []struct {
		target  string
		wantArg bool
	}{
		{"cli", false},  // 纯透传，不该有目标名
		{"serve", true}, // 复用 CLI 主类，必须回传
	}
	for _, c := range cases {
		got := programArgs(c.target, "/repo", []string{"-w", "."})
		hasTarget := false
		for _, a := range got {
			if a == c.target {
				hasTarget = true
				break
			}
		}
		if hasTarget != c.wantArg {
			t.Errorf("target=%s: 目标名出现=%v，期望 %v（参数 %v）",
				c.target, hasTarget, c.wantArg, got)
		}
		// 用户参数必须原样跟在目标名之后
		if got[len(got)-2] != "-w" || got[len(got)-1] != "." {
			t.Errorf("target=%s: 用户参数被改动：%v", c.target, got)
		}
	}
}

