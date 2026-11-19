// Package fixtures 加载冒烟用的**测试数据**（与 config 的配置分层）。
//
// 三层分离：
//
//	config/    配置：地址、端口、工具链、门禁——「怎么跑」
//	fixtures/  数据：账号、固件、场景——「用什么数据跑」
//	代码       逻辑：断言与流程——「怎么算过」
//
// 同一份 YAML 被 Go 与 Python 两套冒烟共用，消除双写。
package fixtures

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
)

// Account 是一个冒烟账号。
//
// 口令双轨：优先环境变量 PasswordEnv，取不到再落 PasswordFallback。
// CI 注入真口令、本地开发用兜底值，两处都不用改代码。
type Account struct {
	Username         string `yaml:"username"`
	PasswordEnv      string `yaml:"passwordEnv"`
	PasswordFallback string `yaml:"passwordFallback"`
	// PasswordLiteral 是 YAML 里显式写的 password 字段（最后兜底）
	PasswordLiteral string   `yaml:"password"`
	Nickname        string   `yaml:"nickname"`
	Email           string   `yaml:"email"`
	Roles           []string `yaml:"roles"`
	Department      string   `yaml:"department"`
}

// Password 取生效口令：环境变量优先，兜底值其次，最后是显式 password 字段。
func (a Account) Password() string {
	if a.PasswordEnv != "" {
		if v := os.Getenv(a.PasswordEnv); v != "" {
			return v
		}
	}
	// 未显式给 passwordEnv 时按约定推导：HERMITIX_PW_<USERNAME 大写，连字符转下划线>
	if a.PasswordFallback == "" && a.PasswordLiteral == "" {
		derived := "HERMITIX_PW_" + strings.ToUpper(strings.ReplaceAll(a.Username, "-", "_"))
		if v := os.Getenv(derived); v != "" {
			return v
		}
	}
	if a.PasswordFallback != "" {
		return a.PasswordFallback
	}
	return a.PasswordLiteral
}

// LockProbe 是登录失败锁定探针（故意用不存在的账号）。
type LockProbe struct {
	Username string `yaml:"username"`
	Password string `yaml:"password"`
}

// Accounts 是 accounts.yaml 的形状。
type Accounts struct {
	Admin     Account   `yaml:"admin"`
	Accounts  []Account `yaml:"accounts"`
	LockProbe LockProbe `yaml:"lockProbe"`
	Seed      []Account `yaml:"seed"`
}

// Data 是全部测试数据（当前只含账号；entities / scenarios 由 Python 侧与
// Go 侧按需直接读 YAML 键，避免过早抽象）。
type Data struct {
	Accounts Accounts
	dir      string
}

// Load 从 dir（默认 "fixtures"）载入测试数据。
// 目录不存在时返回空 Data（不报错）——让调用方决定是否必须有数据。
func Load(dir string) (*Data, error) {
	if dir == "" {
		dir = filepath.Join("tools", "fixtures")
	}
	data := &Data{dir: dir}
	if !isDir(dir) {
		return data, nil
	}
	text, err := os.ReadFile(filepath.Join(dir, "accounts.yaml"))
	if err != nil {
		if os.IsNotExist(err) {
			return data, nil
		}
		return nil, err
	}
	accounts, err := parseAccounts(string(text))
	if err != nil {
		return nil, err
	}
	data.Accounts = accounts
	return data, nil
}

// Account 按用户名取冒烟账号；找不到返回 false。
func (d *Data) Account(username string) (Account, bool) {
	for _, a := range d.Accounts.Accounts {
		if a.Username == username {
			return a, true
		}
	}
	return Account{}, false
}

// Admin 取平台管理员账号。
func (d *Data) Admin() Account {
	return d.Accounts.Admin
}

// LockProbe 取登录锁定探针账号。
func (d *Data) LockProbe() LockProbe {
	return d.Accounts.LockProbe
}

func isDir(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.IsDir()
}

// String 便于调试输出。
func (d *Data) String() string {
	return fmt.Sprintf("fixtures{dir=%s, accounts=%d}", d.dir, len(d.Accounts.Accounts))
}
