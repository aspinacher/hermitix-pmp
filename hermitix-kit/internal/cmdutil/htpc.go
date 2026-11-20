package cmdutil

import (
	"fmt"
	"os"
	stdexec "os/exec"
	"path/filepath"

	"github.com/spf13/cobra"
)

// newHtpcCmd 装配 htpc 域命令组(hermitix-htpc,蓝本 scripts/gate3.sh)。
func newHtpcCmd() *cobra.Command {
	cmd := &cobra.Command{
		Use:     "htpc",
		Short:   "htpc 域命令(hermitix-htpc)",
		GroupID: "htpc",
	}
	cmd.AddCommand(newHtpcGate3Cmd())
	return cmd
}

// newHtpcGate3Cmd 门3 全套核验:16 插件关键端点批量真跑(蓝本 htpc scripts/gate3.sh)。
func newHtpcGate3Cmd() *cobra.Command {
	var (
		base string
		user string
		pass string
	)
	cmd := &cobra.Command{
		Use:   "gate3",
		Short: "门3 全套核验:16 插件关键端点批量真跑(33 项 PASS/FAIL)",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			cwd, _ := os.Getwd()
			script := filepath.Join(cwd, "scripts", "gate3.sh")
			if _, err := os.Stat(script); err != nil {
				// 兜底:kit 目录树上找 htpc 仓
				exe, _ := os.Executable()
				alt := filepath.Join(filepath.Dir(exe), "..", "..", "hermitix-htpc", "hermitix-htpc-server", "scripts", "gate3.sh")
				if _, err2 := os.Stat(alt); err2 == nil {
					script, _ = filepath.Abs(alt)
				} else {
					return envErr("找不到 scripts/gate3.sh(请在 hermitix-htpc-server 目录运行)")
				}
			}
			bash, err := stdexec.LookPath("bash")
			if err != nil {
				return envErr("需要 bash(MSYS/Git Bash)")
			}
			c := stdexec.Command(bash, script)
			c.Dir = filepath.Dir(script)
			c.Env = append(os.Environ(),
				"BASE="+base,
				"GATE3_USER="+user,
				"GATE3_PASS="+pass,
			)
			c.Stdout = os.Stdout
			c.Stderr = os.Stderr
			fmt.Println("hx htpc gate3: 门3 全套核验开始")
			if err := c.Run(); err != nil {
				return &exitCodeError{code: 1, err: fmt.Errorf("gate3 存在 FAIL 项")}
			}
			fmt.Println("hx htpc gate3: 全部通过")
			return nil
		},
	}
	cmd.Flags().StringVar(&base, "base", "http://127.0.0.1:18080", "后端地址")
	cmd.Flags().StringVar(&user, "user", "musictest", "核验账号(需 admin 角色)")
	cmd.Flags().StringVar(&pass, "pass", "Music#2026pass", "核验账号密码")
	return cmd
}

var _ = stdexec.Command // 保持 stdexec 引用
var _ = filepath.Join
var _ = fmt.Sprintf
var _ = os.Stdout
