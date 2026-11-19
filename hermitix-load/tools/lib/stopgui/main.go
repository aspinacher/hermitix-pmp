// 停掉 GUI 与 mock 服务：按 PID 精确杀，不清空端口上的其它进程。
//
// Python 原版是 tools/lib/stop_gui.py，这里是它的 Go 翻译，编进
// bin/stopgui.exe。命令行规则要求不走 bash 直连，所以杀进程仍走
// taskkill，语义、输出与退出码和原版保持一致。
//
// 与原版的一处刻意差异——PID 文件怎么找：
//   原版按"脚本自身位置上跳两级"（tools/lib → tools → 仓库根）拼出
//   bin/gui.pid，这对 .py 源码成立；Go 版编成 exe 后通常就躺在 bin/ 里，
//   也可能被拷去别处，固定上跳层数会悄悄指错目录。因此改为：从可执行
//   文件位置向上找含 go.mod 的仓库根，取 <root>/bin/gui.pid；一路找不到
//   go.mod（exe 被拷出了仓库）就退回工作目录——与 tools/ 下各 Python
//   脚本"向上找 go.mod"的既有惯例一致。
package main

import (
	"bytes"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func main() {
	os.Exit(run())
}

func run() int {
	pidFile := locatePIDFile()

	data, err := os.ReadFile(pidFile)
	if err != nil {
		if os.IsNotExist(err) {
			fmt.Println("没有 PID 文件，GUI 可能不是本脚本起的")
			return 0
		}
		fmt.Fprintln(os.Stderr, "读 PID 文件失败:", err)
		return 1
	}

	for _, line := range strings.Fields(string(data)) {
		if pid, ok := canonicalPID(line); ok {
			kill(pid)
		} else {
			fmt.Printf("PID 文件里有非数字内容，跳过: %s\n", pyRepr(line))
		}
	}

	// 进程被 SIGKILL 时跑不到 defer，文件会留着；下一次 kill 一个
	// 已不存在的 PID 是正常失败，不该让脚本本身报错退出。
	if err := os.Remove(pidFile); err != nil && !os.IsNotExist(err) {
		fmt.Fprintln(os.Stderr, "清理 PID 文件失败:", err)
		return 1
	}
	fmt.Println("已清理 PID 文件")
	return 0
}

// locatePIDFile 从可执行文件位置向上找 go.mod 定位仓库根；找不到则退回
// 工作目录（为什么与 Python 原版不同，见文件头注释）。
func locatePIDFile() string {
	root := ""
	if exe, err := os.Executable(); err == nil {
		dir := filepath.Dir(exe)
		for {
			if fileExists(filepath.Join(dir, "go.mod")) {
				root = dir
				break
			}
			parent := filepath.Dir(dir)
			if parent == dir {
				break
			}
			dir = parent
		}
	}
	if root == "" {
		// exe 被拷出仓库时找不到 go.mod：退回"从仓库根运行"这一用法，
		// 而不是悄悄指向别处。
		if wd, err := os.Getwd(); err == nil {
			root = wd
		}
	}
	return filepath.Join(root, "bin", "gui.pid")
}

// canonicalPID 对应原版的 line.isdigit() + int(line)：只认纯 ASCII 数字，
// 并把前导零规整掉——Python 先转 int 再传给 taskkill，"007" 实际传的是 7。
// 超长数字串刻意不在 Go 里转 int：taskkill 收到的本来就是字符串，
// 交给它自己报"进程不存在"，行为与原版一致（原版 int 无位数上限）。
func canonicalPID(line string) (string, bool) {
	if line == "" {
		return "", false
	}
	for i := 0; i < len(line); i++ {
		if line[i] < '0' || line[i] > '9' {
			return "", false
		}
	}
	trimmed := strings.TrimLeft(line, "0")
	if trimmed == "" {
		trimmed = "0"
	}
	return trimmed, true
}

// kill 等价原版的 kill()：taskkill /PID n /F /T，stdout+stderr 合并打印。
// taskkill 自己的退出码不外传——杀一个已不存在的 PID 是正常失败。
func kill(pid string) {
	cmd := exec.Command("taskkill", "/PID", pid, "/F", "/T")
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	out, err := cmd.Output()
	var exitErr *exec.ExitError
	if err != nil && !errors.As(err, &exitErr) {
		// 只有 taskkill 本身起不来才走到这；原版此时抛 FileNotFoundError
		// 退出，保持一致按失败退出。
		fmt.Fprintln(os.Stderr, "taskkill 启动失败:", err)
		os.Exit(1)
	}
	// taskkill 在中文 Windows 上按 GBK 输出。Python 版先按 locale 解码
	// 再打印，管道场景下字节基本原样返回；Go 不引入 GBK 码表，直接
	// 原样回写这些字节：语义与退出码不受影响，终端按自身码页显示。
	msg := strings.TrimSpace(string(append(out, stderr.Bytes()...)))
	if msg == "" {
		msg = "(无输出)"
	}
	fmt.Printf("taskkill %s: %s\n", pid, msg)
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}

// pyRepr 近似模拟 Python 的 repr()，让"非数字内容"提示与原版输出对齐：
// 默认单引号包裹；含单引号且不含双引号时改用双引号（同 Python 的选择）；
// 反斜杠、引号与控制字符转义。只用于提示信息，不参与任何逻辑。
func pyRepr(s string) string {
	quote := byte('\'')
	if strings.ContainsRune(s, '\'') && !strings.ContainsRune(s, '"') {
		quote = '"'
	}
	var b strings.Builder
	b.WriteByte(quote)
	for _, r := range s {
		switch {
		case r == '\n':
			b.WriteString(`\n`)
		case r == '\r':
			b.WriteString(`\r`)
		case r == '\t':
			b.WriteString(`\t`)
		case r == '\\':
			b.WriteString(`\\`)
		case r == rune(quote):
			b.WriteByte('\\')
			b.WriteByte(quote)
		case r < 0x20 || r == 0x7f:
			fmt.Fprintf(&b, `\x%02x`, r)
		default:
			b.WriteRune(r)
		}
	}
	b.WriteByte(quote)
	return b.String()
}
