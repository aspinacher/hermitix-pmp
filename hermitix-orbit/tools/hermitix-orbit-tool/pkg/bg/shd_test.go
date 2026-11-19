package bg

import (
	"strings"
	"testing"
)

func TestBuildShdScriptContent(t *testing.T) {
	p, content, err := BuildShdScript("D:\\repo", "D:\\repo\\tools\\bin\\hermitix-orbit-tool.exe", "s245-test3", []string{"test"})
	if err != nil {
		t.Fatalf("生成失败：%v", err)
	}
	for _, want := range []string{
		"$env:HERMITIX_SHD_PIDFILE = '" + p.Pid + "'",
		"$env:HERMITIX_BG_STATUS = '" + p.Status + "'",
		"*>> '" + p.Log + "'",
		"test",
	} {
		if !strings.Contains(content, want) {
			t.Fatalf("脚本缺 %q：\n%s", want, content)
		}
	}
	if !strings.HasSuffix(p.Script, ".ps1") {
		t.Fatalf("脚本应是 ps1（无窗口），实际：%s", p.Script)
	}
	if p.TaskName != "hermitix-orbit-shd-s245-test3" {
		t.Fatalf("计划任务名不对：%s", p.TaskName)
	}
}

// 「不要弹 cmd 窗口」是用户 2026-11-12 的明确反馈——WindowStyle Hidden 必须机械钉住。
func TestTaskSchedulerCommandHidesWindow(t *testing.T) {
	cmd := TaskSchedulerCommand("D:\\repo\\platform\\var\\bg\\x.ps1")
	if !strings.Contains(cmd, "-WindowStyle Hidden") {
		t.Fatalf("计划任务必须隐藏窗口运行：%s", cmd)
	}
	if !strings.Contains(cmd, "-File ") {
		t.Fatalf("应以 -File 方式跑脚本：%s", cmd)
	}
}

func TestBuildShdScriptRejectsBadName(t *testing.T) {
	if _, _, err := BuildShdScript("D:\\repo", "exe", "bad name", []string{"test"}); err == nil {
		t.Fatal("带空格的任务名应被拒（防路径逃逸）")
	}
	if _, _, err := BuildShdScript("D:\\repo", "exe", "", []string{"test"}); err == nil {
		t.Fatal("空任务名应被拒")
	}
}
