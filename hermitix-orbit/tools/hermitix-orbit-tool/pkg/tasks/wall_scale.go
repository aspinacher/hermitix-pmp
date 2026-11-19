package tasks

import (
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// wall_scale：便签墙**规模化**实测（T-20 切片 4 由 Python 版等价迁移）。
//
// 单个作用域灌 1000+ 便签墙（画布）、单墙灌 1000+ 便签，量时间与载荷。验证三件事：
// ① 后端扛不扛得住（建墙/建便签耗时）；② 列表接口全量返回的耗时与行数；
// ③ 单墙 1000 便签的列表耗时。浏览器侧渲染检查另跑 browser_smoke。
type wallScaleTask struct{}

func (wallScaleTask) Run(opts []config.Option) error { return runWallScale(nil) }
func (wallScaleTask) RunWith(opts []config.Option, args []string) error { return runWallScale(args) }
func (wallScaleTask) Desc() string { return "便签墙规模化实测：1000+ 画布 / 单墙 1000+ 便签" }

func init() { Register("wall_scale", wallScaleTask{}) }

func runWallScale(args []string) error {
	base := strings.TrimRight(flagOr(args, "--base", "http://localhost:8080"), "/")
	canvases := flagIntOr(args, "--canvases", 1000)
	notes := flagIntOr(args, "--notes", 1000)
	keep := false
	for _, a := range args {
		if a == "--keep" {
			keep = true
		}
	}

	if !seedEnsureAdmin(base) {
		return fmt.Errorf("登录失败（管理员自动注册失败？）")
	}
	token := seedLogin(base, envOr("ADMIN_USER", "admin"), envOr("ADMIN_PASSWORD", "Admin@123456"))
	if token == "" {
		return fmt.Errorf("登录失败")
	}
	c := &seedClient{base: base, token: token}

	slug := fmt.Sprintf("wall-scale-%d", time.Now().Unix())
	c.post("/api/v1/systems", map[string]any{"name": "压测-" + slug, "code": slug})
	c.post("/api/v1/projects", map[string]any{"name": "压测-" + slug, "slug": slug,
		"systemCode": slug, "visibility": "PRIVATE"})
	p := "/api/v1/projects/" + slug + "/functional"

	report.Header(fmt.Sprintf("灌 %d 个便签墙（画布）", canvases))
	started := time.Now()
	for i := 0; i < canvases; i++ {
		resp := c.post(p+"/canvases", map[string]any{"name": fmt.Sprintf("墙-%04d", i)})
		if codeOf(resp) != 0 {
			return fmt.Errorf("第 %d 个画布创建失败：%v", i, resp["message"])
		}
		if (i+1)%200 == 0 {
			fmt.Printf("  … %d/%d（%.1fs）\n", i+1, canvases, time.Since(started).Seconds())
		}
	}
	canvasElapsed := time.Since(started)
	fmt.Printf("[info] %d 个画布建完：%.1fs（均 %.0f ms/个）\n",
		canvases, canvasElapsed.Seconds(), float64(canvasElapsed.Milliseconds())/float64(canvases))

	report.Header("列全部画布（页面页签要一次渲染的量）")
	started = time.Now()
	listArr, _ := seedDataOf(c.get(p + "/canvases")).([]any)
	listElapsed := time.Since(started)
	kb := 0
	if b, err := json.Marshal(listArr); err == nil {
		kb = len(b) / 1024
	}
	fmt.Printf("[info] 列表返回 %d 行：%d ms（载荷 %d KB）\n", len(listArr), listElapsed.Milliseconds(), kb)

	report.Header(fmt.Sprintf("往第一个墙里灌 %d 张便签", notes))
	firstCanvas := ""
	if len(listArr) > 0 {
		if m, ok := listArr[0].(map[string]any); ok {
			firstCanvas, _ = m["id"].(string)
		}
	}
	started = time.Now()
	for i := 0; i < notes; i++ {
		resp := c.post(p+"/notes", map[string]any{
			"content": fmt.Sprintf("压测便签-%04d", i), "color": "yellow",
			"x": (i % 20) * 240, "y": (i / 20) * 150, "w": 220, "h": 140, "canvasId": firstCanvas})
		if codeOf(resp) != 0 {
			return fmt.Errorf("第 %d 张便签创建失败：%v", i, resp["message"])
		}
		if (i+1)%200 == 0 {
			fmt.Printf("  … %d/%d（%.1fs）\n", i+1, notes, time.Since(started).Seconds())
		}
	}
	notesElapsed := time.Since(started)
	fmt.Printf("[info] %d 张便签建完：%.1fs（均 %.0f ms/张）\n",
		notes, notesElapsed.Seconds(), float64(notesElapsed.Milliseconds())/float64(notes))

	report.Header("列单墙 1000 便签")
	started = time.Now()
	rows, _ := seedDataOf(c.get(p + "/notes?canvas=" + firstCanvas)).([]any)
	notesListElapsed := time.Since(started)
	kb2 := 0
	if b, err := json.Marshal(rows); err == nil {
		kb2 = len(b) / 1024
	}
	fmt.Printf("[info] 单墙列表返回 %d 行：%d ms（载荷 %d KB）\n", len(rows), notesListElapsed.Milliseconds(), kb2)

	report.Header("结论（浏览器侧的渲染检查另跑 browser_smoke / 手工）")
	fmt.Printf("  画布 %d 个：建 %.1fs，列 %d ms\n", canvases, canvasElapsed.Seconds(), listElapsed.Milliseconds())
	fmt.Printf("  便签 %d 张：建 %.1fs，列 %d ms\n", notes, notesElapsed.Seconds(), notesListElapsed.Milliseconds())
	fmt.Println("  判定参考：列 < 2s 可用；页签一次渲染 1000 个需要虚拟化（见 NoteWall 后续项）")

	if !keep {
		report.Header("清理（删项目，级联清数据）")
		page := seedDataOf(c.get("/api/v1/projects"))
		var projs []any
		switch t := page.(type) {
		case []any:
			projs = t
		case map[string]any:
			projs, _ = t["list"].([]any)
		}
		deleted := false
		for _, row := range projs {
			if m, ok := row.(map[string]any); ok && m["slug"] == slug {
				id := ""
				switch v := m["id"].(type) {
				case string:
					id = v
				case float64:
					id = strconv.FormatFloat(v, 'f', -1, 64)
				}
				if id != "" {
					c.del("/api/v1/projects/" + id)
					fmt.Printf("[info] 已删压测项目 %s\n", slug)
					deleted = true
				}
			}
		}
		if !deleted {
			report.Info("未找到压测项目 %s（可能分页里没有；手工删即可）", slug)
		}
	}
	return nil
}

func codeOf(payload map[string]any) int {
	if code, ok := payload["code"].(float64); ok {
		return int(code)
	}
	return -1
}

// flagIntOr 从任务参数里取整型标志。
func flagIntOr(args []string, name string, def int) int {
	for i, a := range args {
		if a == name && i+1 < len(args) {
			if n, err := strconv.Atoi(args[i+1]); err == nil {
				return n
			}
		}
	}
	return def
}
