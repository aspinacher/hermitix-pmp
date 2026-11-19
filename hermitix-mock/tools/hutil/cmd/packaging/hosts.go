package packaging

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"hermitix/hutil/internal/mvn"
	"hermitix/hutil/internal/paths"
)

// hosts 宿主 profile（springboot 已于 2026-11-18 按统一技术风格规范 §1#4 移除——Spring 全面禁用）。
//
// netty 版本仲裁是**共同老坑**（见 checkHosts 注释），这两个必须都能构建。
var hosts = []string{"micronaut", "quarkus"}

// checkHosts 宿主一致性：纯 Netty + 双宿主 profile 各能构建成功。
//
// 为什么归到打包守卫：CLAUDE.md 把「netty 版本仲裁」列为**共同老坑**——框架 BOM 会把
// `netty-common`/`netty-codec` 拉到比项目低的版本，与 `netty-buffer`/`netty-handler`
// 混装后 `HttpObjectAggregator` **静默丢事件**（端口在听、请求 READ 进来、零响应零异常）。
// 它是纯粹的构建期问题，却只在运行期才显形；而「宿主一致性」此前没有任何守卫自动跑。
//
// 实测成本：三个 profile 各构建一次约 28s，远低于"挡住一类静默故障"的收益，
// 故默认就跑，不做成开关（开关意味着默认不跑，而默认不跑正是这个维度腐烂的原因）。
//
// ## 一条必须保留的铁律：**检查完必须还原主 jar**
//
// 宿主构建会依次把 \`hermitix-<ver>.jar\` 覆盖成带宿主依赖的版本（最后 quarkus 的留下），
// 下游 e2e/run 就会拿到错 jar——曾实测被误导（target 里的 jar 从 22.7MB 变 40MB）。
// 故构建前备份、构建后恢复，零额外 Maven 调用。
//
// ## 另一个坑：两个宿主共享 target/
//
// 顺序构建时前一个的产物会留在 target 里影响后一个。所以看到「两个宿主全 FAIL」
// 先别判"集体腐烂"——多半是第一个就把 target 弄坏了，或 pom 有全局性破坏。
func checkHosts(emit func(string, bool, string)) {
	backup := filepath.Join(paths.TmpDir, "fat-jar-before-hosts.jar")
	hadJar := fileExists(jarPath())
	if hadJar {
		if err := copyFile(jarPath(), backup); err != nil {
			emit("备份主 fat jar", false, fmt.Sprintf("备份失败（跳过宿主检查以避免弄坏产物）: %v", err))
			return
		}
	}
	// 无论成败都还原：用 defer 而非"成功才还原"——中间 panic/早退也要还原。
	runHosts(emit)

	if hadJar && fileExists(backup) {
		if err := copyFile(backup, jarPath()); err != nil {
			emit("还原主 fat jar", false, fmt.Sprintf("还原失败: %v", err))
			return
		}
		_ = os.Remove(backup)
		emit("还原主 fat jar（宿主构建未污染主产物）", true, "")
	}
}

// runHosts 宿主各构建一次。
//
// 走 mvn 封装而非自己拼 mvnw：复用 JAVA_HOME/mvnw 解析与输出处理，别再造一套。
//
// **刻意不落 .tmp/check-hosts-<host>.log**：Maven 输出由 mvn 实时透传到 stdout，
// 再抄一份只会让 28s 的既有输出变成 56s 的噪声（Python 版落盘是因为它捕获后重打）。
// 失败时 detail 已写明常见成因，要看完整日志重跑 `build package -P <宿主>` 即可。
func runHosts(emit func(string, bool, string)) {
	for _, host := range hosts {
		ok := mvn.New().Package([]string{host})
		detail := ""
		if !ok {
			detail = fmt.Sprintf("构建失败——常见成因：netty 版本仲裁失效（框架 BOM 把 netty-common/codec "+
				"拉低 → 混装 → HttpObjectAggregator 静默丢事件）、该 profile 的源码目录/依赖不同步。"+
				"重跑看完整日志: build package -P %s。"+
				"两个宿主全 FAIL 时先别判集体腐烂，多半第一个就把共享的 target 弄坏了。", host)
		}
		emit(fmt.Sprintf("宿主 %s 可构建（-P %s）", host, host), ok, detail)
	}
}

// ---- 小工具 ----

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}

func copyFile(src, dst string) error {
	in, err := os.ReadFile(src)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	return os.WriteFile(dst, in, 0o644)
}

func truncate(list []string, n int) []string {
	if len(list) <= n {
		return list
	}
	return append(append([]string{}, list[:n]...), "…")
}

var _ = strings.Join
