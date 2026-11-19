package containerperf

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/gobuild"
)

// removeContainer 强制拆掉同名容器（每档重建前调用）。
func removeContainer() {
	_, _ = dockerRun("docker", "rm", "-f", container)
}

// containerLogs 取容器日志尾部（诊断"服务没就绪"时用）。
func containerLogs(n int) string {
	_, out := dockerRun("docker", "logs", container)
	if len(out) > n {
		return out[len(out)-n:]
	}
	return out
}

// ------------------------------------------------------------------ Java 档

// startJava 容器内起 Java httpServer（4C8G）。
//
// `scriptDir` 可指定另一份脚本目录（默认仓库 `scripts/`）——用于拿自定义夹具做
// 严格对比（如 §3.6 的「同响应体」脚本/声明式对照）。注意 Java 侧读到的是
// **容器内相对路径**，故 overlay 里的 scriptDir 也要指向 cp 后的位置。
//
// **scripts 必须 cp 而不能只读挂载**：引擎要往里写 `.unpacked/`
// （运行期 CWD 契约，见 CLAUDE.md）——只读挂载会让交易组全部解压失败，
// 症状是 404，很像"配置没生效"。
func startJava(overlayYAML string, scriptDir string) (bool, error) {
	src := filepath.Join(rootDir(), "scripts")
	if scriptDir != "" {
		src = scriptDir
	}
	dst := "scripts"
	if scriptDir != "" {
		dst = "scripts-custom"
	}

	javaCmd := "cp -r /opt/scripts-src /opt/hermitix/" + dst + " && " +
		"java -XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 " +
		"-Dhermitix.config.overlay=/opt/overlay.yaml " +
		"-jar /opt/hermitix/hermitix.jar --mode=httpServer"

	rc, out := dockerRun("docker", "run", "-d", "--name", container,
		"--cpus", cpus, "--memory", memory,
		"-p", fmt.Sprintf("%d:80", httpPort-httpPort),
		"-p", fmt.Sprintf("%d:11000", httpPort), "-p", fmt.Sprintf("%d:19999", metricsPort),
		"-v", winPath(jarPath)+":/opt/hermitix/hermitix.jar:ro",
		"-v", winPath(src)+":/opt/scripts-src:ro",
		"-v", winPath(overlayYAML)+":/opt/overlay.yaml:ro",
		"-w", "/opt/hermitix",
		image, "sh", "-c", javaCmd)
	if rc != 0 {
		return false, fmt.Errorf("容器启动失败:\n%s", out)
	}

	if !waitPort(httpPort, secs(90)) {
		fmt.Println("  容器日志尾部:\n" + containerLogs(800))
		return false, nil
	}
	return true, nil
}

// ------------------------------------------------------------------ Go 档

// crossGoBinary 交叉编译一个 linux/amd64 的 lang-go 二进制（要在容器里跑）。
//
// 纯 Go 无 cgo，故 `CGO_ENABLED=0` 即可交叉编译。
// Rust 做不到这件事（本机只装了 windows target、离线也无 linux 依赖缓存），
// 所以 Rust 无法做同规格容器对比——这也是 4C8G 表里暂时没有 Rust 列的原因。
func crossGoBinary(outPath, goDir string) error {
	// **内存护栏**：限编译并行度（见 internal/gobuild 的说明）。
	// gobuild.Env() 放**前面**、交叉编译变量放**后面**——exec 对重复环境键后者生效，
	// 限并发变量（GOFLAGS/GOMAXPROCS）不会被 dockerEnv()/GOOS 之类覆盖丢失。
	cmd := exec.Command("go", gobuild.GoBuildArgs("-o", outPath, ".")...)
	cmd.Dir = goDir
	cmd.Env = append(gobuild.Env(), append(dockerEnv(), "CGO_ENABLED=0", "GOOS=linux", "GOARCH=amd64")...)
	if b, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("Go 交叉编译失败:\n%s", tail(string(b), 800))
	}
	return nil
}

// goScriptsDir 把 Lua 夹具打成 demo.zip（lang 挡板只认 zip）。
func goScriptsDir(outDir, fixtureDemo string) error {
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return err
	}
	// 目录拷贝而非 zip：Go 侧按 scriptDir 读目录（与 Python 版同——
	// 那里是打成 zip，因为 Go 侧只认 zip；此处保持与 Python 一致，故打 zip）
	return zipDir(fixtureDemo, filepath.Join(outDir, "demo.zip"))
}

// startGo 容器内起 lang-go（4C8G）。
//
// **Go 侧没有 overlay 机制**（那是 Java 专有的），且默认 scriptDir 是
// `scripts/httpServer`。故按 overlay 里的延时值，生成一份**完整**的
// `application-httpServer.yaml`（port + scriptDir 都要显式给，否则会落到
// 默认目录、组加载不到 ⇒ 全 404）。
//
// 二进制/脚本/配置都拷进**可写**目录：scripts 要被写入 `.unpacked/`，
// 只读挂载会让交易组全部解压失败（症状是 404，很像"配置没生效"）。
// 用 oraclelinux:9-slim（自带 glibc，纯 Go 静态二进制可直接跑）。
func startGo(overlayYAML, stageDir, scriptsDir string) (bool, error) {
	if err := os.MkdirAll(stageDir, 0o755); err != nil {
		return false, err
	}

	// 从 overlay 里取延时值（生成的配置要带上）
	delay := "?"
	if b, err := os.ReadFile(overlayYAML); err == nil {
		for _, line := range strings.Split(string(b), "\n") {
			if strings.Contains(line, "responseDelayMs") {
				parts := strings.SplitN(line, ":", 2)
				if len(parts) == 2 {
					delay = strings.TrimSpace(parts[1])
				}
			}
		}
	}

	cfg := "hermitix:\n  httpServer:\n" +
		"    port: 11000\n" +
		"    scriptDir: /scripts\n" +
		"    responseDelayMs: " + delay + "\n"
	if err := os.WriteFile(filepath.Join(stageDir, "application-httpServer.yaml"),
		[]byte(cfg), 0o644); err != nil {
		return false, err
	}

	shellCmd := "cp /opt-src/hermitix /opt/dgo && chmod +x /opt/dgo && " +
		"mkdir -p /cfg /scripts && cp /opt-src/application-httpServer.yaml /cfg/ && " +
		"cp -r /opt-scripts-src/* /scripts/ && " +
		"/opt/dgo --mode=httpServer --config=/cfg"

	rc, out := dockerRun("docker", "run", "-d", "--name", container,
		"--cpus", cpus, "--memory", memory,
		"-p", fmt.Sprintf("%d:11000", httpPort), "-p", fmt.Sprintf("%d:19999", metricsPort),
		"-v", winPath(stageDir)+":/opt-src:ro",
		"-v", winPath(scriptsDir)+":/opt-scripts-src:ro",
		"-w", "/opt",
		goImage, "sh", "-c", shellCmd)
	if rc != 0 {
		return false, fmt.Errorf("容器启动失败:\n%s", out)
	}

	if !waitPort(httpPort, secs(90)) {
		fmt.Println("  容器日志尾部:\n" + containerLogs(800))
		return false, nil
	}
	return true, nil
}

func tail(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[len(s)-n:]
}

// startGoAdapter 把 Go 档的多目录参数收拢成与 startJava 一致的签名。
func startGoAdapter(root, overlayDir string) func(string) (bool, error) {
	return func(overlayYAML string) (bool, error) {
		stage := filepath.Join(overlayDir, "go-stage")
		scripts := filepath.Join(overlayDir, "go-scripts")
		exe := filepath.Join(overlayDir, "..", "container-perf-go")
		if err := crossGoBinary(exe, filepath.Join(root, "impl", "go")); err != nil {
			return false, err
		}
		if err := goScriptsDir(scripts, filepath.Join(root, "impl", "testdata", "lua-fixture", "demo")); err != nil {
			return false, err
		}
		return startGo(overlayYAML, stage, scripts)
	}
}
