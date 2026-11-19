package tasks

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	hermitixorbithttp "hermitix-orbit/tool/pkg/http"
)

// dbCheckFound 自测（S-15）：found=true 记通过 / found=false **记失败**（不是静默）/
// id<=0 不发请求（上游创建已失败，不叠加失败项）。
func TestDbCheckFoundAssertsRowPresence(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"code":0,"data":{"found":true,"row":{"id":7}}}`))
	}))
	defer srv.Close()

	c := &Checks{client: hermitixorbithttp.NewClient(5 * time.Second), base: srv.URL}
	c.dbCheckFound("缺陷", "defect", 7)
	for _, row := range c.rows {
		if !row.ok {
			t.Fatalf("found=true 不该有失败项：%s / %s", row.label, row.detail)
		}
	}
}

func TestDbCheckFoundFailsWhenRowMissing(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"code":0,"data":{"found":false,"row":null}}`))
	}))
	defer srv.Close()

	c := &Checks{client: hermitixorbithttp.NewClient(5 * time.Second), base: srv.URL}
	c.dbCheckFound("缺陷", "defect", 7)
	failed := 0
	for _, row := range c.rows {
		if !row.ok {
			failed++
		}
	}
	if failed == 0 {
		t.Fatal("found=false 必须记失败项——「接口回了 id 但库里没行」正是要抓的静默失败")
	}
}

func TestDbCheckFoundSkipsWhenUpstreamFailed(t *testing.T) {
	requests := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests++
		_, _ = w.Write([]byte(`{"code":0,"data":{"found":true}}`))
	}))
	defer srv.Close()

	c := &Checks{client: hermitixorbithttp.NewClient(5 * time.Second), base: srv.URL}
	c.dbCheckFound("缺陷", "defect", 0)
	if requests != 0 {
		t.Fatal("id<=0（上游创建已失败）不应再发请求")
	}
	if len(c.rows) > 0 {
		for _, row := range c.rows {
			if !row.ok {
				t.Fatalf("上游失败跳过时不该有失败项：%s / %s", row.label, row.detail)
			}
		}
	}
}
