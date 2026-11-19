package e2eext

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/jdk"
)

// buildFixtureJar 编译夹具类并打成 jar，放到 extensions 目录。
//
// ## 一个必须保留的坑：**先建到同盘临时路径再搬**
//
// JDK 的 `jar` 工具会在 %TEMP% 写临时文件再 move 到目标。本机 %TEMP% 在 C:、
// 目标在 D: ⇒ 跨盘 move 直接 NoSuchFileException（日志只说 move 失败，
// 看不出是盘符问题）。故先建到**仓库内 .tmp**（与目标同盘），再 Go 侧 move。
//
// 这与 Python 版同一处理；Go 用 os.Rename 在同盘是原子的，比 shutil.move 更直接。
func buildFixtureJar() (string, error) {
	if err := os.MkdirAll(extDirPath(), 0o755); err != nil {
		return "", err
	}
	if err := os.MkdirAll(fixtureOutDir(), 0o755); err != nil {
		return "", err
	}
	src := fixtureSrcFile()
	if err := os.MkdirAll(filepath.Dir(src), 0o755); err != nil {
		return "", err
	}
	if err := os.WriteFile(src, []byte(fixtureJava), 0o644); err != nil {
		return "", err
	}

	javac := javacBin()
	if out, err := exec.Command(javac, "-d", fixtureOutDir(), src).CombinedOutput(); err != nil {
		return "", fmt.Errorf("javac 失败: %s", truncate(string(out), 400))
	}

	// 建到同盘临时路径（避开 jar 工具跨盘 move 的坑）
	tmpJar := filepath.Join(workDirPath(), "fixture.jar")
	_ = os.Remove(tmpJar)

	jarTool := jarBin()
	// -C <dir> <pkg-as-path>：只打该包的目录
	pkgPath := filepath.Join(strings.ReplaceAll(fixturePkg, ".", "/"))
	out, err := exec.Command(jarTool, "cf", tmpJar, "-C", fixtureOutDir(), pkgPath).CombinedOutput()
	if err != nil {
		return "", fmt.Errorf("jar 失败: %s", truncate(string(out), 400))
	}
	// **退出码 0 但文件没出来**也要报（曾发生过：目标目录不存在时 jar 工具把临时
	// 文件写去 %TEMP%，这里自然找不到）。两种失败分开说，别混成一句"jar 失败"。
	if !fileExists(tmpJar) {
		return "", fmt.Errorf("jar 退出码 0 但 %s 未生成", tmpJar)
	}

	dst := jarPath()
	_ = os.Remove(dst)
	if err := os.Rename(tmpJar, dst); err != nil {
		return "", fmt.Errorf("搬到 %s 失败: %v", dst, err)
	}
	return dst, nil
}

// javacBin / jarBin 定位 JDK 工具（本机 GraalVM 17 不在 PATH，按项目既有做法定位）。
func javacBin() string { return jdkTool("javac") }
func jarBin() string   { return jdkTool("jar") }

func jdkTool(name string) string {
	home := jdkHome()
	cand := filepath.Join(home, "bin", name+".exe")
	if !fileExists(cand) {
		cand = filepath.Join(home, "bin", name)
	}
	if fileExists(cand) {
		return cand
	}
	if p, err := exec.LookPath(name); err == nil {
		return p
	}
	return name // 让 exec 自己报"找不到"，比这里猜更准
}

func jdkHome() string {
	if v := os.Getenv("HERMITIX_JAVA_HOME"); v != "" {
		return v // 显式环境变量最优先（既有约定保留）
	}
	return jdk.Home() // 最新 ~/.jdks 优先 -> JAVA_HOME 兜底
}

func extDirPath() string  { return extDir }
func workDirPath() string { return workDir }

func truncate(s string, n int) string {
	s = strings.ReplaceAll(s, "\n", " ")
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}
