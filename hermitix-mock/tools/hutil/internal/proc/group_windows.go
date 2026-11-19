//go:build windows

package proc

import "os"

// killGroup：Windows 无进程组信号，只能对单个进程发。
// Windows 上启动时已用 CREATE_NEW_PROCESS_GROUP，语义由 TerminateProcess 承担。
func killGroup(pid, sig int) error {
	p, err := os.FindProcess(pid)
	if err != nil {
		return err
	}
	return p.Signal(signalOf(sig))
}
