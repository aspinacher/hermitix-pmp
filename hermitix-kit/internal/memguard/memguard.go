// Package memguard 构建前内存守护:可用物理内存不足时拒绝重活,
// 避免把宿主进程压崩(降载纪律的机器侧防线)。--force 可明确覆盖。
package memguard

import "fmt"

// DefaultThresholdMB 缺省阈值:可用物理内存 4GB(与规范 §6 一致)。
const DefaultThresholdMB = 4096

// FreeMemMB 当前可用物理内存(MB)。平台实现见 *_windows / *_linux / *_other。
func FreeMemMB() (uint64, error) { return freeMemMB() }

// Guard 用真实探测值做检查;探测失败时只有 force 才放行——
// 宁可误拦一次构建,也不放过一次把宿主压崩的机会。
func Guard(thresholdMB uint64, force bool) error {
	free, err := FreeMemMB()
	if err != nil {
		if force {
			return nil
		}
		return fmt.Errorf("无法探测可用内存(%v);重构建属重活,请先释放内存,或用 --force 明确放行", err)
	}
	return GuardWith(free, thresholdMB, force)
}

// GuardWith 纯逻辑检查,便于单测:可用 < 阈值且未 force → 拒绝并给出提示。
func GuardWith(freeMB, thresholdMB uint64, force bool) error {
	if freeMB >= thresholdMB || force {
		return nil
	}
	return fmt.Errorf("可用内存 %dMB 低于阈值 %dMB,拒绝构建(防止把宿主进程压崩);确要继续请加 --force", freeMB, thresholdMB)
}
