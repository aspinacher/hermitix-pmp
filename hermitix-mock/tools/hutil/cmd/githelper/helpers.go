package githelper

import (
	"fmt"
)

func usage() {
	fmt.Println("用法: hutil git <子命令> [参数...]")
	fmt.Println()
	fmt.Println("子命令:")
	fmt.Println("  status [-s]          工作区状态（-s/--short 单行）")
	fmt.Println("  log [-n N]           最近 N 条提交（缺省 5）")
	fmt.Println("  diff [参数...]        差异")
	fmt.Println("  add <路径...>         按路径精确暂存（**不要 -A**）")
	fmt.Println("  commit -m|-F ...      提交（中文信息务必 -F <文件>）")
	fmt.Println("  push [remote] [br]    推送（先探活）")
	fmt.Println("  probe [remote]        探远程可达性")
	fmt.Println("  push-all [remote]     推 main + 全部 tag")
	fmt.Println("  pull                 拉取")
	fmt.Println("  remote [-v]          远程列表")
	fmt.Println("  run <git 参数...>     逃生舱：其余 git 子命令原样透传")
	fmt.Println()
	fmt.Println(chineseHint)
}
