package renameproject

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"hermitix/hutil/internal/paths"
)

// Spec 一次重命名的**全部派生名**——本文件是「以后改名只要一条命令」的核心：
// 命名规则只有这一处，改规则只改这里，不用翻遍全仓。
//
// ## 派生规则（对新项目名 hermitix-mock + 包 com.bb_docs.hermitix 的实况）
//
//	| 场景        | 旧                | 新                     | 规则                |
//	|-------------|-------------------|------------------------|---------------------|
//	| 包/模块路径 | com.bb_docs.hermitsim | com.bb_docs.hermitix | --pkg 指定          |
//	| 配置前缀    | hermitsim.        | hermitix.              | 包名末段            |
//	| 环境变量    | HERMITSIM_        | HERMITIX_              | 末段大写 + 下划线   |
//	| 类名前缀    | Hermitsim         | Hermitix               | 末段首字母大写      |
//	| Maven 工件  | hermitsim         | hermitix-mock          | **项目名全称**（带连字符）|
//	| jar 文件名  | hermitsim-1.0.0.jar | hermitix-mock-1.0.0.jar | 项目名 + 版本      |
//	| 展示名      | Hermitsim         | Hermitix Mock          | 项目名逐段大写      |
//
// 为什么工件/jar 用全称而包用短形：Java 包名不能带连字符（`hermitix-mock` 非法），
// 故包取末段短形；Maven artifactId / jar / 展示名没有这个限制，用全称。
type Spec struct {
	// 旧侧（从 pom 与源码树读出来，不必手敲）
	OldSlug  string // hermitsim（小写短形：路径/配置前缀/jar 名的组成部分）
	OldPkg   string // com.bb_docs.hermitsim
	OldCamel string // Hermitsim（类名前缀/展示名）
	OldEnv   string // HERMITSIM_（环境变量前缀）
	Version  string // 1.0.0（pom 的 version，用于 jar 名规则）

	// 新侧（CLI 给项目名 + 可选包名，其余全部派生）
	NewName    string // hermitix-mock（项目全称）
	NewPkg     string // com.bb_docs.hermitix
	NewSlug    string // hermitix
	NewCamel   string // Hermitix
	NewEnv     string // HERMITIX_
	NewDisplay string // Hermitix Mock
}

// pomPatterns 从 pom.xml（仓库根）读旧侧三元组。
var (
	pomArtifact = regexp.MustCompile(`(?m)^\s*<artifactId>([^<]+)</artifactId>`)
	pomVersion  = regexp.MustCompile(`(?m)^\s*<version>([^<]+)</version>`)
	pomGroup    = regexp.MustCompile(`(?m)^\s*<groupId>([^<]+)</groupId>`)
)

// ReadOld 从 pom 读旧项目规格（改名前跑一次即得「现在叫什么」）。
// 读不到就退回调用方给的默认值——不让一次读失败挡住改名（干跑输出里可见派生，
// 派错了使用者会先发现）。
func ReadOld(defSlug, defVersion string) Spec {
	pom := filepath.Join(paths.JavaDir, "pom.xml")
	raw, err := os.ReadFile(pom)
	if err != nil {
		return specFrom(defSlug, "", defVersion)
	}
	return parsePom(string(raw), defSlug, defVersion)
}

// parsePom 从 pom 文本解析旧侧（纯函数，便于单测——读文件那层不可测）。
// 取不到对应字段就用调用方给的默认值兜底。
func parsePom(text, defSlug, defVersion string) Spec {
	slug, pkg := defSlug, ""
	if m := pomArtifact.FindStringSubmatch(text); m != nil {
		slug = strings.TrimSpace(m[1])
	}
	if m := pomGroup.FindStringSubmatch(text); m != nil {
		g := strings.TrimSpace(m[1])
		// groupId 形如 com.bb_docs.hermitsim：整串即包根
		if g != "" {
			pkg = g
		}
	}
	ver := defVersion
	if m := pomVersion.FindStringSubmatch(text); m != nil {
		ver = strings.TrimSpace(m[1])
	}
	return specFrom(slug, pkg, ver)
}

// specFrom 用旧短形补全旧侧（包名缺省时按 com.bb_docs.<短形> 推）。
func specFrom(slug, pkg, version string) Spec {
	if pkg == "" {
		pkg = "com.bb_docs." + slug
	}
	return Spec{
		OldSlug:  slug,
		OldPkg:   pkg,
		OldCamel: upperFirst(slug),
		OldEnv:   strings.ToUpper(slug) + "_",
		Version:  version,
	}
}

// With 装填新侧并派生全部新名。pkg 传空则用 com.bb_docs.<项目名去连字符>。
func (s Spec) With(newName, newPkg string) Spec {
	newName = strings.TrimSpace(newName)
	if newPkg == "" {
		newPkg = "com.bb_docs." + stripHyphens(newName)
	}
	newSlug := lastSegment(newPkg)
	s.NewName = newName
	s.NewPkg = newPkg
	s.NewSlug = newSlug
	s.NewCamel = upperFirst(newSlug)
	s.NewEnv = strings.ToUpper(newSlug) + "_"
	s.NewDisplay = titleize(newName)
	return s
}

// lastSegment 取点分包名的末段（com.bb_docs.hermitix → hermitix）。
func lastSegment(pkg string) string {
	if i := strings.LastIndex(pkg, "."); i >= 0 && i+1 < len(pkg) {
		return pkg[i+1:]
	}
	return pkg
}

// stripHyphens 去连字符转小写（hermitix-mock → hermitixmock）。
func stripHyphens(s string) string {
	return strings.ToLower(strings.ReplaceAll(s, "-", ""))
}

// upperFirst 首字母大写（hermitix → Hermitix；其余字符原样）。
func upperFirst(s string) string {
	if s == "" {
		return s
	}
	return strings.ToUpper(s[:1]) + s[1:]
}

// titleize 逐段大写（hermitix-mock → Hermitix Mock）。
func titleize(s string) string {
	parts := strings.Split(s, "-")
	for i, p := range parts {
		parts[i] = upperFirst(p)
	}
	return strings.Join(parts, " ")
}

// String 一行摘要（干跑输出用——让使用者确认派生符合预期，再决定 --apply）。
func (s Spec) String() string {
	return strings.Join([]string{
		"项目名   " + s.OldSlug + "  ->  " + s.NewName,
		"包名     " + s.OldPkg + "  ->  " + s.NewPkg,
		"类前缀   " + s.OldCamel + "  ->  " + s.NewCamel,
		"配置前缀 " + s.OldSlug + ".  ->  " + s.NewSlug + ".",
		"环境变量 " + s.OldEnv + "  ->  " + s.NewEnv,
		"jar      " + s.OldSlug + "-" + s.Version + ".jar  ->  " + s.NewName + "-" + s.Version + ".jar",
		"展示名   " + s.OldCamel + "  ->  " + s.NewDisplay,
	}, "\n")
}
