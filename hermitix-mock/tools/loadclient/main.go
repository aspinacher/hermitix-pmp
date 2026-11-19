// loadclient 是不受 GIL 限制的 HTTP 压测客户端（纯 Go、零依赖、可离线）。
//
// 为什么单独造它：Python 多线程客户端受 GIL 限制，先在客户端侧饱和，报出的 TPS 是
// 「客户端给定并发下服务端的表现」，**测不到服务端上限**（P6 门槛判定就卡在这）。
// Go 的 goroutine + net/http 连接复用可以真正把被测挡板压到饱和。
//
// 用法:
//
//	loadclient -url http://127.0.0.1:11200/api/ping -c 64 -d 10 -w 2
//
// 输出: stdout 一行 JSON（供 tools/dev/load_test.py 解析），人类可读摘要打 stderr:
//
//	{"n":..,"errors":..,"s2xx":..,"s4xx":..,"s5xx":..,"elapsed_s":..,"tps":..,"p50_us":..,"p90_us":..,"p99_us":..,"min_us":..,"max_us":..,"avg_us":..}
//
// （n 只计**成功收到响应**的次数，含 4xx/5xx；errors 是传输级失败。503 大量出现 = 服务端脚本池满。）
package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"net/http"
	"os"
	"sort"
	"sync"
	"time"
)

type result struct {
	N        int64   `json:"n"`
	Errors   int64   `json:"errors"`
	S2xx     int64   `json:"s2xx"`
	S4xx     int64   `json:"s4xx"`
	S5xx     int64   `json:"s5xx"`
	ElapsedS float64 `json:"elapsed_s"`
	TPS      float64 `json:"tps"`
	P50      float64 `json:"p50_us"`
	P90      float64 `json:"p90_us"`
	P99      float64 `json:"p99_us"`
	Min      float64 `json:"min_us"`
	Max      float64 `json:"max_us"`
	Avg      float64 `json:"avg_us"`
}

func main() {
	url := flag.String("url", "", "被测 URL（如 http://127.0.0.1:11200/api/ping）")
	conc := flag.Int("c", 32, "并发：goroutine 数 = 同时进行的请求数")
	dur := flag.Float64("d", 10, "测量时长（秒）")
	warm := flag.Float64("w", 2, "预热时长（秒，不计入统计）")
	timeout := flag.Float64("timeout", 10, "单请求超时（秒）")
	flag.Parse()
	if *url == "" {
		fmt.Fprintln(os.Stderr, "必须给 -url")
		os.Exit(2)
	}
	if *conc < 1 {
		*conc = 1
	}

	durD := time.Duration(*dur * float64(time.Second))
	warmD := time.Duration(*warm * float64(time.Second))

	// 连接池按并发给足，避免 keep-alive 被反复重建（重建会让压测量到 TCP 握手而非服务端）。
	tr := &http.Transport{
		MaxIdleConns:        *conc * 2,
		MaxIdleConnsPerHost: *conc,
		MaxConnsPerHost:     *conc,
		IdleConnTimeout:     90 * time.Second,
		DisableCompression:  true,
	}
	client := &http.Client{Transport: tr, Timeout: time.Duration(*timeout * float64(time.Second))}
	defer tr.CloseIdleConnections()

	lat := make([][]int64, *conc)
	errs := make([]int64, *conc)
	s2 := make([]int64, *conc)
	s4 := make([]int64, *conc)
	s5 := make([]int64, *conc)

	var wg sync.WaitGroup
	for w := 0; w < *conc; w++ {
		wg.Add(1)
		go func(w int) {
			defer wg.Done()
			buf := make([]int64, 0, 8192)
			warmEnd := time.Now().Add(warmD)
			for time.Now().Before(warmEnd) {
				_, _ = doOnce(client, *url) // 预热：只压不记（建连/握手/服务端 JIT 都在这段完成）
			}
			recEnd := time.Now().Add(durD)
			for time.Now().Before(recEnd) {
				t0 := time.Now()
				code, err := doOnce(client, *url)
				if err != nil {
					errs[w]++
					continue
				}
				buf = append(buf, time.Since(t0).Nanoseconds())
				switch {
				case code >= 500:
					s5[w]++
				case code >= 400:
					s4[w]++
				default:
					s2[w]++
				}
			}
			lat[w] = buf
		}(w)
	}
	wg.Wait()

	var all []int64
	var total, errTotal, c2, c4, c5 int64
	for w := 0; w < *conc; w++ {
		all = append(all, lat[w]...)
		total += int64(len(lat[w]))
		errTotal += errs[w]
		c2 += s2[w]
		c4 += s4[w]
		c5 += s5[w]
	}
	sort.Slice(all, func(i, j int) bool { return all[i] < all[j] })

	elapsed := durD.Seconds()
	r := result{N: total, Errors: errTotal, S2xx: c2, S4xx: c4, S5xx: c5, ElapsedS: elapsed}
	if elapsed > 0 {
		r.TPS = float64(total) / elapsed
	}
	r.P50 = pct(all, 0.50)
	r.P90 = pct(all, 0.90)
	r.P99 = pct(all, 0.99)
	if len(all) > 0 {
		r.Min = float64(all[0]) / 1000.0
		r.Max = float64(all[len(all)-1]) / 1000.0
		var sum int64
		for _, v := range all {
			sum += v
		}
		r.Avg = float64(sum) / float64(len(all)) / 1000.0
	}

	out, _ := json.Marshal(r)
	fmt.Println(string(out))
	fmt.Fprintf(os.Stderr, "loadclient: n=%d errors=%d 2xx=%d 4xx=%d 5xx=%d tps=%.1f p50=%.2fms p99=%.2fms\n",
		r.N, r.Errors, r.S2xx, r.S4xx, r.S5xx, r.TPS, r.P50/1000.0, r.P99/1000.0)
}

func doOnce(client *http.Client, url string) (int, error) {
	req, err := http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		return 0, err
	}
	resp, err := client.Do(req)
	if err != nil {
		return 0, err
	}
	_, err = io.Copy(io.Discard, resp.Body)
	_ = resp.Body.Close()
	return resp.StatusCode, err
}

// pct 返回微秒分位（all 已排序）。
func pct(all []int64, p float64) float64 {
	if len(all) == 0 {
		return 0
	}
	k := float64(len(all)-1) * p
	f := int(k)
	c := f + 1
	if c >= len(all) {
		c = len(all) - 1
	}
	v := float64(all[f]) + (float64(all[c])-float64(all[f]))*(k-float64(f))
	return v / 1000.0
}
