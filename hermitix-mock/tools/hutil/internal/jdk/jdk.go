// Package jdk 本机 JDK 定位（**单一来源**：原先散在 mvn/e2esmoke/e2eext/restartcheck/
// checklang/dist 六处的 graalvm-ce-17.0.9 硬编码统一收口）。
//
// 选择顺序：
//  1. HERMITIX_JAVA_HOME 显式指定（最优先——用于「换运行时做对照实验」）；
//  2. ~/.jdks 下**不超过 MaxSupportedMajor 的最高版本**（上限随 Netty 演进：
//     2026-11-15 时 Netty 4.1.115 官方支持上限是 Java 21——JDK 22+ 用其 NIO 传输层
//     会出「连接 Established 但无 IO 事件」，实测 JDK 25 上 GroupInflightEndToEndTest
//     挂死、JDK 21 正常；2026-11-18 随 JDK25 统一改造升 Netty 4.2.21（IO 层重写、
//     适配新 JDK，见 docs/开发手册/adr/D6），上限同步放开到 25）；
//  3. JAVA_HOME；
//  4. 空串（调用方回落 PATH 的 java）。
//
// **为什么曾有上限**：Netty 4.1.115 发布于 2024-11，其后 JDK 22/23/24 的 NIO 内部变化
// 未被适配 ⇒ 运行时曾锁 21。Netty 4.2.21 起解除；若未来新 JDK 再出「IO 无事件」，
// 把此常量调回并在 ADR 记一笔。
package jdk

import (
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strconv"
	"strings"
)

// MaxSupportedMajor 运行时允许的最高 Java 主版本（见包注释：Netty 4.2.21 ⇒ 25）。
const MaxSupportedMajor = 25

// Home 返回本机 JDK home（含 bin/java 校验）；找不到返回空串。
func Home() string {
	if v := os.Getenv("HERMITIX_JAVA_HOME"); v != "" && hasJava(v) {
		return v
	}
	if h := newestInJdks(); h != "" {
		return h
	}
	if h := os.Getenv("JAVA_HOME"); h != "" && hasJava(h) {
		return h
	}
	return ""
}

// JavaBin 返回 java 可执行文件：Home() 命中用它的，否则 PATH，再否则裸 "java"。
func JavaBin() string {
	if h := Home(); h != "" {
		return filepath.Join(h, "bin", "java"+exe())
	}
	if p, err := exec.LookPath("java"); err == nil {
		return p
	}
	return "java"
}

// newestInJdks 取**候选目录**下不超过 MaxSupportedMajor 的最高版本 JDK。
//
// 候选目录：~/.jdks/*（IDE 装的）与 Program Files 下的常见发行版目录
// （Microsoft/jdk-*、Eclipse Adoptium/jdk-*、Java/jdk-*、Zulu/* 等）——
// 只看 ~/.jdks 会漏掉「装在 Program Files 的 MS JDK 21」。
func newestInJdks() string {
	type cand struct {
		path string
		name string
		ver  []int
	}
	var cands []cand
	consider := func(dir, name string) {
		if !hasJava(dir) {
			return
		}
		v, ok := parts(versionTail(name))
		if !ok || len(v) == 0 || v[0] > MaxSupportedMajor {
			return // 解析不出版本号或超出 Netty 支持上限 → 跳过
		}
		cands = append(cands, cand{dir, name, v})
	}

	// ~/.jdks/*
	if home, err := os.UserHomeDir(); err == nil {
		jdks := filepath.Join(home, ".jdks")
		if ents, err := os.ReadDir(jdks); err == nil {
			for _, e := range ents {
				if e.IsDir() {
					consider(filepath.Join(jdks, e.Name()), e.Name())
				}
			}
		}
	}

	// Program Files 下的常见发行版目录（每层是「发行版/jdk-<版本>」两级）
	if runtime.GOOS == "windows" {
		roots := []string{
			filepath.Join(os.Getenv("ProgramFiles"), "Microsoft"),
			filepath.Join(os.Getenv("ProgramFiles"), "Eclipse Adoptium"),
			filepath.Join(os.Getenv("ProgramFiles"), "Java"),
			filepath.Join(os.Getenv("ProgramFiles"), "Zulu"),
		}
		for _, root := range roots {
			if root == "" {
				continue
			}
			ents, err := os.ReadDir(root)
			if err != nil {
				continue
			}
			for _, e := range ents {
				if !e.IsDir() {
					continue
				}
				sub := filepath.Join(root, e.Name())
				// 形态一：root/<jdk目录> 本身就是 JDK（Program Files\Microsoft\jdk-21.0.x）
				consider(sub, e.Name())
				// 形态二：root/<发行版>/<jdk目录>（Program Files\Java\<发行版>\jdk-21）
				subs, err := os.ReadDir(sub)
				if err != nil {
					continue
				}
				for _, s := range subs {
					if s.IsDir() {
						consider(filepath.Join(sub, s.Name()), s.Name())
					}
				}
			}
		}
	}

	if len(cands) == 0 {
		return ""
	}
	sort.Slice(cands, func(i, j int) bool {
		d := compareVer(cands[i].ver, cands[j].ver)
		if d != 0 {
			return d > 0 // 版本号降序（取最高）
		}
		return cands[i].name > cands[j].name
	})
	return cands[0].path
}

func hasJava(dir string) bool {
	_, err := os.Stat(filepath.Join(dir, "bin", "java"+exe()))
	return err == nil
}

// versionTail 从目录名里取出**版本号**：找第一段「数字开头」的点分串。
//
// 目录名形态多样：graalvm-ce-25.0.2 / jdk-21.0.13.21-hotspot / openjdk-17 / jdk-21。
// 不能按最后一个 "-" 切（"...-hotspot" 会切出 "hotspot"），故扫所有 "-" 后的片段，
// 取第一个能解析成点分数字的。
func versionTail(name string) string {
	parts := strings.Split(name, "-")
	for _, p := range parts {
		// Temurin 目录名带构建号后缀（如 jdk-25.0.5+8）：'+' 不是合法点分字符，
		// 直接解析会失败 → 该 JDK 被静默跳过（实测：~/.jdks 的 JDK25 永远选不上，
		// 自动选级落到 Program Files 的 MS JDK21，mvn 编译 release 25 直接失败）。
		// 切掉 '+' 及其后内容再解析。
		if idx := strings.Index(p, "+"); idx >= 0 {
			p = p[:idx]
		}
		if _, ok := partsOfVersion(p); ok {
			return p
		}
	}
	return ""
}

// partsOfVersion 解析纯数字点分串（"21.0.13.21" ok；"hotspot" 否）。
func partsOfVersion(s string) ([]int, bool) {
	if s == "" {
		return nil, false
	}
	for i := 0; i < len(s); i++ {
		if (s[i] < '0' || s[i] > '9') && s[i] != '.' {
			return nil, false
		}
	}
	return parts(s)
}

// compareVer 点分数字逐段比较：>0 表示 a 新。
func compareVer(a, b []int) int {
	for i := 0; i < len(a) || i < len(b); i++ {
		var x, y int
		if i < len(a) {
			x = a[i]
		}
		if i < len(b) {
			y = b[i]
		}
		if x != y {
			return x - y
		}
	}
	return 0
}

// parts 解析点分数字；失败返回 ok=false。
func parts(s string) ([]int, bool) {
	if s == "" {
		return nil, false
	}
	seg := strings.Split(s, ".")
	out := make([]int, 0, len(seg))
	for _, p := range seg {
		n, err := strconv.Atoi(p)
		if err != nil || n < 0 {
			return nil, false
		}
		out = append(out, n)
	}
	return out, true
}

func exe() string {
	if runtime.GOOS == "windows" {
		return ".exe"
	}
	return ""
}
