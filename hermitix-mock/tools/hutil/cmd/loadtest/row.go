package loadtest

import "fmt"

// errHelp 用于区分"用户要看帮助"（exit 0）与"参数错"（exit 2）。
//
// 刻意不用哨兵值比较（err == errHelp）之外的手段：argparse 的 -h 是 exit 0，
// 参数错误是 2，混在一起会让"想看用法的人"拿到一个报错退出码。
var errHelp = fmt.Errorf("help requested")

// row 一个并发级的测量结果（含服务端视角）。
//
// 提成包级类型：多级扫描要收集、单级要复用，匿名结构体两边对不齐
// （我在迁移时正好撞上这个编译错误）。
type row struct {
	c         int
	s         summary
	s4xx      int
	s5xx      int
	serverTPS float64
	hasServer bool
}
