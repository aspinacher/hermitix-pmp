package proc

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/paths"
)

// 重型命令并发闸（L4，docs 16 册）：同一时刻只允许一个重型子命令在跑。
//
// ## 为什么需要
//
// hutil 的多个子命令可以同时跑（人同时敲两条、或 agent 会话叠加），
// Maven/Go 编译/jlink 的内存峰值会相互叠加把机器压穿（2026-11-16 事故根因 4）。
//
// ## 机制：OS 级字节锁，进程死亡锁自动消失
//
// 闸文件 .tmp/heavy-command.lock 上加**独占字节锁**（Windows LockFileEx / Unix flock）。
// 锁随进程存活：任何一端崩溃/被杀，OS 自动释放——**不存在陈锁**；
// 这正是不用「PID 文件+存活探测」的原因（那套要处理陈锁，复杂且易错）。
//
// ## 闸只加在叶子命令
//
// build / e2e-smoke / dist / packaging 各自持闸；check-all 串行调这些叶子，
// **自己不持闸**——否则它的子进程会撞死在自己持有的闸上（自死锁）。
//
// ## 冲突语义
//
// 拿不到闸 = 明确报「已有重型命令在跑（上次登记: …）」，退出码 1；
// 不排队、不重试（排队语义留给调用方/CI 决定）。

// gateLockOffset 锁标记字节的位置：1MB 处，远离 0 号偏移的登记内容。
// （Windows 字节锁连「读」都挡,实测 os.ReadFile 撞锁区间直接被拒——
// 故锁区间必须远离任何会被正常读取的内容。）
const gateLockOffset = 1 << 20

// AcquireGate 尝试独占重型命令闸。拿到时返回 release（必须 defer）；
// 被占时返回 error（含上次登记信息）。闸失败只挡住本次命令，不拖累系统。
func AcquireGate(label string) (func(), error) {
	if err := os.MkdirAll(paths.TmpDir, 0o755); err != nil {
		return nil, fmt.Errorf("建闸目录失败: %w", err)
	}
	f, err := os.OpenFile(filepath.Join(paths.TmpDir, "heavy-command.lock"), os.O_CREATE|os.O_RDWR, 0o666)
	if err != nil {
		return nil, fmt.Errorf("打开闸文件失败: %w", err)
	}
	ok, err := tryLockExclusive(f)
	if err != nil {
		_ = f.Close()
		return nil, fmt.Errorf("加闸失败: %w", err)
	}
	if !ok {
		hint := strings.TrimSpace(readHolder(f))
		if hint == "" {
			hint = "未知命令（登记缺失）"
		}
		_ = f.Close()
		return nil, fmt.Errorf("已有重型命令在跑（上次登记: %s）——等它结束后再试", hint)
	}
	// 持锁后登记持锁者（尽力而为）。**登记在 0 号偏移、锁标记在 1MB 偏移**——
	// Windows 的字节锁连「本进程新开的读句柄」都挡（实测 os.ReadFile 直接被拒），
	// 故锁区间放在远超文件长度的 1MB 处，正常读内容永不撞上。
	if _, serr := f.Seek(0, 0); serr == nil {
		_ = f.Truncate(0) // 清掉旧登记（远处的锁标记不受截断影响）
		_, _ = f.WriteString(label + " pid=" + fmt.Sprint(os.Getpid()))
	}
	done := false
	return func() {
		if done {
			return // 重复 release 安全
		}
		done = true
		unlockGate(f)
		_ = f.Close()
	}, nil
}

// readHolder 读闸文件里的持锁登记（尽力而为；读不到就空串）。
func readHolder(f *os.File) string {
	if _, err := f.Seek(0, 0); err != nil {
		return ""
	}
	buf := make([]byte, 256)
	n, _ := f.Read(buf)
	if n <= 0 {
		return ""
	}
	return string(buf[:n])
}
