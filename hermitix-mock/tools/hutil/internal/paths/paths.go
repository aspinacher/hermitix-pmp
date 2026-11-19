// Package paths 集中仓库路径常量（原 tools/utils/paths.py 的 Go 版）。
//
// 为什么单列一个包：迁移中 26 个工具都要用这些常量，且规则里明写
// 「项目根目录不随意新增文件」——路径一旦散落，改目录结构就得逐处翻。
package paths

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

// ---- 仓库根 ----
// Go 工具由 `go build` 产出后放到 .tmp/ 执行，**运行期 CWD 是仓库根**
// （与 Java 运行期 CWD 契约一致）。故这里用 os.Getwd 而不是相对源码位置推：
// 从别处起 exe 时，宁可选错并暴露，也别悄悄解析到 tools/ 下。
var (
	Root    = mustWd()
	ImplDir = filepath.Join(Root, "impl")
	JavaDir = Root // Maven 工程根 = 仓库根（2026-11-18 迁移）：pom/mvnw/.mvn/src/target

	GoDir        = filepath.Join(ImplDir, "go")
	RustDir      = filepath.Join(ImplDir, "rust")
	OpenrestyDir = filepath.Join(ImplDir, "openresty")
	TestdataDir  = filepath.Join(ImplDir, "testdata")

	SrcMainJava     = filepath.Join(JavaDir, "src", "main", "java")
	SrcMainResource = filepath.Join(JavaDir, "src", "main", "resources")
	SrcTestJava     = filepath.Join(JavaDir, "src", "test", "java")
	SrcTestResource = filepath.Join(JavaDir, "src", "test", "resources")

	TargetDir      = filepath.Join(JavaDir, "target")
	ClassesDir     = filepath.Join(TargetDir, "classes")
	TestClassesDir = filepath.Join(TargetDir, "test-classes")
	QuarkusAppDir  = filepath.Join(TargetDir, "quarkus-app")
	QuarkusRunJar  = filepath.Join(QuarkusAppDir, "quarkus-run.jar")

	ScriptsDir        = filepath.Join(Root, "scripts")
	HTTPServerScripts = filepath.Join(ScriptsDir, "httpServer")
	TCPServerScripts  = filepath.Join(ScriptsDir, "tcpServer")
	MQServerScripts   = filepath.Join(ScriptsDir, "mqServer")
	WARServerScripts  = filepath.Join(ScriptsDir, "warServer")
	JOBServerScripts  = filepath.Join(ScriptsDir, "jobServer")
	PROXYServerScript = filepath.Join(ScriptsDir, "proxyServer")

	WarsDir = filepath.Join(Root, "wars")
	LogsDir = filepath.Join(Root, "logs")
	DocsDir = filepath.Join(Root, "docs")
	TmpDir  = filepath.Join(Root, ".tmp")
)

// RUN_MODES 九种挡板模式，互斥启动（--mode= 必填，无默认值）。
// 这是**单一来源**：原 Python 侧有四处手写清单、加 proxyServer 时漏改过，
// 故此处集中，别处一律引用本切片。
var RUN_MODES = []string{"httpServer", "tcpServer", "mqServer", "warServer", "jobServer", "proxyServer", "kafkaServer", "mqttServer", "fileServer"}

// IsRunMode 判断是否为六种挡板模式之一。
func IsRunMode(mode string) bool {
	for _, m := range RUN_MODES {
		if m == mode {
			return true
		}
	}
	return false
}

// ConfigFile 模式对应的 application-<mode>.yaml（缺省回落到通用 application.yaml）。
func ConfigFile(mode string) string {
	if IsRunMode(mode) {
		return "application-" + mode + ".yaml"
	}
	return "application.yaml"
}

func mustWd() string {
	wd, err := os.Getwd()
	if err != nil {
		panic("无法取得当前工作目录（工具须在仓库根执行）: " + err.Error())
	}
	return wd
}

// Join 拼接仓库内路径（filepath.Join 的薄封装：调用点省一个 import，也让
// 「路径一律走 paths」这条约定有落脚点）。
func Join(elem ...string) string { return filepath.Join(elem...) }

// FatJarPath 主 fat jar 路径——jar 名从 pom 读（artifactId + version），**版本不写死**：
// 升版后写死的名字会让打包守卫/冒烟/dist/run 全部指向上一版的旧 jar
// （1.1.0 发布时实测踩过：packaging 守卫验的是 1.0.0 旧产物）。
// pom 读不到时回落 target 下最新的非 original jar，再不行给可读的占位名。
func FatJarPath() string {
	if name := jarNameFromPom(); name != "" {
		return filepath.Join(TargetDir, name)
	}
	if name := newestFatJarIn(TargetDir); name != "" {
		return filepath.Join(TargetDir, name)
	}
	return filepath.Join(TargetDir, "hermitix-mock.jar")
}

// jarNameFromPom 从 pom.xml（仓库根）读项目坐标拼 jar 名（与 cmd/dist 的
// artifactName/projectVersion 同一解析口径）。
func jarNameFromPom() string {
	pom, err := os.ReadFile(filepath.Join(JavaDir, "pom.xml"))
	if err != nil {
		return ""
	}
	text := string(pom)
	artifact := firstTag(text, "artifactId")
	version := firstTag(text, "version")
	if artifact == "" || version == "" {
		return ""
	}
	return artifact + "-" + version + ".jar"
}

// firstTag 取 pom 里第一个 <tag>值</tag>（dist 同款正则口径）。
func firstTag(text string, tag string) string {
	m := regexp.MustCompile(`(?m)^\s*<` + tag + `>([^<]+)</` + tag + `>`).FindStringSubmatch(text)
	if m == nil {
		return ""
	}
	return strings.TrimSpace(m[1])
}

// newestFatJarIn 目录兜底：取 target 下修改最新的非 original-*.jar。
func newestFatJarIn(dir string) string {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return ""
	}
	bestName, bestTime := "", time.Time{}
	for _, e := range entries {
		name := e.Name()
		if e.IsDir() || !strings.HasSuffix(name, ".jar") || strings.HasPrefix(name, "original-") {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		if info.ModTime().After(bestTime) {
			bestName, bestTime = name, info.ModTime()
		}
	}
	return bestName
}
