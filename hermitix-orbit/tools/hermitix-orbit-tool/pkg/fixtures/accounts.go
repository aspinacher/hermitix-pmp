package fixtures

import (
	"fmt"
	"strings"
)

// parseAccounts 解析 accounts.yaml。
//
// 该文件形状固定（顶层键 + accounts/seed 两个**块列表**），故写一个专用迷你解析器，
// 不引外部 YAML 库。块列表项以 "- " 开头，其余为 "key: value"。
//
//	admin:
//	  username: admin
//	  passwordEnv: HERMITIX_ADMIN_PASSWORD
//	accounts:
//	  - username: qa01
//	    password: Qa@123456
//	    roles: []          ← 空列表
//	    roles: [QA_LEAD]   ← 行内列表
//
// 已知限制（够用）：不支持多行字符串、注释里的冒号、嵌套 map。
// 若将来 accounts.yaml 需要这些，改为引 gopkg.in/yaml.v3。
func parseAccounts(text string) (Accounts, error) {
	var (
		out     Accounts
		section string     // 当前顶层键
		cur     *Account   // 正在积累的列表项（nil 表示不在列表项里）
		curList *[]Account // cur 归属哪个列表
		lineNo  int
	)
	_ = lineNo

	flush := func() {
		if cur != nil && curList != nil {
			*curList = append(*curList, *cur)
		}
		cur = nil
		curList = nil
	}

	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimRight(raw, "\r")
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "#") {
			continue
		}

		// 列表项起点："  - username: qa01"
		if strings.HasPrefix(trimmed, "- ") || trimmed == "-" {
			flush()
			item := trimmed[1:]
			item = strings.TrimSpace(item)
			switch section {
			case "accounts":
				cur = &Account{}
				curList = &out.Accounts
			case "seed":
				cur = &Account{}
				curList = &out.Seed
			default:
				// 其它 section 下的列表项：跳过（当前文件没有）
				continue
			}
			// "- " 后面可能直接带第一个 "key: value"
			if item != "" {
				applyKV(cur, item)
			}
			continue
		}

		key, value, ok := splitKV(trimmed)
		if !ok {
			continue
		}

		// 顶层键（无缩进）→ 切换 section
		if !strings.HasPrefix(raw, " ") && !strings.HasPrefix(raw, "\t") {
			flush()
			section = key
			continue
		}

		// 列表项内的键
		if cur != nil {
			applyKV(cur, trimmed)
			continue
		}

		// 顶层 section 下的标量键（admin / lockProbe）
		switch section {
		case "admin":
			applyAdminKV(&out.Admin, key, value)
		case "lockProbe":
			applyLockProbeKV(&out.LockProbe, key, value)
		}
	}
	flush()

	return out, nil
}

// splitKV 切 "key: value"；value 去掉首尾空白、行尾注释与引号。无冒号返回 ok=false。
func splitKV(s string) (string, string, bool) {
	i := strings.Index(s, ":")
	if i < 0 {
		return "", "", false
	}
	return strings.TrimSpace(s[:i]), unquoteYAML(strings.TrimSpace(stripComment(s[i+1:]))), true
}

// stripComment 剥掉行尾注释：YAML 规定 `#` 前须有空白才是注释，
// 故 `[QA_LEAD]  # 说明` 的注释会被剥掉，而 `color: #1677ff` 里的 `#` 不会误伤。
func stripComment(s string) string {
	for i := 0; i < len(s); i++ {
		if s[i] == '#' && (i == 0 || s[i-1] == ' ' || s[i-1] == '\t') {
			return s[:i]
		}
	}
	return s
}

// applyKV 把 "key: value" 应用到 Account。
func applyKV(a *Account, kv string) {
	key, value, ok := splitKV(kv)
	if !ok {
		return
	}
	switch key {
	case "username":
		a.Username = value
	case "passwordEnv":
		a.PasswordEnv = value
	case "passwordFallback":
		a.PasswordFallback = value
	case "password":
		a.PasswordLiteral = value
	case "nickname":
		a.Nickname = value
	case "email":
		a.Email = value
	case "department":
		a.Department = value
	case "roles":
		a.Roles = parseInlineList(value)
	}
}

func applyAdminKV(a *Account, key, value string) {
	switch key {
	case "username":
		a.Username = value
	case "passwordEnv":
		a.PasswordEnv = value
	case "passwordFallback":
		a.PasswordFallback = value
	case "nickname":
		a.Nickname = value
	}
}

func applyLockProbeKV(p *LockProbe, key, value string) {
	switch key {
	case "username":
		p.Username = value
	case "password":
		p.Password = value
	}
}

// parseInlineList 解析行内列表：`[]` → 空；`[QA_LEAD]` → ["QA_LEAD"]；
// `[a, b]` → ["a","b"]。非行内列表返回 nil（当前文件用不到）。
func parseInlineList(v string) []string {
	v = strings.TrimSpace(v)
	if !strings.HasPrefix(v, "[") || !strings.HasSuffix(v, "]") {
		return nil
	}
	inner := strings.TrimSpace(v[1 : len(v)-1])
	if inner == "" {
		return []string{}
	}
	var out []string
	for _, part := range strings.Split(inner, ",") {
		part = unquoteYAML(strings.TrimSpace(part))
		if part != "" {
			out = append(out, part)
		}
	}
	return out
}

func unquoteYAML(s string) string {
	if len(s) >= 2 {
		if (s[0] == '"' && s[len(s)-1] == '"') || (s[0] == '\'' && s[len(s)-1] == '\'') {
			return s[1 : len(s)-1]
		}
	}
	return s
}

// 供将来扩展：把解析失败变成可见错误，而不是静默丢数据。
func parseErr(what string) error {
	return fmt.Errorf("fixtures: 解析 accounts.yaml 失败：%s", what)
}
