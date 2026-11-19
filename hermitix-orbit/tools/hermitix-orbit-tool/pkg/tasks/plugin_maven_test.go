package tasks

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// T-11 收编：有 pom.xml 的插件目录 ⇒ 采纳 Maven 模块产物（最新者，跳过 -sources/-javadoc 附件）。
func TestAdoptMavenJarCopiesNewestProductJar(t *testing.T) {
	root := t.TempDir()
	pluginDir := filepath.Join(root, "artifact")
	if err := os.MkdirAll(filepath.Join(pluginDir, "target"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(pluginDir, "pom.xml"), []byte("<project/>"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(pluginDir, "target", "artifact-0.0.1.jar"), []byte("PRODUCT"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(pluginDir, "target", "artifact-0.0.1-sources.jar"), []byte("SOURCES"), 0o644); err != nil {
		t.Fatal(err)
	}
	out := filepath.Join(root, "out")
	got, err := adoptMavenJar(pluginDir, out)
	if err != nil {
		t.Fatalf("采纳失败: %v", err)
	}
	if filepath.Base(got) != "artifact.jar" {
		t.Fatalf("发布契约路径应为 <id>.jar，得到 %s", got)
	}
	data, err := os.ReadFile(got)
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "PRODUCT" {
		t.Fatalf("应采纳产物 jar 而非附件 jar，内容 = %q", string(data))
	}
}

// 模块产物缺失 ⇒ 明确报错并指路 mvn package（不静默、不回落旧组装——错误要能直接指导行动）。
func TestAdoptMavenJarMissingProductErrors(t *testing.T) {
	root := t.TempDir()
	pluginDir := filepath.Join(root, "artifact")
	if err := os.MkdirAll(pluginDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(pluginDir, "pom.xml"), []byte("<project/>"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, err := adoptMavenJar(pluginDir, filepath.Join(root, "out"))
	if err == nil {
		t.Fatal("模块产物缺失必须报错")
	}
	if !strings.Contains(err.Error(), "mvn package") {
		t.Fatalf("报错要指路 mvn package: %v", err)
	}
}
