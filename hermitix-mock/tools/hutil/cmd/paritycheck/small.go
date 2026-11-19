package paritycheck

import (
	"bytes"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"time"
)

// errNotApplicable = 本分支不适用（exit 3，与 check_lang 同约定）。
var errNotApplicable = errors.New("not applicable on this branch")

func mkdirAll(p string) error { return os.MkdirAll(p, 0o755) }

func writeFile(p, content string) error {
	return os.WriteFile(p, []byte(content), 0o644)
}

func rmAll(p string) error { return os.RemoveAll(p) }

func run(name string, args ...string) (string, error) {
	cmd := exec.Command(name, args...)
	out, err := cmd.CombinedOutput()
	return string(out), err
}

func tail(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[len(s)-n:]
}

func joinPath(elem ...string) string { return filepath.Join(elem...) }

func secs(f float64) time.Duration { return time.Duration(f * float64(time.Second)) }

func maxInt(a, b int) int {
	if b > a {
		return b
	}
	return a
}

type bytesBuffer = bytes.Buffer
