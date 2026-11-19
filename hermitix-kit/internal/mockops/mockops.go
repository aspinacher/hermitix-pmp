// Package mockops hermitix-mock 域命令引擎(蓝本:hermitix-mock tools/hutil,只读参考)。
//
// 高频动作(run/build/test/e2e-smoke)在 kit 已有内核上原生实现——这正是
// 「hutil 与 hx 内核重叠的部分」,迁移后不再两处维护:
//
//	JDK25/Maven 定位与退出码透传 → internal/exec(hutil 的 jdk/mvn 包退役)
//	内存守护                     → internal/memguard + Job 护栏(internal/proc)
//	进程收尾/并发闸               → internal/proc(两级 terminate→kill、LockFileEx 闸)
//	仓库路径/项目常量             → config/projects.yml(mock 根来自注册表,
//	  runModes/metricsPort 走 params 段;不再像 hutil 那样散落硬编码)
//
// 低频动作(docs/packaging/cov/dist/check-all 等)按 projects.yml 的 actions 表
// 配置化透传(exec 直调 hutil),不强行重写——迁移优先级与底账见 config/tools.yml。
//
// 语义对齐纪律:四个高频动作的行为与蓝本 hutil 逐条对齐(含退出码三分:
// 0 成功 / 1 失败 / 2 参数错),e2e-smoke 的 40 项成功路径基线与 hutil 完全一致。
package mockops

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"time"

	"hermitix-kit/internal/config"
	"hermitix-kit/internal/exec"
)

// Env mock 域运行环境的已解析快照:一条命令要用的路径与常量一次取齐。
type Env struct {
	KitRoot     string   // hermitix-kit 根(日志/闸落它的 .tmp/)
	Root        string   // mock 仓库根(hutil 蓝本 paths.Root 的等价物)
	JavaBin     string   // JDK25 的 java(kit exec 内核定位)
	JavaHome    string   // 同源的 JAVA_HOME
	FatJar      string   // 主产物 jar(从 pom 解析,版本不写死)
	Modes       []string // 合法挡板模式(params.runModes,缺省 = 蓝本九模式)
	MetricsPort int      // 监控端口(params.metricsPort,缺省 19999)
}

// defaultModes 蓝本 hutil internal/paths.RUN_MODES 的同源清单(九模式;hutil 是它自己的
// 单一来源,kit 侧单一来源在此——两处清单的收敛由 tools.yml 底账跟踪)。
var defaultModes = []string{"httpServer", "tcpServer", "mqServer", "warServer", "jobServer", "proxyServer", "kafkaServer", "mqttServer", "fileServer"}

// defaultMetricsPort 蓝本 hutil run 的 metricsPort:application.yaml 的
// hermitix.metrics.port 是字面量,故可作常量;可在 params.metricsPort 覆盖。
const defaultMetricsPort = 19999

// findJdk25 可注入(单测不依赖本机装没装 JDK25)。
var findJdk25 = exec.FindJdk25

// Resolve 从项目注册表解析 mock 域环境(含 JDK25 定位;run/build/test/e2e-smoke 用)。
func Resolve(kitRoot string, proj *config.Project) (*Env, error) {
	e, err := ResolveLite(kitRoot, proj)
	if err != nil {
		return nil, err
	}
	jdk, err := findJdk25()
	if err != nil {
		return nil, err
	}
	e.JavaBin = filepath.Join(jdk, "bin", exec.ExeName("java"))
	e.JavaHome = jdk
	return e, nil
}

// ResolveLite 只解析路径与常量,不定位 JDK——低频透传动作用不到 JDK,不必强求环境。
func ResolveLite(kitRoot string, proj *config.Project) (*Env, error) {
	root := filepath.Join(kitRoot, filepath.FromSlash(proj.Path))
	if fi, err := os.Stat(root); err != nil || !fi.IsDir() {
		return nil, fmt.Errorf("项目 %s 的目录不存在:%s(检查 config/projects.yml 的 path)", proj.Name, filepath.ToSlash(root))
	}
	modes := defaultModes
	if list, ok := proj.ParamList("runModes"); ok && len(list) > 0 {
		modes = list
	}
	port := defaultMetricsPort
	if s, ok := proj.ParamStr("metricsPort"); ok {
		n, err := strconv.Atoi(s)
		if err != nil || n <= 0 || n > 65535 {
			return nil, fmt.Errorf("params.metricsPort=%q 不是 1..65535 的整数", s)
		}
		port = n
	}
	return &Env{
		KitRoot:     kitRoot,
		Root:        root,
		FatJar:      fatJarPath(root),
		Modes:       modes,
		MetricsPort: port,
	}, nil
}

// IsMode 是否合法挡板模式。
func (e *Env) IsMode(m string) bool {
	for _, mode := range e.Modes {
		if mode == m {
			return true
		}
	}
	return false
}

// fatJarPath 主产物路径——jar 名从 pom 读(artifactId + version),版本不写死:
// 升版后写死的名字会让打包守卫/冒烟/dist/run 全部指向上一版的旧 jar
// (蓝本 1.1.0 发布时实测踩过)。pom 读不到时回落 target 下最新的非 original jar,
// 再不行给可读的占位名。
func fatJarPath(root string) string {
	targetDir := filepath.Join(root, "target")
	if name := jarNameFromPom(filepath.Join(root, "pom.xml")); name != "" {
		return filepath.Join(targetDir, name)
	}
	if name := newestFatJarIn(targetDir); name != "" {
		return filepath.Join(targetDir, name)
	}
	return filepath.Join(targetDir, "hermitix-mock.jar")
}

// jarNameFromPom 从 pom.xml 读项目坐标拼 jar 名(与蓝本 paths.FatJarPath 同一解析口径)。
func jarNameFromPom(pomPath string) string {
	pom, err := os.ReadFile(pomPath)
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

// firstTag 取 pom 里第一个 <tag>值</tag>(蓝本 dist 同款正则口径)。
func firstTag(text string, tag string) string {
	re := regexp.MustCompile("(?m)^\\s*<" + tag + ">([^<]+)</" + tag + ">")
	m := re.FindStringSubmatch(text)
	if m == nil {
		return ""
	}
	return strings.TrimSpace(m[1])
}

// newestFatJarIn 目录兜底:取 target 下修改最新的非 original-*.jar。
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

// javaArgs 组装 java 命令行。
// -D 必须在 -jar 之前:JVM 只认启动参数期间的 -D,放在 -jar 之后会被当成应用的
// main 参数、静默忽略(蓝本 restart_check 实测栽过)。
func (e *Env) javaArgs(mode string, extra []string, jvmArgs ...string) []string {
	args := []string{"-Dhermitix.log.mode=" + mode} // logback [MODE] 列
	args = append(args, jvmArgs...)
	args = append(args, "-jar", e.FatJar, "--mode="+mode)
	return append(args, extra...)
}

// childEnv 子进程环境:JAVA_HOME + JDK bin 前置(kit exec 内核)+ HERMITIX_MODE
// (main() 前的早期日志也能带标识)。JDK18+ 默认字符集即 UTF-8,不另加编码开关
// ——与蓝本 e2e 基线保持同款(40/40 基线在该环境实测)。
func (e *Env) childEnv(mode string) []string {
	env := exec.ChildEnv(e.JavaHome)
	return append(env, "HERMITIX_MODE="+mode)
}

// tmpDir mock 仓库自己的 .tmp/(蓝本约定:e2e 日志落它,gitignore)。
func (e *Env) tmpDir() string { return filepath.Join(e.Root, ".tmp") }

// e2eLogPath 各模式冒烟日志(固定名、覆盖式——蓝本的 .tmp 约定)。
func (e *Env) e2eLogPath(mode string) string {
	return filepath.Join(e.tmpDir(), "e2e-"+mode+".log")
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

func exeSuffix() string {
	if runtime.GOOS == "windows" {
		return ".exe"
	}
	return ""
}
