package packaging

import (
	"archive/zip"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

// 打包必须成立的项：清单属性名 -> 期望值（大小写不敏感）。
var requiredManifest = map[string]string{"multi-release": "true"}

// staticPrefix jar 内静态资源前缀；staticSrc 源目录。
// jar 里的 static/** 必须都能在源目录找到（见 staleStaticIn）。
const staticPrefix = "static/"

// staticSrc src/main/resources/static
var staticSrc = filepath.Join(paths.SrcMainResource, "static")

// item 一项检查结果。results 是**唯一判据源**。
type item struct {
	name   string
	ok     bool
	detail string
}

// Run 入口。
func Run(_ []string) int {
	// **并发闸（L4）**：守卫要读 fat jar——与正在写的构建并发会读到半截 jar（假 FAIL）。
	releaseGate, err := proc.AcquireGate("packaging")
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	defer releaseGate()

	fmt.Printf("fat jar 打包守卫：%s\n", jarPath())

	var results []item
	emit := func(name string, ok bool, detail string) {
		results = append(results, item{name, ok, detail})
		mark := "PASS"
		if !ok {
			mark = "FAIL"
		}
		line := fmt.Sprintf("  %s  %s", mark, name)
		if detail != "" && !ok {
			line += "\n        " + detail
		}
		fmt.Println(line)
	}

	checkFatJar(emit)
	checkNoStaleStatic(emit)
	checkHosts(emit)

	// 统计与退出码同源（同一份 results）。
	// Python 版曾让 check_* 的返回值驱动 all_ok、emit 驱动统计，两条路径必然分歧
	// （实测注入一次后输出「2/2 通过」而 exit 1）。故这里只有一套判据。
	passed := 0
	for _, r := range results {
		if r.ok {
			passed++
		}
	}
	fmt.Printf("\n打包守卫：%d/%d 通过\n", passed, len(results))
	if passed == len(results) {
		return 0
	}
	return 1
}

func jarPath() string { return paths.FatJarPath() }

// checkFatJar 清单属性检查。
func checkFatJar(emit func(string, bool, string)) {
	if !fileExists(jarPath()) {
		// 必须 emit：早先 Python 这里是裸 return False，于是「jar 不存在」成了无声失败——
		// 明细里一行都没有、退出码却说失败（两套口径的分歧源）。
		emit("fat jar 存在", false,
			fmt.Sprintf("找不到 fat jar：%s（先 build package）", jarPath()))
		return
	}

	manifest, err := readManifest(jarPath())
	if err != nil {
		emit("fat jar 可打开", false, fmt.Sprintf("读 jar 失败: %v", err))
		return
	}

	entries := parseManifest(manifest)
	for key, want := range requiredManifest {
		got := strings.ToLower(entries[key])
		ok := got == want
		emit(fmt.Sprintf("清单声明 %s = %s", key, want), ok,
			fmt.Sprintf("清单缺 `%s: %s` —— 依赖的 META-INF/versions/ 覆盖层不会被 JVM 加载，"+
				"会静默回落旧实现", key, want))
	}
}

// checkNoStaleStatic jar 里不得含 src 下**已不存在**的静态文件。
//
// Maven 的 `resources:resources` 只复制、**不删除**——从 src 删掉的静态资源会残留在
// target/classes 并被 shade 打进 jar。修法是打包前跑 build clean，本守卫机械兜住回归。
func checkNoStaleStatic(emit func(string, bool, string)) {
	if !fileExists(jarPath()) {
		emit("fat jar 存在", false, fmt.Sprintf("找不到 fat jar：%s（先 build package）", jarPath()))
		return
	}

	stale := staleStaticIn(jarPath(), staticSrc)
	ok := len(stale) == 0
	detail := ""
	if !ok {
		detail = fmt.Sprintf("jar 内含 src 已删除的静态文件 %d 个（打包前未 clean）：%s",
			len(stale), strings.Join(truncate(stale, 8), ", "))
	}
	emit("fat jar 无已删静态资源残留（static/** 均存在于 src）", ok, detail)
}

// readManifest 从 jar 里读 MANIFEST.MF 原文。
func readManifest(jar string) (string, error) {
	zr, err := zip.OpenReader(jar)
	if err != nil {
		return "", err
	}
	defer zr.Close()

	for _, f := range zr.File {
		if f.Name != "META-INF/MANIFEST.MF" {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return "", err
		}
		buf := make([]byte, f.FileInfo().Size())
		_, _ = rc.Read(buf)
		_ = rc.Close()
		return string(buf), nil
	}
	return "", fmt.Errorf("jar 内无 META-INF/MANIFEST.MF")
}

// parseManifest 解析清单为「键(小写) -> 值」。
//
// **CRLF 是怎么被吃掉的**（反直觉点，2026-11-11 实测确认）：
// MANIFEST.MF 是 CRLF 结尾，按换行符切完后每行末尾留一个回车符。
// 靠 strings.TrimSpace 顺手去掉——它作用于键和值两侧，故不需要额外的
// TrimRight(CR)。
//
// 我起初以为"必须显式剥 CR"，还为此写了守卫。**实测证伪**：把那行注掉后，
// 值仍是干净的（TrimSpace 已吃掉）=> 那条守卫恒真，留着比删掉更糟
// （给人"这里有保护"的错觉，正是项目记忆里「路径被走到 != 动作被守住」的同类）。
// 故此处**不留冗余行**，由 TestManifest解析 钉住"CRLF 输入下键值都干净"
// 这个**结果**，而非钉住某一行代码。
func parseManifest(manifest string) map[string]string {
	entries := map[string]string{}
	for _, line := range strings.Split(manifest, "\n") {
		if i := strings.Index(line, ":"); i > 0 {
			// 只按**第一个**冒号切：值自身可能含冒号（URL 尤其常见）。
			entries[strings.ToLower(strings.TrimSpace(line[:i]))] = strings.TrimSpace(line[i+1:])
		}
	}
	return entries
}

// staleStaticIn 列出 jar 里 static/** 中、在 srcDir 下**找不到**的条目。
//
// 抽成纯函数同样是为了可测：判据（jar 有 / src 无）必须能被直接喂假 zip 验证，
// 否则只能靠"改一次源码再打一次 jar"来确认——那已是手工验证，不是测试。
func staleStaticIn(jar, srcDir string) []string {
	zr, err := zip.OpenReader(jar)
	if err != nil {
		return nil
	}
	defer zr.Close()

	var stale []string
	for _, f := range zr.File {
		if !strings.HasPrefix(f.Name, staticPrefix) || strings.HasSuffix(f.Name, "/") {
			continue
		}
		rel := f.Name[len(staticPrefix):]
		if !fileExists(filepath.Join(srcDir, filepath.FromSlash(rel))) {
			stale = append(stale, f.Name)
		}
	}
	return stale
}
