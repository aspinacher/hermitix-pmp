package cmdutil

import (
	"encoding/json"
	"fmt"
	"os"
	"strings"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/central"
)

func newDepsCmd() *cobra.Command {
	var rows int
	var asJSON bool
	cmd := &cobra.Command{
		Use:     "deps <groupId>:<artifactId>...",
		Short:   "查 Maven 中央仓库依赖近期版本(带重试)",
		GroupID: "common",
		Long: `中央仓库版本查询(蓝本 hermitix-seed hx-deps,加重试)。
按坐标查近期版本(仓库发布时间序,展示新→旧);网络抖动/偶发 5xx 自动重试 3 次。
单个坐标失败不影响其余(结果里标「查询失败」);全部失败退出码 1。
示例:hx deps org.apache.groovy:groovy com.zaxxer:HikariCP`,
		Args: cobra.MinimumNArgs(1),
		RunE: func(cmd *cobra.Command, args []string) error {
			client := central.NewClient()
			type row struct {
				Group    string   `json:"group"`
				Artifact string   `json:"artifact"`
				Versions []string `json:"versions"`
				Error    string   `json:"error,omitempty"`
			}
			var out []row
			failed := 0
			if !asJSON {
				fmt.Printf("%-52s %s\n", "依赖", "最新版本(新 → 旧)")
				fmt.Println(strings.Repeat("-", 100))
			}
			for _, a := range args {
				g, art, perr := central.ParseGav(a)
				if perr != nil {
					return envErr("%v", perr) // 坐标写错是使用问题 → 退出码 2
				}
				r := row{Group: g, Artifact: art}
				vers, qerr := client.LatestVersions(g, art, rows)
				if qerr != nil {
					failed++
					r.Error = qerr.Error()
				} else {
					r.Versions = vers
				}
				out = append(out, r)
				if asJSON {
					continue
				}
				fmt.Printf("%s:%s\n", g, art)
				if qerr != nil {
					fmt.Printf("    [查询失败:%s]\n", qerr)
					continue
				}
				if len(vers) == 0 {
					fmt.Println("    [中央仓库无此坐标或无版本]")
					continue
				}
				fmt.Println("    版本(新→旧): " + strings.Join(central.Reverse(vers), ", "))
				fmt.Println("    仓库: " + central.CentralDir(g, art))
			}
			if asJSON {
				enc := json.NewEncoder(os.Stdout)
				enc.SetEscapeHTML(false)
				enc.SetIndent("", "  ")
				if err := enc.Encode(out); err != nil {
					return err
				}
			}
			if failed == len(args) {
				return fmt.Errorf("全部 %d 个坐标查询失败(网络/代理?)——已重试仍失败", failed)
			}
			return nil
		},
	}
	cmd.Flags().IntVar(&rows, "rows", 6, "每个坐标返回的版本条数")
	cmd.Flags().BoolVar(&asJSON, "json", false, "以 JSON 输出")
	return cmd
}
