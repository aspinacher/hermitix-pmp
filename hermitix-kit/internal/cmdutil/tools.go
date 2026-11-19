package cmdutil

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/config"
)

func newToolsCmd() *cobra.Command {
	cmd := &cobra.Command{
		Use:     "tools",
		Short:   "辅助工具注册表(P2 迁移的底账)",
		GroupID: "common",
		Long: `辅助工具注册表:四项目现有辅助工具的底账。
数据源 config/tools.yml(2026-11-18 起为真实数据,取代 P1 内置占位);
P2 把各项目工具实际迁入 hx 时,以本表为工作清单;
明细(路径/被谁调用/迁移性)见 docs/工具盘点-2026-11-18.md。`,
		Args: cobra.NoArgs,
	}
	var asJSON bool
	list := &cobra.Command{
		Use:   "list",
		Short: "列出注册表条目",
		Args:  cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			kitRoot, _, err := loadKitRegistry()
			if err != nil {
				return err
			}
			data, err := os.ReadFile(filepath.Join(kitRoot, "config", "tools.yml"))
			if err != nil {
				return &exitCodeError{code: 2, err: fmt.Errorf("读不到工具注册表 config/tools.yml:%w", err)}
			}
			entries, err := config.ParseTools(string(data))
			if err != nil {
				return &exitCodeError{code: 2, err: fmt.Errorf("config/tools.yml:%w", err)}
			}
			if asJSON {
				enc := json.NewEncoder(os.Stdout)
				enc.SetEscapeHTML(false)
				enc.SetIndent("", "  ")
				return enc.Encode(entries)
			}
			printToolsTable(entries)
			fmt.Printf("共 %d 条(数据源 config/tools.yml;明细见 docs/工具盘点-2026-11-18.md)\n", len(entries))
			return nil
		},
	}
	list.Flags().BoolVar(&asJSON, "json", false, "以 JSON 输出")
	cmd.AddCommand(list)
	return cmd
}

func printToolsTable(entries []config.ToolEntry) {
	const nameW, srcW, statusW = 24, 26, 34
	fmt.Println(padCell("工具", nameW) + padCell("来源", srcW) + padCell("状态", statusW) + "功能")
	fmt.Println(strings.Repeat("-", 110))
	for _, e := range entries {
		fmt.Println(padCell(e.Name, nameW) + padCell(e.Source, srcW) + padCell(e.Status, statusW) + e.Purpose)
	}
}
