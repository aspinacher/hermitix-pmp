package tasks

import (
	"crypto/hmac"
	"crypto/sha1"
	"encoding/base32"
	"encoding/binary"
	"fmt"
	"strconv"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
)

// 第三批业务断言：登录方式域——SSO、二步验证（TOTP）、图形验证码。
// 对齐 tools/scripts/tools/smoke_sso.py / smoke_totp.py / smoke_captcha.py。

// runAuthChecks 跑第三批（在缺陷批次之后）。
func runAuthChecks(c *Checks) {
	runSsoChecks(c)
	runTotpChecks(c)
	runCaptchaChecks(c)
}

// ---------- SSO ----------

func runSsoChecks(c *Checks) {
	report.Header("登录方式（SSO）")

	// 非法类型被拒
	bad := c.postExpect("POST /api/v1/login-providers（非法类型）", "/api/v1/login-providers",
		map[string]any{"type": c.entity("sso.invalidType"), "name": c.entity("sso.invalidName")}, 1001)

	// 登录方式 type 只保留通用协议（S-130 移除厂商预设）：这里用 **OAUTH2** 自填端点，
	// 而非写死 GITHUB——那正是 S-140 恒失败 2 项的原因（GITHUB 已不是合法 type）。
	provider := c.postExpect("POST /api/v1/login-providers", "/api/v1/login-providers", map[string]any{
		"type": "OAUTH2", "name": c.entity("sso.oauthName"),
		"clientId": c.entity("sso.oauthClientId"), "clientSecret": c.entity("sso.oauthClientSecret"),
		"authorizeUrl": c.entity("sso.oauthAuthorizeUrl"),
		"tokenUrl":     c.entity("sso.oauthTokenUrl"),
		"userinfoUrl":  c.entity("sso.oauthUserinfoUrl"),
	}, 0)
	pid := numberValue(provider["id"])
	c.truthy("登录方式：可新建（返回 id）", pid > 0, fmt.Sprintf("%v", provider))
	if pid <= 0 {
		return
	}
	_ = bad

	listed := c.expectList("GET /api/v1/login-providers", c.get("/api/v1/login-providers"), 0)
	row := findById(listed, pid)
	c.truthy("登录方式：读接口密钥**掩码**（不回声）",
		row["clientSecret"] == c.entity("sso.secretMask"), fmt.Sprintf("%v", row))

	// 登录页匿名取登录方式：只给 id/type/name/mode，无密钥
	public := c.expectList("GET /api/v1/auth/providers", c.getNoAuth("GET /api/v1/auth/providers", "/api/v1/auth/providers"), 0)
	entry := findById(public, pid)
	c.truthy("登录页可匿名取到登录方式（只给 id/type/name/mode，无密钥）",
		entry["type"] == "OAUTH2" && entry["mode"] == "REDIRECT" && entry["clientSecret"] == nil,
		fmt.Sprintf("%v", entry))

	// 授权端点：302 跳 IdP，带 state 与 redirect_uri（不能跟随重定向）
	status, location := c.probe(fmt.Sprintf("/api/v1/auth/sso/%d/authorize", pid))
	c.truthy("授权端点 302 跳到 IdP（带 state / redirect_uri）",
		status == 302 && strings.Contains(location, c.entity("sso.oauthAuthorizeUrl")) &&
			strings.Contains(location, "state=") && strings.Contains(location, "redirect_uri="),
		fmt.Sprintf("HTTP %d, Location=%s", status, location))

	// 回调：伪造 state → 302 回前端并带 error
	status2, location2 := c.probe(fmt.Sprintf("/api/v1/auth/sso/%d/callback?code=x&state=bogus", pid))
	c.truthy("回调 state 校验失败 → 回前端带 error",
		status2 == 302 && strings.Contains(location2, "error="),
		fmt.Sprintf("HTTP %d, Location=%s", status2, location2))

	// 编辑时 clientSecret 传掩码 = 保留原值
	c.putExpect("PUT /api/v1/login-providers/{id}", fmt.Sprintf("/api/v1/login-providers/%d", pid), map[string]any{
		"type": "OAUTH2", "name": c.entity("sso.oauthNameEdited"),
		"clientId": c.entity("sso.oauthClientId"), "clientSecret": c.entity("sso.secretMask"),
		"authorizeUrl": c.entity("sso.oauthAuthorizeUrl"),
		"tokenUrl":     c.entity("sso.oauthTokenUrl"),
		"userinfoUrl":  c.entity("sso.oauthUserinfoUrl"),
	}, 0)
	kept := findById(c.expectList("GET /api/v1/login-providers（改后）", c.get("/api/v1/login-providers"), 0), pid)
	c.truthy("编辑时密钥留空/****** = 保留原值",
		kept["name"] == c.entity("sso.oauthNameEdited") && kept["clientSecret"] == c.entity("sso.secretMask"),
		fmt.Sprintf("%v", kept))

	// LDAP 指向不可达地址：bind 预期失败（1001，不 500）——不断言，由下面 truthy 验
	ldap := c.postExpect("POST /api/v1/login-providers（LDAP）", "/api/v1/login-providers",
		map[string]any{"type": "LDAP", "name": c.entity("sso.ldapName"), "ldapUrl": c.entity("sso.ldapUrl")}, 0)
	lid := numberValue(ldap["id"])
	if lid > 0 {
		ldapLogin, err := c.client.PostJSON(c.base+fmt.Sprintf("/api/v1/auth/sso/%d/ldap", lid),
			map[string]any{"username": c.entity("sso.ldapUsername"), "password": c.entity("sso.ldapPassword")}, nil)
		result := EnvelopeView{RawBody: errText(err)}
		if err == nil {
			result = viewOf(ldapLogin)
		}
		c.truthy("LDAP 指向不可达目录：干净失败（1001，不 500）", result.Code == 1001,
			fmt.Sprintf("code=%d body=%s", result.Code, truncate(result.RawBody, 150)))
		_ = c.delExpect("DELETE /api/v1/login-providers/{id}（LDAP）", fmt.Sprintf("/api/v1/login-providers/%d", lid), 0)
	}

	_ = c.delExpect("DELETE /api/v1/login-providers/{id}", fmt.Sprintf("/api/v1/login-providers/%d", pid), 0)
	left := c.expectList("GET /api/v1/login-providers（删后）", c.get("/api/v1/login-providers"), 0)
	c.truthy("登录方式可删除（列表不含）", len(findById(left, pid)) == 0, fmt.Sprintf("剩余 %d 条", len(left)))
}

// ---------- 二步验证（TOTP） ----------

// totpCode 按 RFC 6238 算 6 位验证码（与后端 Totp 同算法）。
func totpCode(secretBase32 string, epoch int64) string {
	padded := secretBase32 + strings.Repeat("=", (8-len(secretBase32)%8)%8)
	key, err := base32.StdEncoding.WithPadding(base32.NoPadding).DecodeString(strings.TrimRight(padded, "="))
	if err != nil {
		// 后端用的是标准 Base32（含 padding），解码失败时退回带 padding 的解析
		key, err = base32.StdEncoding.DecodeString(padded)
		if err != nil {
			return "000000"
		}
	}
	counter := uint64(epoch / 30)
	var buf [8]byte
	binary.BigEndian.PutUint64(buf[:], counter)
	mac := hmac.New(sha1.New, key)
	_, _ = mac.Write(buf[:])
	digest := mac.Sum(nil)
	offset := digest[len(digest)-1] & 0x0F
	binary := binary.BigEndian.Uint32(digest[offset:offset+4]) & 0x7FFFFFFF
	return fmt.Sprintf("%06d", binary%1000000)
}

func runTotpChecks(c *Checks) {
	report.Header("二步验证（TOTP）")

	acct := c.account("totp-demo")
	username := acct.Username
	password := acct.Password()
	c.postExpect("POST /api/v1/users（totp-demo）", "/api/v1/users", map[string]any{
		"username": username, "password": password, "nickname": acct.Nickname, "roles": []any{},
	}, 0)

	login := c.postNoAuth("POST /api/v1/auth/login（totp-demo）", "/api/v1/auth/login",
		map[string]any{"username": username, "password": password})
	userToken := stringValue(login.Data["accessToken"])
	c.truthy("二步验证：专用账号可登录", userToken != "", fmt.Sprintf("code=%d", login.Code))
	if userToken == "" {
		return
	}

	setup := c.postWith(fmt.Sprintf("POST /api/v1/auth/totp/setup"), "/api/v1/auth/totp/setup",
		map[string]any{}, userToken)
	secret := stringValue(setup.Data["secret"])
	c.truthy("二步验证：生成密钥（含 otpauth 链接）",
		secret != "" && strings.HasPrefix(stringValue(setup.Data["otpauthUrl"]), "otpauth://"),
		fmt.Sprintf("%v", setup.Data))
	if secret == "" {
		return
	}

	epoch := time.Now().Unix()
	enabled := c.postWith("POST /api/v1/auth/totp/enable", "/api/v1/auth/totp/enable",
		map[string]any{"code": totpCode(secret, epoch)}, userToken)
	c.truthy("二步验证：验码启用", enabled.Data["enabled"] == true, fmt.Sprintf("%v", enabled.Data))

	// 登录不带码 → 提示补码（totpRequired）
	missing := c.postNoAuth("POST /api/v1/auth/login（不带码）", "/api/v1/auth/login",
		map[string]any{"username": username, "password": password})
	c.truthy("二步验证：登录要求一次性验证码", missing.Data["totpRequired"] == true,
		fmt.Sprintf("%v", missing.Data))

	good := totpCode(secret, time.Now().Unix())
	ok := c.postNoAuth("POST /api/v1/auth/login（带对码）", "/api/v1/auth/login",
		map[string]any{"username": username, "password": password, "totpCode": good})
	c.truthy("二步验证：正确验证码换取令牌", ok.Data["accessToken"] != nil, fmt.Sprintf("answer=%s", good))

	// 错码取 fixtures 配的；若与正确码偶合则换一个，否则「错误码被拒」会假失败
	wrong := c.entity("totp.wrongCode")
	if wrong == "" || wrong == good {
		wrong = "654321"
		if wrong == good {
			wrong = "111111"
		}
	}
	bad := c.probeLogin(map[string]any{"username": username, "password": password, "totpCode": wrong})
	c.truthy("二步验证：错误验证码被拒", bad.Code != 0, fmt.Sprintf("code=%d", bad.Code))

	off := c.postWith("POST /api/v1/auth/totp/disable", "/api/v1/auth/totp/disable",
		map[string]any{"code": totpCode(secret, time.Now().Unix())}, userToken)
	c.truthy("二步验证：验码停用", off.Data["enabled"] == false, fmt.Sprintf("%v", off.Data))

	plain := c.postNoAuth("POST /api/v1/auth/login（停用后）", "/api/v1/auth/login",
		map[string]any{"username": username, "password": password})
	c.truthy("二步验证：停用后登录不再要验证码", plain.Data["accessToken"] != nil,
		fmt.Sprintf("code=%d", plain.Code))
}

// ---------- 图形验证码 ----------

// captchaAnswer 从题面 "a + b = ?" 算答案。
func captchaAnswer(question string) string {
	trimmed := strings.ReplaceAll(question, "?", "")
	parts := strings.SplitN(trimmed, "+", 2)
	if len(parts) != 2 {
		return ""
	}
	left, err := strconv.Atoi(strings.TrimSpace(parts[0]))
	if err != nil {
		return ""
	}
	right, err := strconv.Atoi(strings.TrimSpace(strings.ReplaceAll(parts[1], "=", "")))
	if err != nil {
		return ""
	}
	return strconv.Itoa(left + right)
}

func runCaptchaChecks(c *Checks) {
	report.Header("图形验证码")

	// 顺序有讲究：验证码与口令失败共用同一计数器，锁定阈值(5)与验证码阈值(3)之间只剩 2 次余量。
	// 先「答对」（成功即清零）再「答错」，否则答对那次会被锁定拦下。
	acct := c.account("captcha-demo")
	username := acct.Username
	password := acct.Password()
	wrongPass := c.entity("captcha.wrongPassword")
	c.postExpect("POST /api/v1/users（captcha-demo）", "/api/v1/users", map[string]any{
		"username": username, "password": password, "nickname": acct.Nickname, "roles": []any{},
	}, 0)
	// 起始先清零一次：吸收上一轮的残留（见 clearLoginFails 的长注释）。
	c.clearLoginFails("图形验证码：起始清零", username, password)

	for i := 0; i < 3; i++ {
		_ = i
		c.probeLogin(map[string]any{"username": username, "password": wrongPass})
	}
	// 缺码登录预期失败（1006 + 要求验证码）：不断言，由下面 truthy 验消息
	need := c.probeLogin(map[string]any{"username": username, "password": password})
	c.truthy("失败达阈值后登录要求图形验证码",
		strings.Contains(need.Message, "验证码"), fmt.Sprintf("message=%s", need.Message))

	captcha := c.getNoAuth("GET /api/v1/auth/captcha", "/api/v1/auth/captcha")
	token := stringValue(viewOf(captcha).Data["token"])
	question := stringValue(viewOf(captcha).Data["question"])
	c.truthy("匿名可取图形验证码（题面 + token）",
		token != "" && question != "" && strings.Contains(question, "?"),
		fmt.Sprintf("q=%s tokenLen=%d", question, len(token)))
	if token == "" || question == "" {
		return
	}

	answer := captchaAnswer(question)
	ok := c.postNoAuth("POST /api/v1/auth/login（解对）", "/api/v1/auth/login", map[string]any{
		"username": username, "password": password, "captchaToken": token, "captchaAnswer": answer,
	})
	c.truthy("解对验证码后登录成功", ok.Data["accessToken"] != nil,
		fmt.Sprintf("answer=%s q=%s code=%d", answer, question, ok.Code))

	for i := 0; i < 3; i++ {
		_ = i
		c.probeLogin(map[string]any{"username": username, "password": wrongPass})
	}
	wrong := c.probeLogin(map[string]any{
		"username": username, "password": password, "captchaToken": token,
		"captchaAnswer": c.entity("captcha.wrongAnswer"),
	})
	c.truthy("答案错误被拒", wrong.Code != 0, fmt.Sprintf("code=%d", wrong.Code))

	// 收尾清零：本测试以失败收尾（上面刚连错 3 次 + 1 次答错），失败计数正停在 4。
	// 不清零的话下一轮开头再连错 3 次即到 5 → 账号锁 15 分钟，下一轮的断言全拿到
	// 「登录失败次数过多」——冒烟自己把自己锁了。见 clearLoginFails。
	c.clearLoginFails("图形验证码：收尾清零", username, password)
}

// clearLoginFails 走一次「取新题 → 答对 → 登录成功」，把该用户名的失败计数清零。
//
// **为什么必须由测试自己清零**：失败计数按**用户名**落在内核表 `sys_login_attempt`
// （一用户名一行），登录成功即删该行（`kernel.login.clear`）；而清场只删**用户**，
// **不碰**这张表。于是只要某轮以失败收尾，残留计数就会带到下一轮——本轮开头再连错几次
// 即撞上「连续 5 次锁 15 分钟」，断言从「要验证码」变成「登录失败次数过多」（曾实测，28→7 里的 3 条）。
// 起始也调一次（吸收更早版本的残留），两端兜住才能同库重复跑。
//
// 计数为 0..2 时平台本不要求验证码，多传 token 被忽略，登录照样成功——两种情况都覆盖。
func (c *Checks) clearLoginFails(label, username, password string) {
	cap := c.getNoAuth(label+"（取题）", "/api/v1/auth/captcha")
	token := stringValue(viewOf(cap).Data["token"])
	question := stringValue(viewOf(cap).Data["question"])
	if token == "" || question == "" {
		return
	}
	ok := c.postNoAuth(label+"（答对）", "/api/v1/auth/login", map[string]any{
		"username": username, "password": password,
		"captchaToken": token, "captchaAnswer": captchaAnswer(question),
	})
	c.truthy(label+"：答对后登录成功（失败计数清零）", ok.Data["accessToken"] != nil,
		fmt.Sprintf("code=%d", ok.Code))
}

// ---------- 无令牌 / 带指定令牌的便捷方法 ----------

// getNoAuth 匿名 GET。
func (c *Checks) getNoAuth(label, path string) http.Response {
	resp, err := c.client.Get(c.base+path, nil)
	if err != nil {
		return http.Response{RawBody: err.Error()}
	}
	c.expect(label, resp, 0)
	return resp
}

// errText 取错误文本（nil 返回空串）。
func errText(err error) string {
	if err == nil {
		return ""
	}
	return err.Error()
}

// postNoAuthAssert 匿名 POST 并按给定期望码断言（预期失败的探测用 1006 等）。
func (c *Checks) postNoAuthAssert(label, path string, body map[string]any, wantCode int) EnvelopeView {
	resp, err := c.client.PostJSON(c.base+path, body, nil)
	if err != nil {
		return EnvelopeView{RawBody: err.Error()}
	}
	c.expect(label, resp, wantCode)
	return viewOf(resp)
}

// probeLogin 匿名登录**且不断言**：失败本身就是探测目的（连错到阈值、答错验证码），
// 业务断言由随后的 truthy 完成。不断言才不会把「预期失败」记成冒烟失败。
func (c *Checks) probeLogin(body map[string]any) EnvelopeView {
	resp, err := c.client.PostJSON(c.base+"/api/v1/auth/login", body, nil)
	if err != nil {
		return EnvelopeView{RawBody: err.Error()}
	}
	return viewOf(resp)
}

// postNoAuth 匿名 POST，并断言 code=0。
func (c *Checks) postNoAuth(label, path string, body map[string]any) EnvelopeView {
	return c.postNoAuthAssert(label, path, body, 0)
}

// postWith 带指定令牌 POST，并断言 code=0。
func (c *Checks) postWith(label, path string, body map[string]any, token string) EnvelopeView {
	resp, err := c.client.PostJSON(c.base+path, body, map[string]string{"Authorization": "Bearer " + token})
	if err != nil {
		return EnvelopeView{RawBody: err.Error()}
	}
	c.expect(label, resp, 0)
	return viewOf(resp)
}

// probe 不带令牌、不跟随重定向地请求，返回 (状态码, Location)。
func (c *Checks) probe(path string) (int, string) {
	resp, err := c.noRedirect().Get(c.base+path, nil)
	if err != nil {
		return 0, err.Error()
	}
	return resp.StatusCode, resp.Location()
}

// noRedirect 惰建一个不跟随重定向的客户端。
func (c *Checks) noRedirect() *http.Client {
	if c.noRedirectClient == nil {
		c.noRedirectClient = http.NewNoRedirectClient(10 * time.Second)
	}
	return c.noRedirectClient
}
