package tasks

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	hermitixorbithttp "hermitix-orbit/tool/pkg/http"
)

// listRows 的自测（S-212）。
//
// 这条助手存在的原因：平台各域的**列表接口形状不统一**——`users` 回 `{list,total}`，
// ops / mock / perf 的执行记录回**裸数组**。写死一种形状，迟早在别的域上炸：
// S-212 实测里 perf 批次按 `{list:[]}` 取执行列表，撞上裸数组 → 类型断言 panic，
// 整个批次后半段（结论 / 停止 / 批量 / 复现 / 报告）全跑不到。
//
// 所以这里钉三件事：① 两种形状都取得到同样的行；② 取不到形状时**记失败**而不是
// 静默当空列表（静默会把「后端回错」伪装成「列表为空」，把真错误埋在中间）；
// ③ 后端回错误（data 为 null）时同样报失败。
func TestListRowsAcceptsBothListShapes(t *testing.T) {
	cases := []struct {
		name string
		body string
	}{
		{"对象形状 {list:[...]}", `{"code":0,"data":{"list":[{"id":1,"name":"a"}],"total":1}}`},
		{"裸数组形状 [...]", `{"code":0,"data":[{"id":1,"name":"a"}]}`},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.Header().Set("Content-Type", "application/json")
				_, _ = w.Write([]byte(tc.body))
			}))
			defer srv.Close()

			c := &Checks{client: hermitixorbithttp.NewClient(5 * time.Second), base: srv.URL}
			rows := c.listRows("GET /x", "/x")

			if len(rows) != 1 {
				t.Fatalf("取到 %d 行，期望 1 行（body=%s）", len(rows), tc.body)
			}
			if numberValue(rows[0]["id"]) != 1 {
				t.Fatalf("行内容不对：%v", rows[0])
			}
			// 取到了行 = 断言通过，不该有失败项
			for _, row := range c.rows {
				if !row.ok {
					t.Fatalf("不该有失败项：%s / %s", row.label, row.detail)
				}
			}
		})
	}
}

// 取不到形状 → **记失败**（不是 panic，也不是静默返回空）。
func TestListRowsFailsWhenShapeIsNotAList(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		// 后端回错：data 为 null（真实成因＝SQL 报错，如列不存在）
		_, _ = w.Write([]byte(`{"code":1007,"message":"Unknown column","data":null}`))
	}))
	defer srv.Close()

	c := &Checks{client: hermitixorbithttp.NewClient(5 * time.Second), base: srv.URL}
	rows := c.listRows("GET /x", "/x")

	if rows != nil {
		t.Fatalf("期望 nil 行，拿到 %v", rows)
	}
	failed := 0
	for _, row := range c.rows {
		if !row.ok {
			failed++
		}
	}
	if failed == 0 {
		t.Fatal("形状取错时必须有失败项——否则「后端回错」会被伪装成「列表为空」")
	}
}
