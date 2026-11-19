package loadtest

import (
	"math"
	"sort"
	"sync"
	"time"
)

// phaseResult 一个阶段的测量结果。
type phaseResult struct {
	latencies []time.Duration // 每线程的延迟汇总
	errors    int             // 错误次数（不是失败的线程数）
	elapsed   time.Duration   // 有效用时（各进程取最大）
}

// runPhase 跑一个阶段：起 concurrency 个 goroutine，各自独立连接，循环到截止时间。
//
// **用 goroutine 而非"每线程一进程"**：Go 没有 GIL，一个进程内数千 goroutine
// 即可产生足够负载；这也避开了 Python 版"多进程摊并发"的复杂度。
//
// **driver 断连后重连、不记整线程失败**（与 Python 版同口径）：一次断连只记
// 一次 error，然后重建 driver 继续——否则网络抖动会被放大成"整个线程报废"。
func runPhase(target string, port int, path string, concurrency int, seconds float64) phaseResult {
	if concurrency <= 0 || seconds <= 0 {
		return phaseResult{}
	}
	deadline := time.Now().Add(time.Duration(seconds * float64(time.Second)))

	var (
		mu   sync.Mutex
		lat  []time.Duration
		errs int
		wg   sync.WaitGroup
	)

	for i := 0; i < concurrency; i++ {
		wg.Add(1)
		go func(seq int) {
			defer wg.Done()
			d, err := newDriver(target, port, path, seq)
			if err != nil {
				mu.Lock()
				errs++
				mu.Unlock()
				return
			}
			defer d.close()

			var local []time.Duration
			localErr := 0
			for time.Now().Before(deadline) {
				t0 := time.Now()
				if e := d.roundtrip(); e != nil {
					localErr++
					d.close()
					if d, err = newDriver(target, port, path, seq); err != nil {
						break // 连不上就退出本线程（不再空转烧 CPU）
					}
					continue
				}
				local = append(local, time.Since(t0))
			}
			mu.Lock()
			lat = append(lat, local...)
			errs += localErr
			mu.Unlock()
		}(i)
	}
	wg.Wait()

	return phaseResult{latencies: lat, errors: errs, elapsed: time.Duration(seconds * float64(time.Second))}
}

// newDriver 工厂：按 target 造对应驱动。
func newDriver(target string, port int, path string, seq int) (driver, error) {
	switch target {
	case "http":
		return newHTTPDriver(port, path)
	case "tcp":
		return newTCPDriver(port, []byte("ping"))
	default: // mq
		return newMQDriver(port, seq)
	}
}

// percentile 线性插值分位（与 Python 版的 percentile 同口径）。
//
// 用已排序的切片；p ∈ [0,1]。
func percentile(sorted []time.Duration, p float64) time.Duration {
	if len(sorted) == 0 {
		return 0
	}
	if p <= 0 {
		return sorted[0]
	}
	if p >= 1 {
		return sorted[len(sorted)-1]
	}
	k := float64(len(sorted)-1) * p
	f := int(k)
	c := int(math.Min(float64(f+1), float64(len(sorted)-1)))
	if f == c {
		return sorted[f]
	}
	// **必须 Round 而不是截断**：直接 time.Duration(x.xxx) 会向零取整，
	// 9.1ms 的浮点值 9.099999… 被砍成 9.099999ms（实测与 Python 差 1µs 内但恒不等）。
	// 压测延迟是要拿来对拍的量，宁可用 Round 拿到与浮点运算一致的结果。
	frac := (k - float64(f)) * float64(sorted[c]-sorted[f])
	return sorted[f] + time.Duration(math.Round(frac))
}

// summarize 汇总一次测量。
type summary struct {
	n       int
	tps     float64
	errors  int
	p50     time.Duration
	p90     time.Duration
	p99     time.Duration
	min     time.Duration
	max     time.Duration
	avg     time.Duration
	elapsed time.Duration
}

func summarize(r phaseResult) summary {
	s := summary{n: len(r.latencies), errors: r.errors, elapsed: r.elapsed}
	if s.n == 0 {
		return s
	}
	sorted := append([]time.Duration{}, r.latencies...)
	sort.Slice(sorted, func(i, j int) bool { return sorted[i] < sorted[j] })
	s.p50 = percentile(sorted, 0.50)
	s.p90 = percentile(sorted, 0.90)
	s.p99 = percentile(sorted, 0.99)
	s.min = sorted[0]
	s.max = sorted[len(sorted)-1]
	var total time.Duration
	for _, d := range sorted {
		total += d
	}
	s.avg = total / time.Duration(s.n)
	if r.elapsed > 0 {
		s.tps = float64(s.n) / r.elapsed.Seconds()
	}
	return s
}
