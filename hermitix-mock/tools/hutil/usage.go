package main

import "sort"

// sortedNames 子命令名排序（usage 输出稳定，不随 map 迭代序跳动——
// Go 的 map 遍历是随机的，直接 range 会让每次 help 顺序不同）。
func sortedNames() []string {
	names := make([]string, 0, len(subcommands))
	for n := range subcommands {
		names = append(names, n)
	}
	sort.Strings(names)
	return names
}
