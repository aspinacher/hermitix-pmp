//go:build windows

package bg

import (
	"os/exec"
	"strconv"
	"syscall"
)

// detach 让子进程**脱离**当前控制台组。
//
// 为什么要它：前台任务被 Ctrl-C 打断时，进程组里的所有进程一起收信号——
// 若不脱离，后台任务会跟着前台一起死，「后台跑」就白做了。
//
// Windows 没有 setsid；对应的手段是给子进程**开一个新的进程组**
// （CREATE_NEW_PROCESS_GROUP），这样 Ctrl-C 发给前台组时不会波及它。
//
// ⚠ **不能加 DETACHED_PROCESS（0x8）**：那会让子进程**没有控制台**，
// 而 `mvn.cmd` 是**批处理**——批处理要靠控制台跑，脱离控制台会立刻被杀
// （退出码 0xc000013a = STATUS_CONTROL_C_EXIT，实测后台跑 mvn 必挂）。
// 故只用 CREATE_NEW_PROCESS_GROUP：既隔开 Ctrl-C，又保留控制台。
func detach(cmd *exec.Cmd) {
	const createNewProcessGroup = 0x00000200
	cmd.SysProcAttr = &syscall.SysProcAttr{
		CreationFlags: createNewProcessGroup,
	}
}

// alive 判进程是否还活着。
//
// Windows 上没有 kill(pid, 0) 那样的「信号 0 探测」，用 OpenProcess 拿句柄：
// 能打开且句柄有效 → 进程在。
func alive(pid int) bool {
	if pid <= 0 {
		return false
	}
	// PROCESS_QUERY_LIMITED_INFORMATION：只要最小权限就能问「它在不在」。
	handle, err := syscall.OpenProcess(0x1000, false, uint32(pid))
	if err != nil {
		return false
	}
	defer syscall.CloseHandle(handle)

	// GetExitCodeProcess：STILL_ACTIVE(259) 表示还活着。
	// 已经退出的进程，OpenProcess 仍可能成功（句柄指向已终止对象），
	// 但退出码会是真实退出值 —— 故要再问一次退出码。
	var code uint32
	if err := syscall.GetExitCodeProcess(handle, &code); err != nil {
		return false
	}
	return code == 259
}

// terminate 停掉进程。
//
// Windows 上没有 SIGTERM；要连**整棵进程树**一起收（后台任务可能自己起了
// docker / java 子进程），故用 taskkill /T /F。
func terminate(pid int) error {
	kill := exec.Command("taskkill", "/PID", strconv.Itoa(pid), "/T", "/F")
	kill.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	if err := kill.Run(); err != nil {
		// taskkill 失败（进程已经没了）不算错——那正是期望的结果。
		if !alive(pid) {
			return nil
		}
		return err
	}
	return nil
}
