package gobuild

import (
	"slices"
	"testing"
)

func TestParallelismDefaultAndOverride(t *testing.T) {
	t.Setenv("HERMITSIM_GO_PARALLELISM", "")
	if got := Parallelism(); got != 2 {
		t.Fatalf("缺省并行度 = %d, 要 2", got)
	}
	t.Setenv("HERMITSIM_GO_PARALLELISM", "4")
	if got := Parallelism(); got != 4 {
		t.Fatalf("覆盖后并行度 = %d, 要 4", got)
	}
	for _, bad := range []string{"0", "-1", "abc", "999"} {
		t.Setenv("HERMITSIM_GO_PARALLELISM", bad)
		if got := Parallelism(); got != 2 {
			t.Fatalf("非法值 %q 应回落缺省 2, 实得 %d", bad, got)
		}
	}
}

func TestGoTestArgs(t *testing.T) {
	got := GoTestArgs("./...")
	want := []string{"test", "-timeout", "10m", "./..."}
	if !slices.Equal(got, want) {
		t.Fatalf("GoTestArgs = %v, 要 %v", got, want)
	}
}

// Env 必须带上两道限并发变量——这是 L1 护栏的本体（退化成普通环境即失守）。
func TestEnvCarriesCaps(t *testing.T) {
	t.Setenv("HERMITSIM_GO_PARALLELISM", "3")
	env := Env()
	if !slices.Contains(env, "GOFLAGS=-p=3") {
		t.Fatalf("Env 缺 GOFLAGS=-p=3: %v", env)
	}
	if !slices.Contains(env, "GOMAXPROCS=3") {
		t.Fatalf("Env 缺 GOMAXPROCS=3: %v", env)
	}
}
