// Command dist 是 `hutil dist` 子命令：打**自包含便携安装包**（离线部署）。
//
// 产物：一个 ZIP，解压即用——app/（jar+配置+脚本+war 包+日志目录）、bin/（启停脚本）、
// jre/（jlink 精简运行时，失败则省略并如实提示）、README.txt。
// 关键契约：**运行期 CWD = app/**（scripts/<mode>、wars、application-*.yaml 都按 CWD 相对
// 解析——启停脚本必须先切目录，否则挡板找不到脚本）。离线红线：全程不下载任何东西。
package dist

import (
	"archive/zip"
	"fmt"
	"io"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"

	"hermitix/hutil/internal/jdk"
	"hermitix/hutil/internal/mvn"
	"hermitix/hutil/internal/paths"
	"hermitix/hutil/internal/proc"
)

// artifactName 与 version 从 pom.xml（仓库根）读（**不硬编码**：项目改名/升版时
// 手工同步这里是重命名工具的经典漏点——包内 jar 名与实际产物对不上，安装包直接起不来）。
// 读不到时回落到 hermitix-mock / 1.0.0。
func artifactName() string {
	raw, err := os.ReadFile(filepath.Join(paths.JavaDir, "pom.xml"))
	if err != nil {
		return "hermitix-mock"
	}
	text := string(raw)
	if m := regexp.MustCompile(`(?m)^\s*<artifactId>([^<]+)</artifactId>`).FindStringSubmatch(text); m != nil {
		if v := strings.TrimSpace(m[1]); v != "" {
			return v
		}
	}
	return "hermitix-mock"
}

// projectVersion 从 pom 读版本（读不到回落 1.0.0）。
func projectVersion() string {
	raw, err := os.ReadFile(filepath.Join(paths.JavaDir, "pom.xml"))
	if err != nil {
		return "1.0.0"
	}
	if m := regexp.MustCompile(`(?m)^\s*<version>([^<]+)</version>`).FindStringSubmatch(string(raw)); m != nil {
		if v := strings.TrimSpace(m[1]); v != "" {
			return v
		}
	}
	return "1.0.0"
}

// Run 入口：args 已去掉子命令名。退出码：0 成功 / 1 失败 / 2 参数错。
func Run(args []string) int {
	doBuild, withJRE := true, true
	for _, arg := range args {
		switch arg {
		case "--no-build":
			doBuild = false
		case "--no-jre":
			withJRE = false
		case "-h", "--help":
			usage()
			return 0
		default:
			fmt.Printf("未知参数: %s\n\n", arg)
			usage()
			return 2
		}
	}

	fmt.Println("=== Hermitix Dist（安装包） ===")
	fmt.Printf("Project: %s\nPlatform: %s\n\n", paths.Root, runtime.GOOS)

	// **并发闸（L4）**：dist = clean+package+jlink+zip 的全家桶，与任何构建并发必撞。
	releaseGate, err := proc.AcquireGate("dist")
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	defer releaseGate()

	if doBuild {
		fmt.Println("[1/4] Maven 打包（clean + package -DskipTests）……")
		r := mvn.New()
		if !r.Clean() {
			fmt.Println("[dist] Maven clean 失败")
			return 1
		}
		if !r.Package(nil) {
			fmt.Println("[dist] Maven package 失败")
			return 1
		}
	} else {
		fmt.Println("[1/4] 跳过构建（--no-build），复用既有 fat jar")
	}
	if _, err := os.Stat(paths.FatJarPath()); err != nil {
		fmt.Printf("[dist] 找不到 fat jar: %s（先 build package，或去掉 --no-build）\n", paths.FatJarPath())
		return 1
	}

	artifact, version := artifactName(), projectVersion()
	stage := filepath.Join(paths.TmpDir, "dist", artifact+"-"+version)
	fmt.Printf("[2/4] 组装 %s ……\n", stage)
	if err := os.RemoveAll(stage); err != nil {
		fmt.Println("[dist] 清理旧 staging 失败:", err)
		return 1
	}
	if err := assemble(stage, withJRE); err != nil {
		fmt.Println("[dist] 组装失败:", err)
		return 1
	}

	zpath := filepath.Join(paths.TmpDir, "dist", artifact+"-"+version+"-"+runtime.GOOS+".zip")
	fmt.Printf("[3/4] 压缩 %s ……\n", zpath)
	if err := zipDir(stage, zpath); err != nil {
		fmt.Println("[dist] 压缩失败:", err)
		return 1
	}

	fmt.Println("[4/4] 完成。")
	fmt.Printf("  安装包: %s\n", zpath)
	fmt.Printf("  解压目录（可直接用）: %s\n", stage)
	fmt.Println("  启动: bin/start.bat|sh <mode>   停止: bin/stop.bat|sh")
	return 0
}

// assemble 拼 staging 目录。
func assemble(stage string, withJRE bool) error {
	app, bin := filepath.Join(stage, "app"), filepath.Join(stage, "bin")
	for _, d := range []string{app, bin, filepath.Join(app, "logs"), filepath.Join(app, "lib")} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			return err
		}
	}
	if err := copyFile(paths.FatJarPath(), filepath.Join(app, filepath.Base(paths.FatJarPath()))); err != nil {
		return err
	}
	ents, err := os.ReadDir(paths.Root)
	if err != nil {
		return err
	}
	for _, entry := range ents {
		n := entry.Name()
		if entry.IsDir() || !strings.HasPrefix(n, "application") || !strings.HasSuffix(n, ".yaml") {
			continue
		}
		if err := copyFile(filepath.Join(paths.Root, n), filepath.Join(app, n)); err != nil {
			return err
		}
	}
	// 脚本树与 war 包（剔除运行期产物：.unpacked/ 与 *.log）
	if err := copyTree(paths.ScriptsDir, filepath.Join(app, "scripts"), skipRuntime); err != nil {
		return err
	}
	if info, err := os.Stat(paths.WarsDir); err == nil && info.IsDir() {
		if err := copyTree(paths.WarsDir, filepath.Join(app, "wars"), skipRuntime); err != nil {
			return err
		}
	}
	// 启停脚本（.bat 转 CRLF 且只用 ASCII——cmd 按 ANSI 误解 UTF-8 中文）
	for name, content := range binScripts(filepath.Base(paths.FatJarPath())) {
		if strings.HasSuffix(name, ".bat") {
			content = strings.ReplaceAll(content, "\n", "\r\n")
		}
		if err := os.WriteFile(filepath.Join(bin, name), []byte(content), 0o755); err != nil {
			return err
		}
	}
	// README（UTF-8 BOM：记事本按 UTF-8 解，中文不乱码）
	if err := os.WriteFile(filepath.Join(stage, "README.txt"), []byte("\ufeff"+readme()), 0o644); err != nil {
		return err
	}
	if withJRE {
		if err := buildJRE(filepath.Join(stage, "jre")); err != nil {
			// 诚实降级：jlink 失败不拦打包；包内无 jre/ 时启停脚本回落系统 java
			fmt.Println("[dist] jlink 精简运行时失败（包内将不含 jre/，启动回落系统 java）:", err)
		}
	}
	return nil
}

// skipRuntime 复制剔除规则：运行期解压目录与日志不进包。
func skipRuntime(name string, isDir bool) bool {
	if isDir && name == ".unpacked" {
		return true
	}
	return !isDir && strings.HasSuffix(name, ".log")
}

// buildJRE 用本机 JDK 的 jlink 出精简运行时（模块集：Netty 要 jdk.unsupported 与
// jdk.crypto.ec；JDBC（tools.db/HikariCP）要 java.sql；POI 字体度量要 java.desktop）。
func buildJRE(out string) error {
	jdk := findJDK()
	if jdk == "" {
		return fmt.Errorf("找不到可用 JDK（检查 HERMITIX_JAVA_HOME / JAVA_HOME / ~/.jdks）")
	}
	jlink := filepath.Join(jdk, "bin", "jlink"+exe())
	if _, err := os.Stat(jlink); err != nil {
		return fmt.Errorf("该 JDK 无 jlink: %s", jlink)
	}
	middlewares := strings.Join([]string{
		"java.base", "java.sql", "java.naming", "java.management", "java.xml",
		"java.logging", "java.instrument", "java.desktop", "java.net.http", "jdk.unsupported", // java.net.http：脚本工具库 HttpOut
		"jdk.crypto.ec", "jdk.crypto.cryptoki", "jdk.zipfs", "jdk.localedata", // --include-locales 要求本模块在场
	}, ",")
	cmd := exec.Command(jlink, "--add-modules", middlewares, "--output", out,
		"--no-header-files", "--no-man-pages", "--strip-debug", "--compress=2",
		"--include-locales=zh,en")
	outBytes, err := cmd.CombinedOutput()
	if len(outBytes) > 0 {
		fmt.Print(string(outBytes))
	}
	if err != nil {
		_ = os.RemoveAll(out)
		return err
	}
	fmt.Println("[dist] jlink 精简运行时完成 -> jre/")
	return nil
}

// findJDK 找本机 JDK——收口到 internal/jdk（**必须与构建用的 JDK 同版本**）。
//
// 踩过的坑：这里曾硬编码 graalvm-ce-17.0.9，于是包内 jre 是 Java 17（class v61），
// 而 jar 是 release 21（class v65）⇒ 起进程即 UnsupportedClassVersionError。
// jlink 必须用**能跑该 jar 的** JDK，否则装出来的包自带运行时与产物不匹配。
func findJDK() string {
	return jdk.Home()
}

// binScripts 启停脚本内容。**CWD 契约：先切 app/ 再起进程**；自带 jre 优先。
//
// jarFile 参数化（**不写死 jar 名**）：项目改名或升版后，脚本里写死的 jar 名会与
// 实际产物对不上⇒安装包「解压即用」直接失效。改名字/版本只改 pom，这里自动跟上。
func binScripts(jarFile string) map[string]string {
	startBat := `@echo off
rem Hermitix stub server launcher (CWD must be app/)
setlocal
set "DIR=%~dp0.."
cd /d "%DIR%\app" || exit /b 1
set "JAVA=java"
if exist "%DIR%\jre\bin\java.exe" set "JAVA=%DIR%\jre\bin\java.exe"
if "%~1"=="" (
  echo Usage: start.bat ^<mode^>
  echo modes: httpServer tcpServer mqServer warServer jobServer proxyServer kafkaServer mqttServer fileServer
  exit /b 2
)
echo [%JAVA%] starting %1 ... (metrics port 19999)
"%JAVA%" -jar {{JAR}} --mode=%~1`
	stopBat := `@echo off
rem Stop Hermitix by metrics port 19999 (stub is single-instance)
for /f "tokens=5" %%p in ('netstat -ano ^| findstr /R /C:":19999 .*LISTENING"') do taskkill /PID %%p /F`
	startSh := `#!/usr/bin/env sh
# Hermitix stub server launcher (CWD must be app/)
DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$DIR/app" || exit 1
if [ -x "$DIR/jre/bin/java" ]; then JAVA="$DIR/jre/bin/java"; else JAVA=java; fi
if [ $# -lt 1 ]; then
  echo "Usage: start.sh <mode>"
  echo "modes: httpServer tcpServer mqServer warServer jobServer proxyServer kafkaServer mqttServer fileServer"
  exit 2
fi
echo "[$JAVA] starting $1 ... (metrics port 19999)"
exec "$JAVA" -jar {{JAR}} --mode="$1"`
	stopSh := `#!/usr/bin/env sh
# Stop Hermitix by metrics port 19999
if command -v lsof >/dev/null 2>&1; then
  PIDS=$(lsof -ti :19999)
elif command -v fuser >/dev/null 2>&1; then
  PIDS=$(fuser 19999/tcp 2>/dev/null)
else
  echo "need lsof or fuser to find the process"; exit 1
fi
[ -z "$PIDS" ] && { echo "no process on 19999"; exit 0; }
kill $PIDS`
	// 占位符替换：jar 名在生成时才注入（raw string 里不能直接插变量）
	fill := func(s string) string { return strings.ReplaceAll(s, "{{JAR}}", jarFile) }
	return map[string]string{
		"start.bat": fill(startBat), "stop.bat": stopBat,
		"start.sh": fill(startSh), "stop.sh": stopSh,
	}
}

func readme() string {
	return `Hermitix 银行挡板平台 · 便携安装包 v1.0.0
=================================================

解压即用。目录：app/（程序+配置+脚本+war 包）、bin/（启停脚本）、
jre/（自带精简运行时；若缺失则需本机装有 JDK 25+ 并在 PATH）。

启动（九模式互斥，--mode 必填）：
  Windows:  bin\start.bat httpServer
  Linux:    bin/start.sh httpServer
模式：httpServer tcpServer mqServer warServer jobServer proxyServer kafkaServer mqttServer fileServer

要点：
1) 运行期 CWD = app/（启动脚本已处理；手工起进程请先 cd app）。
2) 交易脚本在 app/scripts/<模式>/<组名>.zip，改动即生效（热加载）。
3) 监控端口 19999（/metrics、/status）；HTTP 挡板默认 11000，其余端口见
   app/application-<模式>.yaml。
4) 额外 JDBC 驱动放 app/lib/（或交易组 scripts/<模式>/<组>/lib/）。
5) 日志在 app/logs/（logback 滚动）。
6) 停止：bin/stop.bat 或 bin/stop.sh（按监控端口 19999 找进程）。

详细运维文档：仓库 docs/运维手册/（安装部署.md 与 01-端口与资源 等）。`
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

// copyTree 递归复制目录；skip(名字,是否目录)=true 的条目剔除。
func copyTree(src, dst string, skip func(name string, isDir bool) bool) error {
	return filepath.WalkDir(src, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, err := filepath.Rel(src, p)
		if err != nil {
			return err
		}
		if rel == "." {
			return nil
		}
		if skip(d.Name(), d.IsDir()) {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		target := filepath.Join(dst, rel)
		if d.IsDir() {
			return os.MkdirAll(target, 0o755)
		}
		return copyFile(p, target)
	})
}

// zipDir 把 stage 压成 ZIP（.sh 记 0755 权限，Linux 解压可直接执行）。
func zipDir(stage, zpath string) error {
	if err := os.MkdirAll(filepath.Dir(zpath), 0o755); err != nil {
		return err
	}
	_ = os.Remove(zpath)
	zf, err := os.Create(zpath)
	if err != nil {
		return err
	}
	defer zf.Close()
	z := zip.NewWriter(zf)
	defer z.Close()
	base := filepath.Base(stage)
	return filepath.WalkDir(stage, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, err := filepath.Rel(stage, p)
		if err != nil {
			return err
		}
		if rel == "." {
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return err
		}
		hdr, err := zip.FileInfoHeader(info)
		if err != nil {
			return err
		}
		name := base + "/" + filepath.ToSlash(rel)
		hdr.Name = name
		if d.IsDir() {
			hdr.Name += "/"
		} else if strings.HasSuffix(name, ".sh") {
			hdr.SetMode(0o755)
		}
		w, err := z.CreateHeader(hdr)
		if err != nil {
			return err
		}
		if d.IsDir() {
			return nil
		}
		f, err := os.Open(p)
		if err != nil {
			return err
		}
		defer f.Close()
		_, err = io.Copy(w, f)
		return err
	})
}

func fileExists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

func exe() string {
	if runtime.GOOS == "windows" {
		return ".exe"
	}
	return ""
}

func usage() {
	fmt.Println("用法: hutil dist [--no-build] [--no-jre]")
	fmt.Println()
	fmt.Println("打自包含便携安装包（.tmp/dist/hermitix-<版本>-<平台>.zip，解压即用）。")
	fmt.Println("  --no-build  跳过 Maven 打包，复用 target/ 下既有 fat jar")
	fmt.Println("  --no-jre    不生成 jlink 精简运行时（包内无 jre/，启动回落系统 java）")
	fmt.Println()
	fmt.Println("示例:")
	fmt.Println("  dist                 # clean + package + 组装 + jre + 压缩")
	fmt.Println("  dist --no-build      # 只重新组装（jar 已在时调试用）")
}
