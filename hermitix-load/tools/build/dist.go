package main

// dist.go:LoadRunner 式安装包(docs 用户需求 2026-11-15)。
//
// 设计:**一份安装,角色在启动时选**——所有机器装同一个包,
// 每台机器双击不同入口即成为控制机/执行机/一体机:
//
//   desktop.ps1     一体机(控制+执行+GUI):serve + 桌面
//   agent.ps1       执行机:本地 serve + agent(注册到 Controller)
//   controller.ps1  控制机:Controller
//
// 目标机器**免装 JDK**:runtime/ 是 jlink 裁剪的 JRE(模块集来自
// jdeps,见 buildPackage 内注释)。

import (
	"archive/zip"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
)

// jlink 模块集:jdeps 对 java/build+thirdparty 的输出
// (java.base,java.compiler,java.desktop,java.management,java.net.http,
//  java.prefs,java.scripting,java.sql,jdk.httpserver)
// 加安全余量:groovy 常要 java.xml/java.naming,luaj/FFM 要
// jdk.unsupported,TLS 要 jdk.crypto.ec,日志要 java.logging。
const jlinkModules = "java.base,java.compiler,java.desktop,java.logging," +
	"java.management,java.naming,java.net.http,java.prefs,java.scripting," +
	"java.sql,java.xml,jdk.httpserver,jdk.unsupported,jdk.crypto.ec," +
	// 脚本工作台的 jar 形态编译走 `java -m jdk.compiler/...Main`
	// (jlink 运行时没有 javac.exe 但含模块)——漏了它,安装包里的
	// 编译功能在目标机器必挂(实测发现于打包后对照)
	"jdk.compiler"

// 第三方 jar 里**运行时不需要**的(测试/工具链),打包时剔除以瘦身。
var nonRuntimeJars = []string{"junit", "opentest", "apiguardian", "console-launcher", "picocli"}

func buildPackage() bool {
	// **出包前置门槛**:五步全验(构建+测试+双冒烟)不过不出包——
	// 防止把旧/坏的引擎打进安装包(出包是发布动作,不是构建动作)。
	fmt.Println(">>> 出包前置:全量验证(构建+测试+双冒烟)……")
	if !vetAll() || !buildTools() {
		return false
	}
	if runJava([]string{"build"}) != 0 || runJava([]string{"test"}) != 0 {
		return false
	}
	if !buildRust() {
		return false
	}
	if !runCmd("引擎服务链冒烟", nil, findGo(), "run", "./tools/lib/smoke") {
		return false
	}
	if !runCmd("分布式链路冒烟", nil, findGo(), "run", "./tools/lib/smoke", "-dist") {
		return false
	}
	fmt.Println(">>> 前置全验通过,开始打包……")

	java := findJavaRuntime()
	jbin := filepath.Dir(java)
	jlink := filepath.Join(jbin, "jlink.exe")
	jar := filepath.Join(jbin, "jar.exe")
	for _, tool := range []string{jlink, jar} {
		if _, err := os.Stat(tool); err != nil {
			fmt.Println("!!! 找不到", tool)
			return false
		}
	}

	// (前置全验已包含 buildTools/buildJava/buildRust——不重复跑)

	// 舞台。**目录规划**(安装目录只读/工作目录可写分离):
	//   app/       程序本体(engine.jar/lib/可执行/插件)——升级时整目录替换
	//   runtime/   jlink JRE
	//   workspace/ 用户数据(scenarios/out/.versions)——升级保留
	//   logs/      运行日志
	// 入口脚本把引擎 --dir 指到 workspace,桌面工作目录=workspace——
	// 用户的一切产物落在 workspace,不污染安装目录。
	stage := filepath.Join(projectRoot, "out", "pkg", "hermitix-load")
	_ = os.RemoveAll(filepath.Join(projectRoot, "out", "pkg"))
	if err := os.MkdirAll(stage, 0o755); err != nil {
		return err0(err)
	}
	appDir := filepath.Join(stage, "app")
	wsDir := filepath.Join(stage, "workspace")
	logsDir := filepath.Join(stage, "logs")
	_ = os.MkdirAll(wsDir, 0o755)
	_ = os.MkdirAll(filepath.Join(wsDir, "out"), 0o755)
	_ = os.MkdirAll(logsDir, 0o755)

	// 1) app/:引擎 jar + 可执行 + 插件
	binDir := appDir
	_ = os.MkdirAll(binDir, 0o755)
	if !runCmd("打引擎 jar", nil, jar, "cf",
		filepath.Join(binDir, "engine.jar"), "-C",
		filepath.Join(projectRoot, "java", "build"), ".") {
		return false
	}
	for _, f := range []string{
		"hermitix-load-agent.exe", "hermitix-load-desktop.exe", "mockserver.exe",
	} {
		if err := copyFile(filepath.Join(projectRoot, "bin", f),
			filepath.Join(binDir, f)); err != nil {
			fmt.Println("!!! 缺少", f, "——", err)
			return false
		}
	}
	// 插件 DLL(C ABI,协议层)
	if err := copyTree(filepath.Join(projectRoot, "bin", "plugins"),
		filepath.Join(binDir, "plugins")); err != nil {
		return err0(err)
	}

	// 2) app/lib/:第三方 jar(剔除测试/工具链)
	libDir := filepath.Join(appDir, "lib")
	_ = os.MkdirAll(libDir, 0o755)
	tps, _ := os.ReadDir(filepath.Join(projectRoot, "java", "thirdparty"))
	for _, e := range tps {
		name := e.Name()
		if !strings.HasSuffix(name, ".jar") {
			continue
		}
		skip := false
		for _, bad := range nonRuntimeJars {
			if strings.Contains(strings.ToLower(name), bad) {
				skip = true
				break
			}
		}
		if !skip {
			_ = copyFile(filepath.Join(projectRoot, "java", "thirdparty", name),
				filepath.Join(libDir, name))
		}
	}

	// 3) runtime/:jlink 裁剪 JRE(目标机器免装 JDK)
	rtDir := filepath.Join(stage, "runtime")
	if !runCmd("jlink 裁剪 JRE", nil, jlink,
		"--add-modules", jlinkModules,
		// 不带 --include-locales:那会强制 jdk.localedata(+15MB);
		// 引擎的中文消息都是类文件里的字面量,不依赖 locale 数据
		"--output", rtDir, "--no-header-files", "--no-man-pages",
		"--strip-debug", "--compress=zip-6") {
		return false
	}

	// 4) workspace 按**用户动线**分区:脚本开发(scripts/)→ 场景
	//    (scenarios/)→ 结果(out/)。开箱资产就位:
	//    scripts/demo.jar(jar 形态示例脚本)
	//    scenarios/lua-demo.zip(zip 形态示例场景,自包含)
	//    scenarios/jar开箱演示.yaml(引用 ../scripts/demo.jar)
	scriptsDir := filepath.Join(wsDir, "scripts")
	scenDir := filepath.Join(wsDir, "scenarios")
	_ = os.MkdirAll(scriptsDir, 0o755)
	_ = os.MkdirAll(scenDir, 0o755)
	if err := copyFile(filepath.Join(projectRoot, "bin", "demo.jar"),
		filepath.Join(scriptsDir, "demo.jar")); err != nil {
		return err0(err)
	}
	if err := copyFile(filepath.Join(projectRoot, "examples", "zip", "lua-demo.zip"),
		filepath.Join(scenDir, "lua-demo.zip")); err != nil {
		return err0(err)
	}
	jarScen := "name: jar开箱演示\n" +
		"script: {type: go, path: ../scripts/demo.jar, name: com.bb_docs.hermitix.load.example.DemoScript}\n" +
		"pool: {users: 5, workers: {compose: 2, send: 2}}\n" +
		"throttle: {mode: closed}\nrampup: {mode: all}\n" +
		"run: {mode: iterations, iterations: 50}\n" +
		"sinks:\n  - term\n  - {type: json, dir: out}\n  - {type: html, dir: out}\n" +
		"sla:\n  - {name: 错误率, metric: errorRate, comparator: lt, thresholdPercent: 1}\n"
	if err := os.WriteFile(filepath.Join(scenDir, "jar开箱演示.yaml"),
		[]byte(jarScen), 0o644); err != nil {
		return err0(err)
	}

	// 5) 启动脚本(三角色)+ README
	if err := writeLaunchScripts(stage); err != nil {
		return err0(err)
	}

	// 6) zip
	outZip := filepath.Join(projectRoot, "out", "hermitix-load-win64.zip")
	if err := zipDir(stage, outZip); err != nil {
		return err0(err)
	}
	if info, err := os.Stat(outZip); err == nil {
		fmt.Printf("安装包: %s (%.1f MB)\n", outZip,
			float64(info.Size())/1024/1024)
	}
	fmt.Println("角色用法:解压后双击 desktop.ps1(一体机)/ agent.ps1(执行机,")
	fmt.Println("先填 Controller 地址)/ controller.ps1(控制机)。")
	return true
}

func err0(err error) bool {
	fmt.Println("!!! 打包失败:", err)
	return false
}

// writeLaunchScripts 三个角色的入口(.cmd 调 .ps1——双击即用,
// ps1 负责进程管理:serve 随入口退出而收)。
func writeLaunchScripts(stage string) error {
	scripts := map[string]string{
		"desktop.ps1": `
# 一体机:serve + 桌面(控制+执行+GUI)。工作目录=workspace(用户数据)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$java = Join-Path $root "runtime\bin\java.exe"
$ws = Join-Path $root "workspace"
$cp = (Join-Path $root "app\engine.jar") + ";" + (Join-Path $root "app\lib\*")
$logOut = Join-Path $root "logs\serve.log"
$logErr = Join-Path $root "logs\serve-err.log"
Start-Process -FilePath $java -ArgumentList '-Dstdout.encoding=UTF-8','--enable-native-access=ALL-UNNAMED',"-cp",$cp,"com.bb_docs.hermitix.load.serve.Main","--dir",$ws -WorkingDirectory $ws -WindowStyle Hidden -RedirectStandardOutput $logOut -RedirectStandardError $logErr
$disc = Join-Path $ws "engine.json"
$ready = $false
foreach ($i in 1..40) { if (Test-Path $disc) { $ready = $true; break } ; Start-Sleep -Milliseconds 500 }
if (-not $ready) { Write-Host "serve 20 秒未就绪(看 logs\serve.log)"; exit 1 }
Write-Host "serve 已就绪,启动桌面(关闭桌面即收 serve)……"
& (Join-Path $root "app\hermitix-load-desktop.exe")
$servePid = (Get-Content $disc | ConvertFrom-Json).pid
Stop-Process -Id $servePid -Force -ErrorAction SilentlyContinue
`,
		"agent.ps1": `
param([string]$Controller = "http://127.0.0.1:8080")
# 执行机:本地 serve + agent(注册到 Controller;任务经本地引擎执行)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$java = Join-Path $root "runtime\bin\java.exe"
$ws = Join-Path $root "workspace"
$cp = (Join-Path $root "app\engine.jar") + ";" + (Join-Path $root "app\lib\*")
Start-Process -FilePath $java -ArgumentList '-Dstdout.encoding=UTF-8','--enable-native-access=ALL-UNNAMED',"-cp",$cp,"com.bb_docs.hermitix.load.serve.Main","--dir",$ws -WorkingDirectory $ws -WindowStyle Hidden
$disc = Join-Path $ws "engine.json"
$ready = $false
foreach ($i in 1..40) { if (Test-Path $disc) { $ready = $true; break } ; Start-Sleep -Milliseconds 500 }
if (-not $ready) { Write-Host "serve 20 秒未就绪"; exit 1 }
$eport = (Get-Content $disc | ConvertFrom-Json).port
Write-Host "本地引擎就绪(:$eport);代理注册到 $Controller……"
$env:HERMITIX_ENGINE = "http://127.0.0.1:$eport"
& (Join-Path $root "app\hermitix-load-agent.exe") --controller $Controller --id ("agent-" + $env:COMPUTERNAME)
$servePid = (Get-Content $disc | ConvertFrom-Json).pid
Stop-Process -Id $servePid -Force -ErrorAction SilentlyContinue
`,
		"controller.ps1": `
param([int]$Port = 8080)
# 控制机:Controller(下发/汇聚/事件;不带执行体)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$java = Join-Path $root "runtime\bin\java.exe"
$cp = (Join-Path $root "app\engine.jar") + ";" + (Join-Path $root "app\lib\*")
& $java -Dstdout.encoding=UTF-8 -cp $cp com.bb_docs.hermitix.load.controller.Main --port $Port
`,
		"README.md": "# hermitix-load 安装包(一份安装,角色启动时选)\n\n" +
			"## 目录(按使用动线规划)\n\n" +
			"| 目录 | 内容 |\n|---|---|\n" +
			"| app/ | 程序本体(只读;升级时整目录替换) |\n" +
			"| runtime/ | 自带 JRE(免装 JDK) |\n" +
			"| **workspace/** | **你的数据**:scripts/(脚本)/ scenarios/(场景)/ out/(结果报表) |\n" +
			"| logs/ | 运行日志 |\n\n" +
			"## 使用动线\n\n" +
			"1. **脚本开发**(桌面-脚本页;脚本存 workspace/scripts/)\n" +
			"2. **场景运行**(桌面-场景页:表单配置/启动/曲线/事务表;执行机页管理负载机)\n" +
			"3. **整理结果**(桌面-结果页:曲线/SLA/产物;文件在 workspace/out/)\n\n" +
			"## 角色\n\n" +
			"| 角色 | 双击 |\n|---|---|\n" +
			"| 一体机(控制+执行+GUI) | desktop.ps1 |\n" +
			"| 执行机 | agent.ps1 -Controller http://<控制机>:8080 |\n" +
			"| 控制机 | controller.ps1 |\n",
	}
	for name, body := range scripts {
		if err := os.WriteFile(filepath.Join(stage, name),
			[]byte(body), 0o644); err != nil {
			return err
		}
	}
	return nil
}

func copyTree(src, dst string) error {
	return filepath.Walk(src, func(path string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		rel, _ := filepath.Rel(src, path)
		target := filepath.Join(dst, rel)
		// 目标父目录必须先建:copyFile 不建目录,静默失败会把
		// "目录没建"和"源没有"混成同一个无声退出(实测踩过)
		if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
			return err
		}
		return copyFile(path, target)
	})
}

func zipDir(dir, out string) error {
	f, err := os.Create(out)
	if err != nil {
		return err
	}
	defer f.Close()
	zw := zip.NewWriter(f)
	defer zw.Close()
	return filepath.Walk(dir, func(path string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		rel, _ := filepath.Rel(dir, path)
		hdr, _ := zip.FileInfoHeader(fi)
		hdr.Name = "hermitix-load/" + filepath.ToSlash(rel)
		hdr.Method = zip.Deflate
		w, err := zw.CreateHeader(hdr)
		if err != nil {
			return err
		}
		src, err := os.Open(path)
		if err != nil {
			return err
		}
		defer src.Close()
		_, err = io.Copy(w, src)
		return err
	})
}
