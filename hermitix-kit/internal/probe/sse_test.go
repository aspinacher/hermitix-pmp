package probe

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

// httptest 起真实 SSE 服务:推 3 帧,每帧 flush(流式语义)。
func TestSSECapturesFrames(t *testing.T) {
	frames := "data: 帧1\n\n" + "data: 帧2\n\n" + "data: 帧3\n\n"
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Accept") != "text/event-stream" {
			t.Errorf("Accept 头不符:%q", r.Header.Get("Accept"))
		}
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(200)
		for _, f := range strings.SplitAfter(frames, "\n\n") {
			if f == "" {
				continue
			}
			_, _ = w.Write([]byte(f))
			w.(http.Flusher).Flush()
		}
	}))
	defer srv.Close()

	out := t.TempDir() + "/frames.txt"
	n, err := SSE(context.Background(), srv.URL, out)
	if err != nil {
		t.Fatalf("SSE 失败:%v", err)
	}
	if n != int64(len(frames)) {
		t.Fatalf("字节数不符:%d != %d", n, len(frames))
	}
	b, _ := os.ReadFile(out)
	if string(b) != frames {
		t.Fatalf("落盘内容不符:%q", b)
	}
}

// 到点即停:服务端一直推,客户端 ctx 超时,应当正常返回且留下部分帧。
func TestSSEDeadlineStops(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(200)
		flusher := w.(http.Flusher)
		for i := 0; i < 100; i++ {
			_, _ = w.Write([]byte("data: tick\n\n"))
			flusher.Flush()
			time.Sleep(30 * time.Millisecond)
		}
	}))
	defer srv.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 150*time.Millisecond)
	defer cancel()
	out := t.TempDir() + "/partial.txt"
	n, err := SSE(ctx, srv.URL, out)
	if err != nil {
		t.Fatalf("到点停止不应报错:%v", err)
	}
	if n == 0 {
		t.Fatal("到点时应已收到若干字节")
	}
}

func TestSSENon200(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "nope", http.StatusNotFound)
	}))
	defer srv.Close()
	if _, err := SSE(context.Background(), srv.URL, t.TempDir()+"/x.txt"); err == nil {
		t.Fatal("非 200 应当报错")
	}
}

func TestSSEUnreachable(t *testing.T) {
	// 关掉的服务端端口:连接失败要报错,而不是静默 0 字节
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	url := srv.URL
	srv.Close()
	if _, err := SSE(context.Background(), url, t.TempDir()+"/x.txt"); err == nil {
		t.Fatal("连不上应当报错")
	}
}
