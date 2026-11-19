package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func writeFileFor(t *testing.T, path, content string) {
	t.Helper()
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
}

func writeSpecFor(t *testing.T, dir, spec string) string {
	t.Helper()
	p := filepath.Join(dir, "spec.json")
	if err := os.WriteFile(p, []byte(spec), 0o644); err != nil {
		t.Fatal(err)
	}
	return p
}

func TestApplyReplaceWithUnicodeAndNewlines(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileFor(t, file, "name: ming\n")
	spec := `[{"op":"replace","file":"` + filepath.ToSlash(file) +
		`","find":"ming","replace":"xin","expect":1}]`
	if code := run([]string{"apply", writeSpecFor(t, dir, spec)}); code != 0 {
		t.Fatalf("apply should pass, got %d", code)
	}
	got, _ := os.ReadFile(file)
	if !strings.Contains(string(got), "xin") {
		t.Fatalf("result wrong: %q", got)
	}
}

func TestApplyReplaceAlignsCrlf(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileFor(t, file, "a\r\nb\r\n")
	spec := `[{"op":"replace","file":"` + filepath.ToSlash(file) +
		`","find":"a\nb","replace":"x\ny","expect":1}]`
	if code := run([]string{"apply", writeSpecFor(t, dir, spec)}); code != 0 {
		t.Fatalf("apply should pass, got %d", code)
	}
	got, _ := os.ReadFile(file)
	if !strings.Contains(string(got), "x\r\ny") {
		t.Fatalf("CRLF should be kept: %q", got)
	}
}

func TestApplyExpectMismatchFailsWithoutWrite(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	writeFileFor(t, file, "x x x")
	spec := `[{"op":"replace","file":"` + filepath.ToSlash(file) +
		`","find":"x","replace":"y","expect":2}]`
	if code := run([]string{"apply", writeSpecFor(t, dir, spec)}); code != 2 {
		t.Fatalf("mismatch should fail, got %d", code)
	}
	got, _ := os.ReadFile(file)
	if string(got) != "x x x" {
		t.Fatalf("file must not change on failure: %q", got)
	}
}

func TestApplyAppendAndVerify(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "a.txt")
	spec := `[{"op":"append","file":"` + filepath.ToSlash(file) +
		`","text":"hello\n"},{"op":"verify","file":"` + filepath.ToSlash(file) +
		`","contains":"hello"}]`
	if code := run([]string{"apply", writeSpecFor(t, dir, spec)}); code != 0 {
		t.Fatalf("apply should pass, got %d", code)
	}
	got, _ := os.ReadFile(file)
	if !strings.Contains(string(got), "hello") {
		t.Fatalf("append wrong: %q", got)
	}
}
