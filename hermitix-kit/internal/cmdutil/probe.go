package cmdutil

import (
	"context"
	"fmt"
	"strconv"
	"time"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/probe"
)

func newProbeCmd() *cobra.Command {
	probeCmd := &cobra.Command{
		Use:     "probe",
		Short:   "探针工具(联调排障)",
		GroupID: "common",
	}
	sse := &cobra.Command{
		Use:   "sse <url> <输出文件> [秒]",
		Short: "订阅 SSE 流把帧流式落盘(蓝本 load sse_probe)",
		Long: `SSE 流探针:对 url 发起 Accept: text/event-stream 的 GET,
把响应体流式写入输出文件(逐块直写磁盘,进程被杀也不丢已收到的帧)。
可选秒数 = 采集时长(到点正常结束);不给则采到服务端关流为止。
连不上/非 200 → 退出码 2;一个字节都没收到 → 退出码 1(没探到流算失败)。
对标:hermitix-load java 引擎 EngineServer 的 text/event-stream 实时流。`,
		Args: cobra.RangeArgs(2, 3),
		RunE: func(cmd *cobra.Command, args []string) error {
			url, out := args[0], args[1]
			ctx := context.Background()
			if len(args) == 3 {
				sec, err := strconv.Atoi(args[2])
				if err != nil || sec <= 0 {
					return envErr("采集时长 %q 必须是正整数秒", args[2])
				}
				var cancel context.CancelFunc
				ctx, cancel = context.WithTimeout(ctx, time.Duration(sec)*time.Second)
				defer cancel()
			}
			n, err := probe.SSE(ctx, url, out)
			if err != nil {
				return &exitCodeError{code: 2, err: err}
			}
			if n == 0 {
				return fmt.Errorf("未捕获到任何字节(0)——检查 URL 与服务端是否真的在推流")
			}
			fmt.Printf("SSE 探针完成:共 %d 字节 → %s\n", n, out)
			return nil
		},
	}
	probeCmd.AddCommand(sse)
	return probeCmd
}
