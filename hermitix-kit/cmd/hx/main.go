// hx 公共辅助工具箱入口。
// main 保持最薄:UTF-8 强制、命令装配与退出码约定都在 cmdutil.Execute 里。
package main

import (
	"os"

	"hermitix-kit/internal/cmdutil"
)

func main() {
	os.Exit(cmdutil.Execute())
}
