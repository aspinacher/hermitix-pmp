package e2esmoke

import (
	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/paths"
)

// fatJar 主产物路径。版本号不写死在调用处——由 paths 单一来源给。
func fatJar() string { return paths.FatJarPath() }

// javaBin 定位 java 可执行文件——收口到 internal/jdk（最新 ~/.jdks 优先 -> PATH）。
func javaBin() string { return jdk.JavaBin() }

// javaHome 供写进子进程 env 的 JAVA_HOME（与可执行文件同源）。取不到返回空串。
func javaHome() string { return jdk.Home() }
