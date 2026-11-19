package tasks

import (
	"testing"
)

// 前端接口**作用域判定**（S-230）的自测。
//
// 这些是「判据」不是「实现细节」：判据错了会漏报（真问题没抓出来）或多报（噪声淹没真问题），
// 两者的症状都很难从外面看出来，故必须钉住。
//
// **护栏必须真的能抓到问题**——第一版只比路径不看方法，清单里 `POST /artifacts`
// 会把「删掉 `GET /artifacts` 声明」这种漏登记兜住 ⇒ 护栏形同虚设。
// 下面这组用例就是防那个的。

// route 一条路由的简写（测试里构造用）。
//
// 项目级路由的**裸路径**由 `normalizeProjectPath` 推出——与运行时一致。
func route(method, path string, platform bool) routeTemplate {
	return routeTemplate{
		method:   method,
		raw:      path,
		bare:     normalizeProjectPath(path),
		platform: platform,
	}
}

// routeBare 直接指定裸路径（用于构造「字面相同」这类**不经归一化**的路由）。
func routeBare(method, bare string, platform bool) routeTemplate {
	return routeTemplate{method: method, raw: bare, bare: bare, platform: platform}
}

// TestScopeMatchExact 精确命中优先。
func TestScopeMatchExact(t *testing.T) {
	routes := []routeTemplate{
		route("GET", "/api/v1/artifacts", true),
		route("POST", "/api/v1/artifacts", true),
		route("GET", "/api/v1/projects/{projectSlug}/{workType}/scenarios", false),
	}
	// 平台级精确命中
	p, j, amb := matchScope("/api/v1/artifacts", "GET", routes)
	if !p || j || amb {
		t.Fatalf("平台级精确命中失败：platform=%v project=%v ambiguous=%v", p, j, amb)
	}
	// 项目级（归一化后）
	p, j, amb = matchScope("/api/v1/scenarios", "GET", routes)
	if p || !j || amb {
		t.Fatalf("项目级命中失败：platform=%v project=%v ambiguous=%v", p, j, amb)
	}
}

// TestScopeMethodMismatch 方法不匹配 ⇒ 命不中。
//
// **这是「护栏形同虚设」的防线**：只看路径的话，清单里 `POST /artifacts`
// 会把「删掉 `GET /artifacts` 声明」这种漏登记兜住。
func TestScopeMethodMismatch(t *testing.T) {
	routes := []routeTemplate{
		route("POST", "/api/v1/artifacts", true),
	}
	p, j, amb := matchScope("/api/v1/artifacts", "GET", routes)
	if p || j || amb {
		t.Fatalf("方法不匹配时不该命中：platform=%v project=%v ambiguous=%v", p, j, amb)
	}
}

// TestScopeTemplateMatch 模板匹配：清单 `{id}` 段匹配前端的具体值。
func TestScopeTemplateMatch(t *testing.T) {
	routes := []routeTemplate{
		route("GET", "/api/v1/artifacts/{id}/download", true),
	}
	p, j, _ := matchScope("/api/v1/artifacts/42/download", "GET", routes)
	if !p || j {
		t.Fatalf("模板匹配失败：platform=%v project=%v", p, j)
	}
}

// TestScopeTemplateVsTemplate 前端模板字面量（`{var}`）对清单模板（`{id}`）。
func TestScopeTemplateVsTemplate(t *testing.T) {
	routes := []routeTemplate{
		route("GET", "/api/v1/ops/runs/{runId}", true),
	}
	p, j, _ := matchScope("/api/v1/ops/runs/{var}", "GET", routes)
	if !p || j {
		t.Fatalf("模板对模板匹配失败：platform=%v project=%v", p, j)
	}
}

// TestScopePlatformPreferred 精确命中平台级时，项目级那边不算歧义。
//
// **归一化撞车 ≠ 歧义**：本仓允许「同一个处理器两种入口」——
// 如 `PolicyProfileList` 同时挂在平台级 `/api/v1/policies` 与项目级
// `/api/v1/projects/{slug}/{type}/policies` 上，靠 `ctx.project` 有无区分。
// 前端只调裸路径、宿主平台级优先 ⇒ 裸路径永远打平台级那条 ⇒ 不是歧义。
func TestScopePlatformPreferred(t *testing.T) {
	routes := []routeTemplate{
		route("GET", "/api/v1/policies", true),
		route("GET", "/api/v1/projects/{projectSlug}/{workType}/policies", false),
	}
	p, j, amb := matchScope("/api/v1/policies", "GET", routes)
	if !p || amb {
		t.Fatalf("平台级应优先且归一化撞车不算歧义：platform=%v project=%v ambiguous=%v", p, j, amb)
	}
}

// TestScopeAmbiguity **字面相同**的双注册 ⇒ 歧义（两条路由抢同一个请求）。
//
// 与「归一化撞车」不同：这里项目级那条的**裸路径本身就是** `/api/v1/policies`
// （不是 `/api/v1/projects/…/policies`）⇒ 两条路由抢同一个裸路径请求。
func TestScopeAmbiguity(t *testing.T) {
	routes := []routeTemplate{
		routeBare("GET", "/api/v1/policies", true),
		routeBare("GET", "/api/v1/policies", false),
	}
	p, j, amb := matchScope("/api/v1/policies", "GET", routes)
	if !p || !j || !amb {
		t.Fatalf("字面相同应判为歧义：platform=%v project=%v ambiguous=%v", p, j, amb)
	}
}

// TestNormalizeProjectPath 项目级路径归一化成前端调的裸路径。
func TestNormalizeProjectPath(t *testing.T) {
	cases := map[string]string{
		"/api/v1/projects/{projectSlug}/{workType}/scenarios":     "/api/v1/scenarios",
		"/api/v1/projects/{projectSlug}/{workType}/scenarios/42":  "/api/v1/scenarios/42",
		"/api/v1/projects/{projectSlug}/{workType}/executions/{id}/report": "/api/v1/executions/{id}/report",
	}
	for in, want := range cases {
		if got := normalizeProjectPath(in); got != want {
			t.Fatalf("归一化 %s：期望 %s，实际 %s", in, want, got)
		}
	}
	// 平台级路径原样返回
	if got := normalizeProjectPath("/api/v1/artifacts"); got != "/api/v1/artifacts" {
		t.Fatalf("平台级路径不应被归一化，实际 %s", got)
	}
}

// TestEndsWithVarSegment 末段变量判定。
func TestEndsWithVarSegment(t *testing.T) {
	if !endsWithVarSegment("/api/v1/executions/{var}/{var}") {
		t.Fatal("末段 {var} 应判定为变量段")
	}
	if endsWithVarSegment("/api/v1/executions/{var}/report") {
		t.Fatal("末段是固定词就不该算变量段")
	}
}

// TestHasRouteInFamily 前缀族判定（末段变量时的放宽口径）。
func TestHasRouteInFamily(t *testing.T) {
	routes := []routeTemplate{
		route("POST", "/api/v1/executions/{id}/report-doc", false),
		route("POST", "/api/v1/executions/{id}/tuning-report", false),
	}
	if !hasRouteInFamily("/api/v1/executions/{var}/{var}", "POST", routes) {
		t.Fatal("同前缀族里有同方法路由，应放行")
	}
	// 方法不同 ⇒ 不放行
	if hasRouteInFamily("/api/v1/executions/{var}/{var}", "DELETE", routes) {
		t.Fatal("方法不匹配时不该放行")
	}
}

// TestNormalizeMethod 前端调用名 → HTTP 方法。
func TestNormalizeMethod(t *testing.T) {
	cases := map[string]string{
		"get": "GET", "post": "POST", "put": "PUT", "patch": "PATCH",
		"del": "DELETE", "delete": "DELETE", "upload": "POST", "stream": "GET",
	}
	for in, want := range cases {
		if got := normalizeMethod(in); got != want {
			t.Fatalf("方法归一化 %s：期望 %s，实际 %s", in, want, got)
		}
	}
}

// TestScopeCheckPassesOnRepo 仓库现状必须全绿（这条检查自己不能有假阳性）。
func TestScopeCheckPassesOnRepo(t *testing.T) {
	result := checkFrontendAPIScope()
	if !result.Passed {
		t.Fatalf("作用域检查在仓库现状下应通过，实际：%s", result.Detail)
	}
}
