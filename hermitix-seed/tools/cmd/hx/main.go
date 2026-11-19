// hx 一把梭入口：把「hx-run cli 子命令 …」简化成「hx 子命令 …」，
// 另提供 `hx demo` 一键跑通：建演示工作区 → 造数 → 核验 → 指出产物位置。
//
// 为什么需要它：hx-run 的第一段必须是目标（cli/serve），新用户总要先问
// 「cli 是什么、能不能不写」。对老手无所谓的两个词，是新手的第一道坎。
// 本命令只做「补默认目标 + 编排」，不复制 hx-run 的任何定位逻辑——
// 真正的启动仍由 hx-run 完成（JDK 25、UTF-8、jar/classpath 都归它管）。
//
// 用法：
//
//	hx demo [目录]          一键跑通（默认在 ./hermitix-seed-demo 建演示工作区）
//	hx run 脚本.groovy …    等价 hx-run cli run …（其它 CLI 子命令同理）
//	hx serve …              原样转发（这是 hx-run 的目标，不是 CLI 子命令）
//	hx --classpath run …    hx-run 的开关原样透传
package main

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"github.com/aspinacher/hermitix-seed/tools/internal/buildutil"
)

func main() {
	buildutil.ForceUtf8()

	args := os.Args[1:]
	if len(args) == 0 || args[0] == "help" || args[0] == "--help" || args[0] == "-h" {
		printUsage()
		if len(args) == 0 {
			os.Exit(2)
		}
		os.Exit(0)
	}
	if args[0] == "demo" {
		runDemo(args[1:])
		return // runDemo 自己决定退出码
	}
	exe := siblingExe()
	if exe == "" {
		buildutil.Die("找不到与 hx 同目录的 hx-run；先构建：" +
			"cd tools && go build -o bin/hx-run.exe ./cmd/hx-run")
	}
	os.Exit(buildutil.RunForward(
		append([]string{exe}, rewriteArgs(args)...), mustCwd(), nil))
}

// rewriteArgs 补默认目标：CLI 子命令前补 cli；serve/显式 cli/以 - 开头的
// 开关原样透传（前者本身就是 hx-run 的目标；开关由 hx-run 自己剥离）。
// 纯函数：单测直接喂参数对，不起子进程。
func rewriteArgs(args []string) []string {
	if len(args) == 0 {
		return args
	}
	first := args[0]
	if first == "cli" || first == "serve" || strings.HasPrefix(first, "-") {
		return args
	}
	return append([]string{"cli"}, args...)
}

// siblingExe 定位同目录的 hx-run 可执行文件；没有则空串。
//
// 不扫 PATH：tools/bin 是唯一发布点，PATH 上装了别处的旧版时，
// 「行为悄悄漂移」比「明确说找不到」更难排查。
func siblingExe() string {
	self, err := os.Executable()
	if err != nil {
		return ""
	}
	cand := filepath.Join(filepath.Dir(self), buildutil.ExeName("hx-run"))
	fi, err := os.Stat(cand)
	if err != nil || fi.IsDir() {
		return ""
	}
	return cand
}

// ---- demo：一键跑通 ----

// demo 脚本与工作区配置。字段类型、关联写法、输出端全部取自测试与 docs/22
// 的实跑样例——不引入任何「文档说有、代码没有」的写法（docs/26 的教训）。
const demoScript = `// hermitix-seed 演示脚本：两个实体，靠「第几条」行号关联。
// 同 --seed 重跑产物逐字节一致；把 rows 改大再试试 --shards 并行。
dataset("客户") {
    rows 5
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    output "客户表", sink: "csv", path: "{entity}.csv"
    // 同一实体多输出端：一趟生成同时写 CSV/XML/定长三种形态
    output "客户报文", sink: "xml", path: "{entity}.xml", root: "客户列表", record: "客户"
    // 定长：头/尾与正文各按各的行宽（不开 ownWidth 时头尾补齐到正文宽，向后兼容）
    output "定长表", sink: "fixed-file", path: "{entity}.txt", lineSep: "LF",
        columns: [
            [field: "custNo", at: 0, len: 8],
            [field: "name", at: 8, len: 20]
        ],
        trailer: [code: "T",
                  columns: [[value: "count", at: 1, len: 7, align: "right", pad: "0"]]]
}

dataset("订单") {
    rows 10
    field "orderNo", type: "seq", prefix: "OD", width: 12
    // 订单第 i 条 → 客户第 i mod 5 条（5 = 客户行数），跨实体取值不靠随机
    field "custId",  type: "ref", from: "客户", field: "custNo", by: "mod(5)"
    field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
    output "订单表", sink: "csv", path: "{entity}.csv"
    // 每行一单 PDF：抬头/单号/明细/防伪二维码/图章位（ASCII 版，中文需配 font）
    output "订单回单", sink: "statement-pdf", path: "receipts/{值:orderNo}.pdf",
        title: "E-RECEIPT", number: "orderNo", qr: "orderNo",
        seal: true, sealText: "SEAL", footer: "hermitix-seed demo"
}
`

const demoYaml = `# 工作区配置：encoding 是全局约定，同时管输出与字典/脚本怎么解码。
# 这里数据全 ASCII，UTF-8 即可；对接 GBK 存量系统时改成 GBK（连脚本一起存成 GBK）。
encoding: UTF-8
outputRoot: output
`

// runDemo 一键跑通。每一步都明说在做什么；子进程输出原样透传（本命令只编排，
// 不吞不译报错），并以子进程退出码退出，方便脚本化判断成败。
func runDemo(args []string) {
	dir := "hermitix-seed-demo"
	switch len(args) {
	case 0:
	case 1:
		if strings.HasPrefix(args[0], "-") {
			buildutil.Die("demo 不认识选项 %s（用法：hx demo [目录]）", args[0])
		}
		dir = args[0]
	default:
		buildutil.Die("demo 最多接受一个目录参数（用法：hx demo [目录]）")
	}

	files, err := scaffoldDemo(dir)
	if err != nil {
		buildutil.Die("%v", err)
	}
	fmt.Println("已创建演示工作区：")
	for _, f := range files {
		fmt.Println("  - " + f)
	}

	exe := siblingExe()
	if exe == "" {
		buildutil.Die("找不到与 hx 同目录的 hx-run；先构建：" +
			"cd tools && go build -o bin/hx-run.exe ./cmd/hx-run")
	}

	abs, err := filepath.Abs(dir)
	if err != nil {
		buildutil.Die("%v", err)
	}
	script := filepath.Join(abs, "scripts", "客户造数.groovy")

	fmt.Println("① 造数（首次没有 jar 会自动打包，稍等）...")
	if code := buildutil.RunForward([]string{exe, "cli", "run", script, "-w", abs},
		mustCwd(), nil); code != 0 {
		buildutil.Die("造数失败（退出码 %d，报错见上）。修正后重跑：hx demo %s", code, dir)
	}

	// 以「落盘的清单」为准，不解析 run 的人读输出——那是会随措辞漂移的契约。
	batch := newestBatchDir(filepath.Join(abs, "output"))
	if batch == "" {
		// run 返回 0 却找不到清单，正是「退出码 0 ≠ 产物对」（CLAUDE.md 坑 1）。
		// 宁可报出来让人对账，也不装作成功。
		buildutil.Die("造数返回 0，但在 %s 下找不到含 manifest.json 的批次目录——"+
			"产物与预期不符，请人工核对", filepath.ToSlash(filepath.Join(abs, "output")))
	}

	fmt.Println("② 核验（重算校验和比对清单）...")
	if code := buildutil.RunForward([]string{exe, "cli", "verify", batch},
		mustCwd(), nil); code != 0 {
		buildutil.Die("核验不通过（退出码 %d，明细见上）", code)
	}

	rel := relPath(batch, abs)
	fmt.Println("演示完成。产物：")
	for _, f := range listFilesUnder(batch, abs) {
		fmt.Println("  - " + f)
	}
	scriptRel := filepath.ToSlash(filepath.Join(dir, "scripts", "客户造数.groovy"))
	fmt.Printf(`下一步（都在 %s 里改着玩）：
  hx preview %s -n 2 -w %s    预览，不落盘
  hx run %s -w %s             改脚本后重跑（同种子逐字节一致）
  hx replay %s -w %s    按清单复现
`, dir, scriptRel, dir, scriptRel, dir, rel, dir)
	os.Exit(0)
}

// scaffoldDemo 建演示工作区。目录已存在工作区配置时拒绝——
// 绝不静默覆盖用户文件，那比建不出来糟糕得多。
func scaffoldDemo(dir string) ([]string, error) {
	yamlPath := filepath.Join(dir, "hermitix-seed.yaml")
	if _, err := os.Stat(yamlPath); err == nil {
		return nil, fmt.Errorf("目标目录已是工作区（存在 %s）；请换目录，或删掉后重试",
			filepath.ToSlash(yamlPath))
	}
	if err := os.MkdirAll(filepath.Join(dir, "scripts"), 0o755); err != nil {
		return nil, err
	}
	files := map[string]string{
		yamlPath: demoYaml,
		filepath.Join(dir, "scripts", "客户造数.groovy"): demoScript,
	}
	var created []string
	for path, content := range files {
		if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
			return nil, err
		}
		created = append(created, filepath.ToSlash(path))
	}
	sort.Strings(created)
	return created, nil
}

// newestBatchDir 在 output 根下找最新的含 manifest.json 的批次目录；没有则空串。
// 演示工作区是新建的，正常只会有一个批次；按修改时间取新只是为了稳。
func newestBatchDir(outputRoot string) string {
	var batches []string
	_ = filepath.Walk(outputRoot, func(p string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() || fi.Name() != "manifest.json" {
			return nil
		}
		batches = append(batches, filepath.Dir(p))
		return nil
	})
	if len(batches) == 0 {
		return ""
	}
	sort.Slice(batches, func(i, j int) bool {
		return modTime(batches[i]).After(modTime(batches[j]))
	})
	return batches[0]
}

func modTime(p string) time.Time {
	fi, err := os.Stat(p)
	if err != nil {
		return time.Time{}
	}
	return fi.ModTime()
}

// listFilesUnder 列出 root 下所有常规文件，显示为相对 base 的斜杠路径，稳定排序。
func listFilesUnder(root, base string) []string {
	var out []string
	_ = filepath.Walk(root, func(p string, fi os.FileInfo, err error) error {
		if err != nil || fi.IsDir() {
			return nil
		}
		out = append(out, relPath(p, base))
		return nil
	})
	sort.Strings(out)
	return out
}

// relPath 相对化显示；算不出就原样返回，绝不因此中断流程。
func relPath(p, base string) string {
	r, err := filepath.Rel(base, p)
	if err != nil {
		return filepath.ToSlash(p)
	}
	return filepath.ToSlash(r)
}

func mustCwd() string {
	wd, err := os.Getwd()
	if err != nil {
		buildutil.Die("取不到当前目录：%v", err)
	}
	return wd
}

func printUsage() {
	fmt.Print(`用法: hx <子命令> [参数...]     等价 hx-run cli <子命令> ...（cli 可省）
      hx demo [目录]           一键跑通：建演示工作区并造数、核验
      hx serve ...           Web 端（原样转发）
      cd desktop && cargo run  桌面端（Rust + GTK4，见 desktop/README.md）

常用:
  hx demo                                      先跑这个，马上看到产物
  hx run scripts/客户造数.groovy -w .          造数 → output/<批次目录>/
  hx preview scripts/客户造数.groovy -n 5 -w . 预览前 5 行，不落盘
  hx check scripts/客户造数.groovy -w .        校验脚本
  hx verify output/<批次目录>                  核验产物
  hx replay output/<批次目录> -w .             按清单复现

hx-run 的开关（--build / --classpath / --dry-run）原样透传。
`)
}
