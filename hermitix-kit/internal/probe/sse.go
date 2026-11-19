// Package probe hx probe 的实现。当前只有 sse:订阅 SSE 流把帧流式落盘。
// 蓝本 hermitix-load tools/lib/sse_probe/main.py(P2 从 Python Go 化),
// 语义保持:Accept: text/event-stream;每读一块就落盘并 flush——
// 排障时进程被杀,已收到的帧也留在文件里;到截止时间或服务端关流即停。
package probe

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"os"
)

// SSE 把 url 的 event-stream 响应体流式写入 out 文件,返回写入字节数。
// ctx 到期/取消按「正常到点」处理(返回已写字节,不报错);服务端关流同理;
// 其余错误(连不上、非 200、读失败)返回错误。
func SSE(ctx context.Context, url, out string) (int64, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return 0, fmt.Errorf("构造请求失败:%w", err)
	}
	req.Header.Set("Accept", "text/event-stream")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return 0, fmt.Errorf("请求失败:%w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return 0, fmt.Errorf("HTTP %d(期望 200)", resp.StatusCode)
	}
	f, err := os.Create(out)
	if err != nil {
		return 0, fmt.Errorf("无法创建输出文件 %s:%w", out, err)
	}
	defer f.Close()

	var total int64
	buf := make([]byte, 4096)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			// os.File 的 Write 无用户态缓冲,每块直写磁盘——
			// 排障场景下进程被杀,已收到的帧也留在文件里(蓝本逐块写+flush 的语义)
			if _, werr := f.Write(buf[:n]); werr != nil {
				return total, fmt.Errorf("写入 %s 失败:%w", out, werr)
			}
			total += int64(n)
		}
		if rerr == io.EOF {
			return total, nil
		}
		if rerr != nil {
			if ctxErr := ctx.Err(); ctxErr != nil {
				return total, nil // 到点/取消:按正常结束
			}
			return total, fmt.Errorf("读取流失败:%w", rerr)
		}
	}
}
