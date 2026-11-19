package tasks

import (
	"encoding/csv"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// llm_template：读 Prompt 模板 → 渲染 → 调 mock 模型 → 把用量写进 CSV。
//
// 这是「规范执行建议·先行验证」的演示：调用大模型前先把提示词按项目模板渲染好、
// 把用量与中文业务备注记下来，事后能复盘每一次调用花了什么。
// 模型本身是本地 mock（本任务不联网、不引 SDK），换真模型只改 mockModel 一处。
type llmTemplateTask struct{}

func (llmTemplateTask) Run(opts []config.Option) error { return runLLMTemplate(opts, nil) }

func (llmTemplateTask) RunWith(opts []config.Option, args []string) error {
	return runLLMTemplate(opts, args)
}

func (llmTemplateTask) Desc() string {
	return "渲染 Prompt 模板并写用量日志（本地 mock）"
}

func init() { Register("llm_template", llmTemplateTask{}) }

// usageHeader 用量日志表头（含中文业务备注列——没有这一列就说不清「为什么调」）。
var usageHeader = []string{"timestamp", "model", "tokens", "cost", "operation_desc"}

func runLLMTemplate(opts []config.Option, args []string) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}

	template := flagOr(args, "--template", "v1.0_summarize_report.txt")
	desc := flagOr(args, "--desc", "演示调用")
	vars := varPairs(args)

	report.Header("Prompt 模板演示")
	templatePath := filepath.Join(RepoRoot(), "docs", "05_开发指南", "提示词", template)
	raw, err := os.ReadFile(templatePath)
	if err != nil {
		return fmt.Errorf("模板不存在或读不到：%s", templatePath)
	}

	prompt, err := renderTemplate(string(raw), vars)
	if err != nil {
		return err
	}

	response, tokens := mockModel(prompt)
	usageLog := usageLogPath(cfg)
	if err := recordUsage(usageLog, "mock-llm-v1", tokens, desc); err != nil {
		return err
	}

	report.Info("模板：%s", relToRoot(templatePath))
	report.Info("变量：%v", vars)
	report.Info("输出：%s", response)
	report.Info("用量：%d tokens 已写入 %s", tokens, relToRoot(usageLog))
	return nil
}

// usageLogPath 用量日志路径（来自 llm.usageLog，可换项目改配置）。
func usageLogPath(cfg *config.Config) string {
	p := cfg.LLM.UsageLog
	if p == "" {
		p = "logs/llm_usage.csv"
	}
	if filepath.IsAbs(p) {
		return p
	}
	return filepath.Join(RepoRoot(), p)
}

// renderTemplate 把 {name} 占位符替换成变量值。
//
// 与 Python 版同口径：替换完还残留 `{...}` 就报错并列出未提供的占位符名——
// 静默留下占位符会让模型收到半句话，比直接失败更难查。
func renderTemplate(text string, vars map[string]string) (string, error) {
	out := text
	for k, v := range vars {
		out = strings.ReplaceAll(out, "{"+k+"}", v)
	}
	leftovers := map[string]bool{}
	for _, token := range strings.Split(out, "{")[1:] {
		if i := strings.Index(token, "}"); i >= 0 {
			leftovers[token[:i]] = true
		}
	}
	if len(leftovers) > 0 {
		names := make([]string, 0, len(leftovers))
		for k := range leftovers {
			names = append(names, k)
		}
		sort.Strings(names)
		return "", fmt.Errorf("模板存在未替换的占位符：%v", names)
	}
	return out, nil
}

// mockModel 本地 mock 模型：按字符数估算 token，回固定格式结果。
func mockModel(prompt string) (string, int) {
	tokens := len(prompt) / 4
	if tokens < 1 {
		tokens = 1
	}
	return fmt.Sprintf("[mock-llm-v1] 已处理 %d 字提示词", len(prompt)), tokens
}

// recordUsage 追加一行用量记录；文件不存在时先写表头。
func recordUsage(path, model string, tokens int, desc string) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	_, statErr := os.Stat(path)
	isNew := os.IsNotExist(statErr)

	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o644)
	if err != nil {
		return err
	}
	defer func() { _ = f.Close() }()

	w := csv.NewWriter(f)
	defer w.Flush()
	if isNew {
		if err := w.Write(usageHeader); err != nil {
			return err
		}
	}
	cost := float64(tokens) * 0.000002
	return w.Write([]string{
		time.Now().Format("2006-01-02 15:04:05"),
		model,
		strconv.Itoa(tokens),
		strconv.FormatFloat(cost, 'f', 6, 64),
		desc,
	})
}

// ---------- 参数小工具 ----------

// flagOr 取 `--key value` / `--key=value`，缺省用 fallback。
func flagOr(args []string, name, fallback string) string {
	for i := 0; i < len(args); i++ {
		a := args[i]
		switch {
		case a == name && i+1 < len(args):
			return args[i+1]
		case strings.HasPrefix(a, name+"="):
			return strings.TrimPrefix(a, name+"=")
		}
	}
	return fallback
}

// varPairs 收集所有 --var k=v。
func varPairs(args []string) map[string]string {
	out := map[string]string{}
	for i := 0; i < len(args); i++ {
		switch {
		case args[i] == "--var" && i+1 < len(args):
			putPair(out, args[i+1])
			i++
		case strings.HasPrefix(args[i], "--var="):
			putPair(out, strings.TrimPrefix(args[i], "--var="))
		}
	}
	return out
}

func putPair(out map[string]string, kv string) {
	if k, v, ok := strings.Cut(kv, "="); ok {
		out[k] = v
	}
}
