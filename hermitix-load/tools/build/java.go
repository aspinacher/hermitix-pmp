// java.go —— Java 并行实现的构建/闸门/测试(Go 版,替代 java.py)。
//
// CLAUDE.md 规则 1:本项目 bash 里没有 go 也没有 java 的环境变量,
// JDK 装在 %USERPROFILE%\.jdks\。子命令:
//   gate   阶段 1 两道闸门(Lua 协程 / 脚本形态)
//   build  编译主源码(src/main)
//   test   编译并跑测试(src/test,需 luaj)
//   jar    编译并打包示例脚本到 bin/*.jar(jar 形态的脚本产物)
//   plugins 把首方协议插件打成 bin/plugins/*.jar(jar 协议化,见 docs/协议插件/)
//   clean  清掉构建产物
package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
)

// javac / java 的输出必须直通控制台:编译错误的位置信息要原样给人看,
// 捕获再回显反而丢颜色与顺序。
func runDirect(desc string, args ...string) int {
	fmt.Printf("\n>>> %s\n", desc)
	cmd := exec.Command(args[0], args[1:]...)
	cmd.Dir = projectRoot
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	if err := cmd.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Printf("!!! %s 启动失败: %v\n", desc, err)
		return 1
	}
	return 0
}

// runJar 把一个示例脚本目录编成 bin/<name>.jar。
//
// jar 形态的契约(docs/21):manifest 带两个属性——
//
//	Main-Class:        入口类(JVM 直接 `java -jar` 能跑)
//	hermitix-script:  引擎发现脚本入口用的键(与 echo.c 的 C ABI 一致)
//
// 只走 JDK 自带的 jar.exe,不引构建工具:与"bash 里没有 java"的
// 环境约束对齐——这条命令本身就是补齐该约束的那个入口。
func runJar(args []string, javaHome, build, lib string) int {
	if len(args) == 0 {
		fmt.Println("用法: java jar <脚本目录> [--o 输出名]")
		fmt.Println("例:   java jar examples/java/demo --o demo")
		return 2
	}
	srcDir := filepath.Join(projectRoot, filepath.FromSlash(args[0]))
	info, err := os.Stat(srcDir)
	if err != nil || !info.IsDir() {
		fmt.Printf("!!! 脚本目录不存在: %s\n", srcDir)
		return 1
	}
	out := ""
	for i, a := range args {
		if a == "--o" && i+1 < len(args) {
			out = args[i+1]
		}
	}
	if out == "" {
		out = filepath.Base(srcDir)
	}

	javac := filepath.Join(javaHome, "bin", "javac.exe")
	jar := filepath.Join(javaHome, "bin", "jar.exe")
	for _, p := range []string{javac, jar} {
		if _, err := os.Stat(p); err != nil {
			fmt.Printf("!!! 找不到 %s\n", p)
			return 1
		}
	}

	// 入口类与源文件一起解析:目录下唯一 .java 的 package.类名。
	entry, srcFile, err := resolveEntry(srcDir)
	if err != nil {
		fmt.Printf("!!! %v\n", err)
		return 1
	}

	// 编译到**独立的临时目录**,不能编进 java/build:
	//
	// build 是引擎自己的 classpath 根。把脚本类编进去,引擎启动时
	// 那些类的同名版本就可能被先加载到——实测就是这样翻车的:
	// 打包过 examples/java/demo 之后,ScriptFormGate 加载自己的测试 jar
	// 却拿到了 demo 的实现(ctx 为 null 直接 NPE)。两个类同名不同实现,
	// 现象只是"脚本行为不对",完全指不到类加载器。
	stage, err := os.MkdirTemp("", "hermitix-script-jar-")
	if err != nil {
		fmt.Printf("!!! 建临时目录失败: %v\n", err)
		return 1
	}
	defer os.RemoveAll(stage)

	// 编译:classpath = 主源码 build 目录 + thirdparty(脚本 import com.bb_docs.hermitix.load.api)。
	cp := strings.Join(append([]string{build}, classpath(lib)...), ";")
	if rc := runDirect("编译脚本 "+srcFile, javac, "-encoding", "UTF-8", "-cp", cp,
		"-d", stage, srcFile); rc != 0 {
		return rc
	}

	// manifest:两个属性一次写清。
	manifest := filepath.Join(stage, "script-manifest.mf")
	mf := "Main-Class: " + entry + "\nhermitix-script: " + entry + "\n"
	if err := os.WriteFile(manifest, []byte(mf), 0o644); err != nil {
		fmt.Printf("!!! 写 manifest 失败: %v\n", err)
		return 1
	}

	outPath := filepath.Join(projectRoot, "bin", out+".jar")
	// -C stage 后跟的是 stage 目录下的**相对路径**:包名目录
	// (jar 的 -C 只接受真实存在的文件/目录路径,不是类名,
	// 传 "pkg.Class" 或 "pkg/Class" 不带扩展名都会 "找不到文件或目录")。
	pkgPath := strings.ReplaceAll(entry[:strings.LastIndex(entry, ".")], ".", string(filepath.Separator))
	if rc := runDirect("打包 "+outPath, jar, "cfm", outPath, manifest,
		"-C", stage, pkgPath); rc != 0 {
		return rc
	}
	// 顺手清掉历史遗留:早期版本把脚本类编进了 build,留着就还会翻车。
	legacy := filepath.Join(build, pkgPath)
	if _, err := os.Stat(legacy); err == nil {
		_ = os.RemoveAll(legacy)
		fmt.Printf("--- 已清理 build 目录里的历史脚本类: %s\n", legacy)
	}
	fmt.Printf("--- 脚本产物: %s(入口 %s)\n", outPath, entry)
	return 0
}

// resolveEntry 从脚本源码里读 package 与 class 名,拼出入口全限定名。
// 约定:一个目录一个 public class,文件名与类名一致。
func resolveEntry(srcDir string) (entry, srcFile string, err error) {
	src := filepath.Join(srcDir, "Script.java")
	data, err := os.ReadFile(src)
	if err != nil {
		// 目录里可能不叫 Script.java:找唯一的 .java 文件。
		ents, e := os.ReadDir(srcDir)
		if e != nil {
			return "", "", e
		}
		var only []string
		for _, en := range ents {
			if !en.IsDir() && strings.HasSuffix(en.Name(), ".java") {
				only = append(only, en.Name())
			}
		}
		if len(only) != 1 {
			return "", "", fmt.Errorf("目录下应有唯一的 .java 源文件,实得 %d 个", len(only))
		}
		src = filepath.Join(srcDir, only[0])
		data, err = os.ReadFile(src)
		if err != nil {
			return "", "", err
		}
	}

	var pkg string
	for _, line := range strings.Split(string(data), "\n") {
		t := strings.TrimSpace(line)
		if strings.HasPrefix(t, "package ") {
			pkg = strings.TrimSpace(strings.TrimPrefix(t, "package "))
			pkg = strings.TrimSuffix(pkg, ";")
			break
		}
	}
	if pkg == "" {
		return "", "", errors.New("脚本源码没有 package 声明")
	}
	base := strings.TrimSuffix(filepath.Base(src), ".java")
	return pkg + "." + base, src, nil
}

func runJava(args []string) int {
	action := "gate"
	if len(args) > 0 {
		action = args[0]
	}

	javaHome := filepath.Join(os.Getenv("USERPROFILE"), ".jdks", "graalvm-ce-25.0.2")
	javac := filepath.Join(javaHome, "bin", "javac.exe")
	java := filepath.Join(javaHome, "bin", "java.exe")
	for _, p := range []string{javac, java} {
		if _, err := os.Stat(p); err != nil {
			fmt.Printf("!!! 找不到 %s\n", p)
			fmt.Println("    本机 JDK 25 装在 USERPROFILE\\.jdks\\graalvm-ce-25.0.2;换机器要同步改 java.go")
			return 1
		}
	}

	javaDir := filepath.Join(projectRoot, "java")
	mainSrc := filepath.Join(javaDir, "src", "main", "java")
	testSrc := filepath.Join(javaDir, "src", "test", "java")
	build := filepath.Join(javaDir, "build")
	lib := filepath.Join(javaDir, "thirdparty")

	jars := classpath(lib)
	cp := func(parts ...string) string {
		all := append([]string{}, parts...)
		all = append(all, jars...)
		return strings.Join(all, ";")
	}

	if action == "jar" {
		return runJar(args[1:], javaHome, build, lib)
	}

	if action == "clean" {
		_ = os.RemoveAll(build)
		fmt.Printf("已清掉 %s\n", build)
		return 0
	}

	// gate 与 test 都要先编主源码(测试代码 import api/script)。
	if action == "gate" || action == "test" || action == "build" || action == "plugins" {
		_ = os.MkdirAll(build, 0o755)
		mainSrcs := javaSources(mainSrc)
		fmt.Printf("\n>>> javac 主源码 %d 个\n", len(mainSrcs))
		if !javaCompile(javac, mainSrcs, build, cp(build), build) {
			fmt.Println("!!! 主源码编译失败")
			return 1
		}
		if action == "build" || action == "plugins" {
			if rc := packPluginWebHttp(javaHome, build); rc != 0 {
				return rc
			}
			return 0
		}
	}

	if action == "gate" {
		// 闸门本身是一份测试代码(它要引 luaj,而主源码不引)——
		// 所以 gate 也要编 tests。主源码编译不过与闸门跑不过是两件事,分开报。
		tests := javaSources(testSrc)
		fmt.Printf("\n>>> javac 测试 %d 个\n", len(tests))
		if !javaCompile(javac, tests, build, cp(build), build) {
			fmt.Println("!!! 测试编译失败")
			return 1
		}
		fullCP := cp(build, build)
		fmt.Println("\n>>> 阶段 1 闸门 A:Lua 协程能力面")
		if rc := runDirect("闸门 A", java, "-cp", fullCP, "com.bb_docs.hermitix.load.LuaCoroutineGate"); rc != 0 {
			return rc
		}
		fmt.Println("\n>>> 阶段 1 闸门 B:jar / Groovy 两形态共享 Script 契约")
		return runDirect("闸门 B", java, "-cp", fullCP, "com.bb_docs.hermitix.load.ScriptFormGate")
	}

	if action == "test" {
		tests := javaSources(testSrc)
		if len(tests) == 0 {
			fmt.Println("(没有测试源码)")
			return 0
		}
		fmt.Printf("\n>>> javac 测试 %d 个\n", len(tests))
		_ = os.MkdirAll(build, 0o755)
		if !javaCompile(javac, tests, build, cp(build), build) {
			fmt.Println("!!! 测试编译失败")
			return 1
		}
		// JUnit 用 console-standalone(自带 api + 引擎 + 报告器,一个 jar 够)。
		junit := filepath.Join(lib, "junit-platform-console-standalone-1.11.4.jar")
		if _, err := os.Stat(junit); err != nil {
			fmt.Printf("!!! 缺 %s\n", filepath.Base(junit))
			fmt.Println("    从 Maven 中央仓取:" +
				"https://repo1.maven.org/maven2/org/junit/platform/" +
				"junit-platform-console-standalone/1.11.4/")
			return 1
		}
		return runDirect("JUnit 跑测试", java,
			// FFM(插件层的 C ABI)的 native access 默认是拒绝的:
			// 不加这个参数,插件测试会在运行期抛 IllegalCallerException,
			// 而报错完全指不到"启动参数"上。
			"--enable-native-access=ALL-UNNAMED",
			"-jar", junit,
			// -cp 必须带上 thirdparty:场景解析用 snakeyaml,只给 build 的话
		// 编译期可见、运行期 NoClassDefFoundError(实测踩过)。
		"-cp", cp(build), "--scan-classpath", build,
			"--details=summary", "--disable-banner")
	}

	fmt.Printf("未知动作: %s(可用 gate / build / test / jar / plugins / clean)\n", action)
	return 1
}

// packPluginWebHttp 把首方 web-http 协议插件打成 bin/plugins/*.jar。
//
// jar 协议化(docs/协议插件/插件方案.md §6):插件 = 类的自带副本
// (httpplugin 的 SPI 实现 + httpdriver 被包装驱动)+ services 注册文件
// + 清单键 hermitix-plugin。类从 java/build 现拷——引擎内置路径仍在用
// 同一批类,插件 jar 里的是私有副本,经隔离加载器加载(JarPluginDriver.Loader)。
func packPluginWebHttp(javaHome, build string) int {
	jar := filepath.Join(javaHome, "bin", "jar.exe")
	if _, err := os.Stat(jar); err != nil {
		fmt.Printf("!!! 找不到 %s\n", jar)
		return 1
	}
	root, err := os.MkdirTemp("", "hermitix-plugin-")
	if err != nil {
		fmt.Printf("!!! 建临时目录失败: %v\n", err)
		return 1
	}
	defer os.RemoveAll(root)
	stage := filepath.Join(root, "stage")
	if err := os.MkdirAll(stage, 0o755); err != nil {
		fmt.Printf("!!! 建 stage 失败: %v\n", err)
		return 1
	}

	// services 注册(ServiceLoader 的发现入口)。
	svcDir := filepath.Join(stage, "META-INF", "services")
	if err := os.MkdirAll(svcDir, 0o755); err != nil {
		fmt.Printf("!!! 建 services 目录失败: %v\n", err)
		return 1
	}
	svc := filepath.Join(svcDir, "com.bb_docs.hermitix.load.proto.spi.DriverSpi")
	if err := os.WriteFile(svc, []byte("com.bb_docs.hermitix.load.httpplugin.HttpSpiImpl"), 0o644); err != nil {
		fmt.Printf("!!! 写 services 失败: %v\n", err)
		return 1
	}

	// 清单:hermitix-plugin: true 是插件识别键(JarPluginDriver 校验)。
	mfPath := filepath.Join(root, "plugin-manifest.mf")
	mf := "Manifest-Version: 1.0\n" +
		"hermitix-plugin: true\n" +
		"hermitix-plugin-id: web-http\n" +
		"hermitix-plugin-version: 1.0.0\n"
	if err := os.WriteFile(mfPath, []byte(mf), 0o644); err != nil {
		fmt.Printf("!!! 写插件清单失败: %v\n", err)
		return 1
	}

	// 类自带副本:httpplugin(SPI 实现)+ httpdriver(被包装的 HTTP 驱动)。
	for _, pkg := range []string{
		"com/bb_docs/hermitix/load/httpplugin",
		"com/bb_docs/hermitix/load/httpdriver",
	} {
		src := filepath.Join(build, filepath.FromSlash(pkg))
		if err := copyClasses(src, filepath.Join(stage, filepath.FromSlash(pkg))); err != nil {
			fmt.Printf("!!! 拷类失败 %s: %v\n", pkg, err)
			return 1
		}
	}

	outDir := filepath.Join(projectRoot, "bin", "plugins")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		fmt.Printf("!!! 建插件目录失败: %v\n", err)
		return 1
	}
	outPath := filepath.Join(outDir, "hermitix-plugin-web-http.jar")
	if rc := runDirect("打包插件 "+outPath, jar, "cfm", outPath, mfPath,
		"-C", stage, "."); rc != 0 {
		return rc
	}
	fmt.Printf("--- 插件产物: %s\n", outPath)
	return 0
}

// copyClasses 递归拷 build 下的 .class(保持包路径;其他杂物不拷)。
func copyClasses(src, dst string) error {
	return filepath.Walk(src, func(path string, info os.FileInfo, err error) error {
		if err != nil {
			return err
		}
		if info.IsDir() || filepath.Ext(path) != ".class" {
			return nil
		}
		rel, err := filepath.Rel(src, path)
		if err != nil {
			return err
		}
		dstPath := filepath.Join(dst, rel)
		if err := os.MkdirAll(filepath.Dir(dstPath), 0o755); err != nil {
			return err
		}
		data, err := os.ReadFile(path)
		if err != nil {
			return err
		}
		return os.WriteFile(dstPath, data, 0o644)
	})
}

// classpath lib 下全部 jar(Windows 分号分隔)。
func classpath(lib string) []string {
	entries, err := os.ReadDir(lib)
	if err != nil {
		return nil
	}
	var jars []string
	for _, e := range entries {
		if !e.IsDir() && filepath.Ext(e.Name()) == ".jar" {
			jars = append(jars, filepath.Join(lib, e.Name()))
		}
	}
	sort.Strings(jars)
	return jars
}

// javaSources 递归收集 .java,排序保证编译顺序稳定。
func javaSources(root string) []string {
	var out []string
	_ = filepath.Walk(root, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() {
			return nil
		}
		if filepath.Ext(path) == ".java" {
			out = append(out, path)
		}
		return nil
	})
	sort.Strings(out)
	return out
}

// javaCompile 测试代码要能看到主源码的 class(否则报"找不到 ScriptFuncs"
// ——既是编译失败、又看不出是缺 classpath);JUnit 的 api 也要编译期可见。
func javaCompile(javac string, srcs []string, dest, cp, buildDir string) bool {
	if len(srcs) == 0 {
		return true
	}
	args := append([]string{
		"-encoding", "UTF-8",
		"-cp", cp,
		"-d", dest,
	}, srcs...)
	cmd := exec.Command(javac, args...)
	cmd.Dir = projectRoot
	cmd.Stdout = os.Stdout
	cmd.Stderr = os.Stderr
	return cmd.Run() == nil
}
