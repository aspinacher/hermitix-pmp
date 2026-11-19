package jdk

import "testing"

// versionTail 必须吃下 Temurin 的构建号后缀命名（jdk-25.0.5+8）。
// 回归：2026-11-18 功能验证门实测，'+' 令解析失败 → ~/.jdks 的 JDK25 被静默跳过，
// 自动选级落到 Program Files 的 MS JDK21，mvn 编译 release 25 直接失败。
func TestVersionTail(t *testing.T) {
	cases := []struct{ name, want string }{
		{"jdk-25.0.5+8", "25.0.5"},
		{"jdk-21.0.13.21-hotspot", "21.0.13.21"},
		{"graalvm-ce-25.0.2", "25.0.2"},
		{"openjdk-17", "17"},
		{"jdk-25", "25"},
		{"not-a-jdk", ""},
	}
	for _, c := range cases {
		if got := versionTail(c.name); got != c.want {
			t.Errorf("versionTail(%q) = %q, 想 %q", c.name, got, c.want)
		}
	}
}
