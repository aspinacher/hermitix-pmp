package tasks

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// api_doc：从**运行时路由表**导出 OpenAPI 3 契约到 docs/openapi.json。
//
// 「实现即文档」——契约由服务自己导出，所以接口面永远不会与代码漂移。
// --check 只比对不写盘，供 CI 做契约漂移校验。
type apiDocTask struct{}

func (apiDocTask) Run(opts []config.Option) error { return runAPIDoc(opts, nil) }

func (apiDocTask) RunWith(opts []config.Option, args []string) error {
	return runAPIDoc(opts, args)
}

func (apiDocTask) Desc() string {
	return "从运行时路由表导出 OpenAPI 3 契约到 docs/openapi.json"
}

func init() { Register("api_doc", apiDocTask{}) }

func runAPIDoc(opts []config.Option, args []string) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	checkOnly := hasFlag(args, "--check")
	port := 18083

	// **护栏**：路由表来自运行时（跑的是 target/hermitix-orbit.jar + target/plugins/*.jar）。
	// 产物比清单旧时必须先拦——否则导出的是**旧路由表**，且**静默**（见函数注释）。
	if err := ensurePluginArtifactsFresh(); err != nil {
		return err
	}

	// 需要登录态：openapi.json 端点要令牌（它不是匿名探活）
	svc, err := startService(cfg, port, "api-doc")
	if err != nil {
		return err
	}
	defer svc.Stop()

	token, err := login(svc.base)
	if err != nil {
		return fmt.Errorf("登录失败（服务日志见 %s）: %w", svc.LogPath(), err)
	}

	report.Info("拉取运行时路由表…")
	code, body, err := http.NewClient(30*time.Second).GetRaw(svc.base+"/api/v1/system/openapi.json",
		map[string]string{"Authorization": "Bearer " + token})
	if err != nil {
		return err
	}
	if code != 200 {
		return fmt.Errorf("导出接口返回 HTTP %d（服务日志见 %s）", code, svc.LogPath())
	}
	body = strings.TrimSpace(body)
	if body == "" {
		return fmt.Errorf("导出内容为空（服务日志见 %s）", svc.LogPath())
	}

	// 落盘位置：docs/06_接口参考/openapi.json（与文档分类结构一致；`--task api_doc --check` 读同一路径比对）
	outPath := filepath.Join(RepoRoot(), "docs", "06_接口参考", "openapi.json")
	if checkOnly {
		existing, err := os.ReadFile(outPath)
		if err != nil {
			return fmt.Errorf("读取 %s 失败: %w", outPath, err)
		}
		if normalizeJSON(string(existing)) != normalizeJSON(body) {
			return fmt.Errorf("契约已漂移：%s 与运行时路由表不一致，请去掉 --check 重新生成并提交", outPath)
		}
		report.Info("契约一致（%s）", outPath)
		return nil
	}

	// 与 Python 版一致：两空格缩进落盘。契约文件是给人和 git diff 看的，
	// 单行 JSON 会让任何小改动都变成「16793 行全变」。
	var pretty bytes.Buffer
	if err := json.Indent(&pretty, []byte(body), "", "  "); err != nil {
		return fmt.Errorf("契约不是合法 JSON: %w", err)
	}
	pretty.WriteString("\n")

	if err := os.WriteFile(outPath, pretty.Bytes(), 0o644); err != nil {
		return fmt.Errorf("写入 %s 失败: %w", outPath, err)
	}
	report.Info("已写入 %s（%d 字节）", outPath, pretty.Len())
	return nil
}

// ensurePluginArtifactsFresh 确认**每个插件的产物不比它的清单旧**（`target/plugins/<id>.jar` vs
// `app/plugins/<id>/plugin.json`）。
//
// 为什么需要：api_doc 的路由表来自**运行时**——跑的是 `target/hermitix-orbit.jar` + `target/plugins/*.jar`。
// 改了 `plugin.json` 却没 `build_plugin` 时，导出的是**旧路由表**：已删的路由被写回文档、新加的漏掉，
// 而且**静默**（2026-11-04 实测踩到：删了三条路由，api_doc 却把旧的又写了回去）。这里提前拦下。
func ensurePluginArtifactsFresh() error {
	srcRoot := pluginSrcRoot()
	out := pluginsOutDir()
	dirs, err := pluginDirs(srcRoot)
	if err != nil {
		return err
	}
	for _, id := range dirs {
		manifest := filepath.Join(srcRoot, id, manifestName)
		jar := filepath.Join(out, id+".jar")
		jarInfo, statErr := os.Stat(jar)
		if statErr != nil {
			return fmt.Errorf("缺少插件产物 %s——先执行 --task build_plugin", relToRoot(jar))
		}
		srcInfo, statErr := os.Stat(manifest)
		if statErr != nil {
			continue
		}
		if srcInfo.ModTime().After(jarInfo.ModTime()) {
			return fmt.Errorf("插件 %s 的清单比产物旧：%s 晚于 %s——运行时路由表可能已过时（导出的契约会写错），"+
				"先执行 --task build_plugin", id, relToRoot(manifest), relToRoot(jar))
		}
	}
	return nil
}

// hasFlag 判断参数里是否给了某个开关（--check / --check=true）。
func hasFlag(args []string, name string) bool {
	for _, a := range args {
		if a == name || a == name+"=true" {
			return true
		}
	}
	return false
}

// normalizeJSON 归一化 JSON 文本（键序无关）供「漂移比对」用。
//
// 服务端每次导出的键序可能不同，直接比字符串会误报；这里解出来再按稳定顺序
// 重排。不引入第三方库：encoding/json 解到 map 后自行排序输出即可。
func normalizeJSON(s string) string {
	var doc any
	if err := json.Unmarshal([]byte(strings.TrimSpace(s)), &doc); err != nil {
		return strings.TrimSpace(s) // 不是合法 JSON 时退回原文比对
	}
	var b bytes.Buffer
	enc := json.NewEncoder(&b)
	enc.SetIndent("", "")
	_ = enc.Encode(canonicalize(doc))
	return strings.TrimSpace(b.String())
}

// canonicalize 把 map 的键排序，使同样内容的两份 JSON 排出同一串。
func canonicalize(v any) any {
	switch t := v.(type) {
	case map[string]any:
		keys := make([]string, 0, len(t))
		for k := range t {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		out := make(map[string]any, len(t))
		for _, k := range keys {
			out[k] = canonicalize(t[k])
		}
		return out
	case []any:
		out := make([]any, len(t))
		for i, e := range t {
			out[i] = canonicalize(e)
		}
		return out
	default:
		return v
	}
}
