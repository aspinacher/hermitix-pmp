package cmdutil

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	stdexec "os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/spf13/cobra"

	"hermitix-kit/internal/exec"
	"hermitix-kit/internal/memguard"
)

// checkResult 一项体检结果。OK=false 且 Required=true 时 hx doctor 以 2 退出。
type checkResult struct {
	Item     string `json:"item"`
	Status   string `json:"status"` // OK / 缺失 / 警告
	Detail   string `json:"detail"`
	Required bool   `json:"required"`
	OK       bool   `json:"ok"`
}

func newDoctorCmd() *cobra.Command {
	var asJSON bool
	cmd := &cobra.Command{
		Use:     "doctor",
		Short:   "环境体检:jdk25/maven/go/cargo/git/可用内存",
		GroupID: "common",
		Args:    cobra.NoArgs,
		RunE: func(cmd *cobra.Command, args []string) error {
			results := runDoctorChecks()
			if asJSON {
				enc := json.NewEncoder(os.Stdout)
				enc.SetEscapeHTML(false)
				enc.SetIndent("", "  ")
				if err := enc.Encode(results); err != nil {
					return err
				}
			} else {
				printDoctorTable(results)
			}
			return doctorExitErr(results)
		},
	}
	cmd.Flags().BoolVar(&asJSON, "json", false, "以 JSON 输出(供 orbit 等程序消费)")
	return cmd
}

// runDoctorChecks 逐项体检。每项探测失败都不中断后续项——体检要一次看全。
func runDoctorChecks() []checkResult {
	var out []checkResult
	// JDK 25(必需;hx build 的 maven 模块要用)
	if jdk, err := exec.FindJdk25(); err != nil {
		out = append(out, checkResult{Item: "JDK 25", Status: "缺失", Detail: err.Error(), Required: true})
	} else {
		v := runToolVersion(filepath.Join(jdk, "bin", exec.ExeName("java")), "-version")
		out = append(out, checkResult{Item: "JDK 25", Status: "OK", Detail: jdk + "  (" + v + ")", OK: true, Required: true})
	}
	// Maven(必需;不跑 mvn -v,免得白启一次 JVM)
	if mvn, err := exec.FindMvn(); err != nil {
		out = append(out, checkResult{Item: "Maven", Status: "缺失", Detail: err.Error(), Required: true})
	} else {
		detail := mvn
		if v := mavenVersionFromPath(mvn); v != "" {
			detail = mvn + "  (Maven " + v + ")"
		}
		out = append(out, checkResult{Item: "Maven", Status: "OK", Detail: detail, OK: true, Required: true})
	}
	// Go(必需;hx 自身与 go 构建器)
	if goPath, err := exec.LookTool("go"); err != nil {
		out = append(out, checkResult{Item: "Go", Status: "缺失", Detail: err.Error(), Required: true})
	} else {
		out = append(out, checkResult{Item: "Go", Status: "OK", Detail: runToolVersion(goPath, "version") + "  (" + goPath + ")", OK: true, Required: true})
	}
	// Cargo(可选;仅构建 Rust 模块需要)
	if cargoPath, err := exec.LookTool("cargo"); err != nil {
		out = append(out, checkResult{Item: "Cargo", Status: "缺失", Detail: err.Error()})
	} else {
		out = append(out, checkResult{Item: "Cargo", Status: "OK", Detail: runToolVersion(cargoPath, "--version") + "  (" + cargoPath + ")", OK: true})
	}
	// Git(必需)
	if gitPath, err := exec.LookTool("git"); err != nil {
		out = append(out, checkResult{Item: "Git", Status: "缺失", Detail: err.Error(), Required: true})
	} else {
		out = append(out, checkResult{Item: "Git", Status: "OK", Detail: runToolVersion(gitPath, "--version"), OK: true, Required: true})
	}
	// 可用内存(信息项;低于阈值时 hx build 会拒绝,doctor 只标警告)
	if freeMB, err := memguard.FreeMemMB(); err != nil {
		out = append(out, checkResult{Item: "可用内存", Status: "警告", Detail: "探测失败:" + err.Error()})
	} else {
		threshold := uint64(memguard.DefaultThresholdMB)
		status, ok := "OK", true
		if freeMB < threshold {
			status, ok = "警告", false
		}
		out = append(out, checkResult{Item: "可用内存", Status: status,
			Detail: fmt.Sprintf("%d MB(构建拒绝阈值 %d MB)", freeMB, threshold), OK: ok})
	}
	return out
}

// runToolVersion 运行工具的版本命令,取合并输出首行;失败给占位说明。
func runToolVersion(path string, args ...string) string {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	c := stdexec.CommandContext(ctx, path, args...)
	out, err := c.CombinedOutput()
	line := firstLine(string(out))
	if err != nil {
		if line != "" {
			return line // java -version 之类把版本写在 stderr,照常展示
		}
		return "(版本探测失败:" + err.Error() + ")"
	}
	return line
}

// mavenVersionFromPath 从 wrapper dists 的目录名提取版本(如
// .../apache-maven-3.10.0-bin/... → 3.10.0);提取不到返回空串。
// 不运行 mvn -version:省一次 JVM 启动,doctor 只报位置与推得版本。
func mavenVersionFromPath(p string) string {
	m := regexp.MustCompile(`apache-maven-([0-9]+(?:\.[0-9]+)*)`).FindStringSubmatch(filepath.ToSlash(p))
	if len(m) < 2 {
		return ""
	}
	return m[1]
}

func firstLine(s string) string {
	s = strings.TrimSpace(s)
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		s = s[:i]
	}
	return strings.TrimRight(s, "\r")
}

func printDoctorTable(results []checkResult) {
	const itemW, statusW = 10, 8
	fmt.Println("hx 环境体检")
	fmt.Println(strings.Repeat("-", 60))
	fmt.Println(padCell("检查项", itemW) + padCell("状态", statusW) + "详情")
	fmt.Println(strings.Repeat("-", 60))
	for _, r := range results {
		fmt.Println(padCell(r.Item, itemW) + padCell(r.Status, statusW) + r.Detail)
	}
	fmt.Println(strings.Repeat("-", 60))
	okN, missN, warnN := summaryCounts(results)
	fmt.Printf("汇总:共 %d 项,通过 %d,缺失 %d,警告 %d\n", len(results), okN, missN, warnN)
}

// summaryCounts 纯函数:通过=OK 行数;缺失=非 OK 且 Required;警告=其余非 OK。
func summaryCounts(results []checkResult) (okN, missN, warnN int) {
	for _, r := range results {
		switch {
		case r.OK:
			okN++
		case r.Required:
			missN++
		default:
			warnN++
		}
	}
	return
}

// doctorExitErr 必需项缺失 → 退出码 2(环境缺失契约,同 seed hx 蓝本)。
func doctorExitErr(results []checkResult) error {
	var missing []string
	for _, r := range results {
		if !r.OK && r.Required {
			missing = append(missing, r.Item)
		}
	}
	if len(missing) == 0 {
		return nil
	}
	return envErr("环境体检未通过,缺失必需项:%s(明细见上表)", strings.Join(missing, ", "))
}
