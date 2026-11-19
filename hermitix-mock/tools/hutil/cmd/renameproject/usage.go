package renameproject

import "fmt"

func usage() {
	fmt.Println("用法: hutil rename <新项目名> [--pkg 包根] [--old 旧短形] [--dry-run|--apply] [--report]")
	fmt.Println("")
	fmt.Println("全量重命名：内容替换 + 文件/目录改名（含 zip 内嵌脚本的 import）。")
	fmt.Println("")
	fmt.Println("参数:")
	fmt.Println("  <新项目名>    如 hermitix-mock（Maven 工件与 jar 用全称）")
	fmt.Println("  --pkg          Java 包根，默认 com.bb_docs.<名字去连字符>")
	fmt.Println("  --old          旧短形，默认从 pom.xml（仓库根）读")
	fmt.Println("")
	fmt.Println("选项:")
	fmt.Println("      --dry-run   只报告，不写盘（**默认**）")
	fmt.Println("      --apply     真改（写盘）")
	fmt.Println("      --report    列出每个文件的命中数与全部改名对")
	fmt.Println("")
	fmt.Println("派生规则（唯一出处：cmd/renameproject/names.go）：")
	fmt.Println("  包名/类前缀/配置前缀/环境变量取包根末段；工件名与 jar 取项目全称。")
	fmt.Println("")
	fmt.Println("为什么默认 --dry-run：这是本仓库最有破坏性的工具，误跑一次的代价是")
	fmt.Println("整个工作区被批量替换；多敲一个 --dry-run 只是多跑一次。")
}
