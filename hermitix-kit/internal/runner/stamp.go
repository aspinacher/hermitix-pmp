// stamp:源码与构建产物的新旧比对(蓝本 hx-stamp)。
// 存在理由:「刚跑的是新代码还是旧产物」这个判断太容易出错,而它决定后续所有结论的真假;
// 产物过期以结构化结果告知,由调用方决定退出码(蓝本约定:过期退 1)。
package runner

import (
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

// StampResult 新旧比对结果(--json 直接序列化)。
type StampResult struct {
	Root      string `json:"root"`
	NewestSrc string `json:"newestSrc"` // RFC3339Nano;空串 = 没找到 .java
	Jar       string `json:"jar"`       // 最新 jar 的改动时间;空串 = 没找到 jar
	JarPath   string `json:"jarPath,omitempty"`
	Stale     bool   `json:"stale"`
	DriftSecs int    `json:"driftSecs"`        // 源码领先产物的秒数
	Reason    string `json:"reason,omitempty"` // stale 的原因说明
}

// Stamp 比对项目根下最新 .java 与 target/*.jar 的时间。
// jar 缺失视为过期(先构建才有得验);排除 target/.git/bin/.tmp 目录。
func Stamp(root string) StampResult {
	res := StampResult{Root: filepath.ToSlash(root)}
	src, err := newestJavaMtime(root)
	if err != nil {
		res.Stale = true
		res.Reason = err.Error()
		return res
	}
	res.NewestSrc = src.Format(time.RFC3339Nano)
	jarTime, jarPath, err := jarMtime(root)
	if err != nil {
		res.Stale = true
		res.Reason = err.Error()
		return res
	}
	res.Jar = jarTime.Format(time.RFC3339Nano)
	res.JarPath = filepath.ToSlash(jarPath)
	if jarTime.Before(src) {
		res.Stale = true
		res.DriftSecs = int(src.Sub(jarTime).Seconds())
		res.Reason = "产物比源码旧——现在验证的是旧代码"
	}
	return res
}

// newestJavaMtime 项目根下最新 .java 的改动时间(跳过产物与版本库目录)。
func newestJavaMtime(root string) (time.Time, error) {
	var newest time.Time
	err := filepath.Walk(root, func(p string, info os.FileInfo, err error) error {
		if err != nil {
			return nil // 读不到的子树跳过,不中断
		}
		if info.IsDir() {
			switch info.Name() {
			case "target", ".git", "bin", ".tmp", "node_modules":
				return filepath.SkipDir
			}
			return nil
		}
		if strings.HasSuffix(p, ".java") {
			if m := info.ModTime(); m.After(newest) {
				newest = m
			}
		}
		return nil
	})
	if err != nil {
		return newest, err
	}
	if newest.IsZero() {
		return newest, os.ErrNotExist
	}
	return newest, nil
}

// jarMtime target/*.jar 中最新者(含 shaded/original——都是构建产物,同批生成)。
func jarMtime(root string) (time.Time, string, error) {
	matches, err := filepath.Glob(filepath.Join(root, "target", "*.jar"))
	if err != nil || len(matches) == 0 {
		return time.Time{}, "", os.ErrNotExist
	}
	sort.Strings(matches)
	var best time.Time
	var bestPath string
	for _, m := range matches {
		if info, e := os.Stat(m); e == nil && info.ModTime().After(best) {
			best = info.ModTime()
			bestPath = m
		}
	}
	if best.IsZero() {
		return time.Time{}, "", os.ErrNotExist
	}
	return best, bestPath, nil
}
