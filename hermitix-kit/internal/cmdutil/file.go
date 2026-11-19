package cmdutil

import (
	"fmt"
	"strconv"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/fileops"
)

// fileOpErr hx file 的业务失败一律退出码 2(蓝本契约:成功 0,业务失败 2,找不到文件 2)。
func fileOpErr(err error) error {
	return &exitCodeError{code: 2, err: err}
}

func newFileCmd() *cobra.Command {
	cmd := &cobra.Command{
		Use:     "file",
		Short:   "文件操作:read/find/replace/append/copy/delete",
		GroupID: "common",
		Long: `文件操作单入口(蓝本 hermitix-seed hx-file)。
把日常源码操作封成子命令;「替换」是验证式的:必须命中、命中次数可断言,
否则退出码 2 且不落盘——「str.replace 静默失败」在机制上不可能发生。

  hx file read <文件> [起] [止]         打印带行号内容(1 起,闭区间;缺省全文)
  hx file find <文件> <子串>…           打印含任一子串的行(带行号)
  hx file replace <文件> <旧> <新> [期望次数]  字面替换;不命中/次数不符即失败
  hx file append <文件> <文本>          追加(文件不存在则创建)
  hx file copy <源> <目标>              复制(目标已存在覆盖)
  hx file delete <文件>                 删除单个普通文件(拒绝目录与通配符)

全部子命令:成功 0,业务失败 2。`,
	}
	read := &cobra.Command{
		Use:   "read <文件> [起] [止]",
		Short: "打印带行号的内容(1 起,闭区间;缺省全文)",
		Args:  cobra.RangeArgs(1, 3),
		RunE: func(cmd *cobra.Command, args []string) error {
			from, to := 1, 0
			if len(args) >= 2 {
				n, err := strconv.Atoi(args[1])
				if err != nil || n < 1 {
					return fileOpErr(fmt.Errorf("起行 %q 必须是正整数", args[1]))
				}
				from = n
			}
			if len(args) >= 3 {
				n, err := strconv.Atoi(args[2])
				if err != nil || n < 1 {
					return fileOpErr(fmt.Errorf("止行 %q 必须是正整数", args[2]))
				}
				to = n
			}
			lines, err := fileops.ReadRange(args[0], from, to)
			if err != nil {
				return fileOpErr(err)
			}
			for _, l := range lines {
				fmt.Printf("%d: %s\n", l.Num, l.Text)
			}
			return nil
		},
	}
	find := &cobra.Command{
		Use:   "find <文件> <子串>…",
		Short: "打印含任一子串的行(带行号;零命中即失败)",
		Args:  cobra.MinimumNArgs(2),
		RunE: func(cmd *cobra.Command, args []string) error {
			lines, err := fileops.Find(args[0], args[1:])
			if err != nil {
				return fileOpErr(err)
			}
			for _, l := range lines {
				fmt.Printf("%d: %s\n", l.Num, l.Text)
			}
			return nil
		},
	}
	replace := &cobra.Command{
		Use:   "replace <文件> <旧> <新> [期望次数]",
		Short: "验证式字面替换:不命中/次数不符即失败且不落盘",
		Args:  cobra.RangeArgs(3, 4),
		RunE: func(cmd *cobra.Command, args []string) error {
			var want *int
			if len(args) == 4 {
				n, err := strconv.Atoi(args[3])
				if err != nil || n < 1 {
					return fileOpErr(fmt.Errorf("期望次数 %q 必须是正整数", args[3]))
				}
				want = &n
			}
			n, err := fileops.Replace(args[0], args[1], args[2], want)
			if err != nil {
				return fileOpErr(err)
			}
			fmt.Printf("REPLACED %d in %s\n", n, args[0])
			return nil
		},
	}
	appendCmd := &cobra.Command{
		Use:   "append <文件> <文本>",
		Short: "追加文本(文件不存在则创建)",
		Args:  cobra.RangeArgs(2, 2),
		RunE: func(cmd *cobra.Command, args []string) error {
			if err := fileops.Append(args[0], args[1]); err != nil {
				return fileOpErr(err)
			}
			return nil
		},
	}
	copyCmd := &cobra.Command{
		Use:   "copy <源> <目标>",
		Short: "复制文件(目标目录自动创建,已存在覆盖)",
		Args:  cobra.RangeArgs(2, 2),
		RunE: func(cmd *cobra.Command, args []string) error {
			if err := fileops.Copy(args[0], args[1]); err != nil {
				return fileOpErr(err)
			}
			return nil
		},
	}
	deleteCmd := &cobra.Command{
		Use:   "delete <文件>",
		Short: "删除单个普通文件(拒绝目录与通配符)",
		Args:  cobra.RangeArgs(1, 1),
		RunE: func(cmd *cobra.Command, args []string) error {
			if err := fileops.Delete(args[0]); err != nil {
				return fileOpErr(err)
			}
			return nil
		},
	}
	cmd.AddCommand(read, find, replace, appendCmd, copyCmd, deleteCmd)
	return cmd
}
