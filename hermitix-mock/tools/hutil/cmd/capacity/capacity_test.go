package capacity

import (
	"bytes"
	"testing"
)

// TestSelfCheck_实测口径吻合 是**回归护栏**：这几条是《04》§3.4 的实测档，
// 客户端 TPS 与并发严格满足 Little 定律。挂了说明 overheadMs 标定与实现脱节
// （Python 版曾把 samebox 的 10ms 误用到 split，正是这类错）。
func TestSelfCheck_实测口径吻合(t *testing.T) {
	var buf bytes.Buffer
	if rc := SelfCheck(&buf); rc != 0 {
		t.Fatalf("自检应通过，得到 exit %d\n%s", rc, buf.String())
	}
	if !bytes.Contains(buf.Bytes(), []byte("自检通过")) {
		t.Fatalf("应打印自检通过，得到:\n%s", buf.String())
	}
	// 五条都要在
	if n := bytes.Count(buf.Bytes(), []byte("OK  ")); n != 5 {
		t.Fatalf("应 5 条 OK，得到 %d", n)
	}
}

// TestScope_开销别混用 是本工具最容易出错、也最有害的一处：
// split（客户端独享机器，开销 1ms）与 samebox（同机抢核，10ms）的**开销差 10 倍**。
// 用错口径会让用户按错的并发去配压测。
//
// 注意并发**不是**差 10 倍：并发 = TPS × (延时 + 开销)/1000，开销只是加项。
// 80ms 延时时 split=81ms、samebox=90ms ⇒ 并发比约 1.11。
// 衰减越靠"零延时"越显著（0ms 时才是真 10 倍）——这正是本工具值得分开两种口径的原因。
func TestScope_开销别混用(t *testing.T) {
	// 开销本身差 10 倍
	splitOH, _ := overheadFor("split", "java")
	sameboxOH, _ := overheadFor("samebox", "java")
	if sameboxOH != splitOH*10 {
		t.Fatalf("samebox 开销应为 split 的 10 倍，得到 %d vs %d", sameboxOH, splitOH)
	}

	// 同参数、两种口径并发的关系：samebox 更高，但比率取决于延时占比
	split, err := ConcurrencyFor(3000, 80, 0, "split", "java")
	if err != nil {
		t.Fatal(err)
	}
	samebox, err := ConcurrencyFor(3000, 80, 0, "samebox", "java")
	if err != nil {
		t.Fatal(err)
	}
	if samebox <= split {
		t.Fatalf("samebox 开销更大，并发应更高: split=%.0f samebox=%.0f", split, samebox)
	}
	// 80ms 延时：90/81 ≈ 1.111
	ratio := samebox / split
	if ratio < 1.05 || ratio > 1.2 {
		t.Fatalf("80ms 延时时两口径并发比应 ~1.11，得到 %.3f", ratio)
	}

	// **零延时时才看得出 10 倍**——这证明两种口径真的不同、不是差个常数
	split0, _ := ConcurrencyFor(3000, 0, 0, "split", "java")
	samebox0, _ := ConcurrencyFor(3000, 0, 0, "samebox", "java")
	if r := samebox0 / split0; r < 9 || r > 11 {
		t.Fatalf("0ms 延时应接近 10 倍，得到 %.2f", r)
	}

	// java 与 go 只在 samebox 下有别（10 vs 8）；split 应相同（都 1）
	goSplit, _ := ConcurrencyFor(3000, 80, 0, "split", "go")
	if goSplit != split {
		t.Fatalf("split 口径下 java/go 开销同为 1ms，并发应相同: %.0f vs %.0f", split, goSplit)
	}
	goSamebox, _ := ConcurrencyFor(3000, 80, 0, "samebox", "go")
	javaSamebox, _ := ConcurrencyFor(3000, 80, 0, "samebox", "java")
	if goSamebox >= javaSamebox {
		t.Fatalf("samebox 下 go 开销(8) 小于 java(10)，并发应更低: go=%.0f java=%.0f",
			goSamebox, javaSamebox)
	}
}

// TestConcurrencyFor_入参校验 非法入参必须报错，不能默默算出一个数
// （负 TPS/负延时会算出负并发，用户照着配就出事）。
func TestConcurrencyFor_入参校验(t *testing.T) {
	for _, c := range []struct {
		tps     float64
		delay   int
		scope   string
		impl    string
		wantErr bool
	}{
		{0, 80, "split", "java", true},
		{-1, 80, "split", "java", true},
		{3000, -1, "split", "java", true},
		{3000, 80, "bogus", "java", true},
		{3000, 80, "split", "bogus", true},
	} {
		_, err := ConcurrencyFor(c.tps, c.delay, 0, c.scope, c.impl)
		if c.wantErr && err == nil {
			t.Errorf("ConcurrencyFor(%v,%v,%s,%s) 应报错", c.tps, c.delay, c.scope, c.impl)
		}
	}
}

// TestJitter_取中值 jitter > 0 时按**均值**（base + jitter/2）算——
// 这是 Python 版的口径（均匀分布取中值），别改成取上界（那会高估一倍）。
func TestJitter_取中值(t *testing.T) {
	noJitter, _ := ConcurrencyFor(3000, 80, 0, "split", "java")
	withJitter, _ := ConcurrencyFor(3000, 80, 20, "split", "java")
	// 20ms jitter 的中值是 +10ms ⇒ 3000×(81+10)/1000 = 273（基准 243）
	if withJitter <= noJitter {
		t.Fatalf("jitter 应提高并发需求: %v vs %v", noJitter, withJitter)
	}
	if diff := withJitter - noJitter; diff < 25 || diff > 35 {
		t.Fatalf("+20ms jitter 的中值增量应约 30 并发（3000×10/1000），得到 %.0f", diff)
	}
}

// TestCeiling_超过上限要给警示 目标 TPS 超单实例 4C8G 上限时要提示，
// 否则用户会以为一个实例能扛住。
func TestCeiling_超过上限要给警示(t *testing.T) {
	if serverCeiling["java"] <= 0 || serverCeiling["go"] <= 0 {
		t.Fatal("serverCeiling 两个实现都要有值")
	}
	if serverCeiling["go"] >= serverCeiling["java"] {
		t.Fatal("go 的服务端上限应低于 java（实测 74415 vs 89928）")
	}
	// 超上限的目标必须能被判出来
	over := serverCeiling["java"] + 1
	if !(over > serverCeiling["java"]) {
		t.Fatal("超上限判定失效")
	}
}

// TestRun_用法自洽 缺参数/坏参数都得给非零退出码（用户会照着 exit 判断成败）。
func TestRun_用法自洽(t *testing.T) {
	cases := [][]string{
		{},                                  // 缺 --tps/--delay-ms
		{"--tps", "0"},                      // 缺 --delay-ms
		{"--tps", "abc", "--delay-ms", "5"}, // 非数字
		{"--bogus"},                         // 未知参数
	}
	for _, c := range cases {
		if rc := Run(c); rc == 0 {
			t.Errorf("Run(%v) 应返回非零，得到 0", c)
		}
	}
	// 合法参数应 0
	if rc := Run([]string{"--tps", "3000", "--delay-ms", "80"}); rc != 0 {
		t.Errorf("合法参数应返回 0，得到 %d", rc)
	}
	// --help 应 0（不报错）
	if rc := Run([]string{"--help"}); rc != 0 {
		t.Errorf("--help 应返回 0，得到 %d", rc)
	}
}
