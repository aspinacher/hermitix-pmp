package tasks

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"strings"
	"archive/zip"

	"hermitix-orbit/tool/pkg/report"
)

// unzipBase64 解包交易组 zip 的全部 entry 为一整段文本（校验「脚本原文进包」用；
// names+contents 拼一起足够——断言只做 contains）。
func unzipBase64(b64 string) string {
	raw, err := base64.StdEncoding.DecodeString(b64)
	if err != nil {
		return "unzip-base64-error: " + err.Error()
	}
	zip, err := zip.NewReader(bytes.NewReader(raw), int64(len(raw)))
	if err != nil {
		return "unzip-reader-error: " + err.Error()
	}
	var out strings.Builder
	for _, entry := range zip.File {
		reader, err := entry.Open()
		if err != nil {
			continue
		}
		content, _ := io.ReadAll(reader)
		_ = reader.Close()
		out.WriteString("---- " + entry.Name + " ----\n")
		out.Write(content)
		out.WriteString("\n")
	}
	return out.String()
}

// runMockChecks 挡板实例台账 + 交易规则 + 打包（S-92：disguiser 挡板的管理台+配置台）。
//
// 平台不自研挡板运行时——这里验的是「管理 + 配置」本身：实例 CRUD（含外部登记形态、
// 台账字段往返）、规则按实例隔离、打包出的 zip 结构（根层即交易目录，disguiser 契约）。
func runMockChecks(c *Checks) {
	report.Header("挡板实例")

	inst := c.postExpect("POST /api/v1/mock-instances", "/api/v1/mock-instances", map[string]any{
		"name": "冒烟挡板实例", "systemCode": c.entity("workspace.systemCode"), "httpPort": 11890,
		"nodeId": 1, "description": "冒烟专用，验完即删",
	}, 0)
	id := numberValue(inst["id"])
	c.truthy("挡板实例可新建（返回 id）", id > 0, fmt.Sprintf("%v", inst))
	if id <= 0 {
		return
	}

	detail := c.getExpect("GET /api/v1/mock-instances/{id}", fmt.Sprintf("/api/v1/mock-instances/%d", id), 0)
	c.truthy("实例台账字段往返（系统归属 / 端口 / 外部标记=0 / 部署形态默认 CONTAINER）",
		detail["systemCode"] == c.entity("workspace.systemCode") &&
			numberValue(detail["httpPort"]) == 11890 &&
			numberValue(detail["external"]) == 0 &&
			detail["deployForm"] == "CONTAINER",
		fmt.Sprintf("%v", detail))

	// 外部登记形态：external=1 的行平台只记不管——建一条验形态后删除
	ext := c.postExpect("POST /api/v1/mock-instances（外部登记）", "/api/v1/mock-instances", map[string]any{
		"name": "冒烟外部挡板", "httpPort": 11891, "external": true,
	}, 0)
	extId := numberValue(ext["id"])
	if extId > 0 {
		extDetail := c.getExpect("GET /api/v1/mock-instances/{id}（外部）", fmt.Sprintf("/api/v1/mock-instances/%d", extId), 0)
		c.truthy("外部登记 external=1 落库", numberValue(extDetail["external"]) == 1, fmt.Sprintf("%v", extDetail))
		c.delExpect("DELETE /api/v1/mock-instances/{id}（外部）", fmt.Sprintf("/api/v1/mock-instances/%d", extId), 0)
	}

	// 校验路径：空名 / 非法端口 → 1001（业务错，HTTP 200）
	c.postExpect("POST /api/v1/mock-instances（空名）→1001", "/api/v1/mock-instances",
		map[string]any{"name": ""}, 1001)
	c.postExpect("POST /api/v1/mock-instances（端口越界）→1001", "/api/v1/mock-instances",
		map[string]any{"name": "x", "httpPort": 99999}, 1001)
	// 禁平台本机（S-94）：平台管理的实例必须指定部署机器（nodeId）
	c.postExpect("POST /api/v1/mock-instances（无机器）→1001", "/api/v1/mock-instances",
		map[string]any{"name": "无机器挡板"}, 1001)
	c.postExpect("POST /api/v1/mock-instances（部署形态非法）→1001", "/api/v1/mock-instances",
		map[string]any{"name": "x", "nodeId": 1, "deployForm": "POD"}, 1001)

	rulesPath := fmt.Sprintf("/api/v1/mock-instances/%d/rules", id)
	report.Header("挡板规则")

	rule := c.postExpect("POST 挡板规则", rulesPath, map[string]any{
		"name": "冒烟查询", "method": "GET", "path": "/api/smoke/query",
		"respStatus": 200, "respBody": `{"code":0,"msg":"冒烟"}`, "delayMs": 0, "enabled": true,
	}, 0)
	rid := numberValue(rule["id"])
	c.truthy("规则可新建（返回 id）", rid > 0, fmt.Sprintf("%v", rule))
	if rid <= 0 {
		return
	}

	rules := c.expectList("GET 挡板规则", c.get(rulesPath), 0)
	found := false
	for _, row := range rules {
		if numberValue(row["id"]) == rid {
			found = row["path"] == "/api/smoke/query" && row["method"] == "GET"
		}
	}
	c.truthy("规则列表带回新规则（方法/路径往返）", found, fmt.Sprintf("共 %d 条", len(rules)))

	// 改一条 → 路径变化可见
	c.putExpect("PUT 挡板规则", fmt.Sprintf("%s/%d", rulesPath, rid), map[string]any{
		"name": "冒烟查询", "method": "POST", "path": "/api/smoke/query2",
		"respStatus": 418, "respBody": `{"code":9}`, "delayMs": 10, "enabled": true, "orderIndex": 1,
	}, 0)
	rules = c.expectList("GET 挡板规则（改后）", c.get(rulesPath), 0)
	for _, row := range rules {
		if numberValue(row["id"]) == rid {
			c.truthy("规则可编辑（方法/路径/状态/延时）",
				row["method"] == "POST" && row["path"] == "/api/smoke/query2" &&
					numberValue(row["respStatus"]) == 418 && numberValue(row["delayMs"]) == 10,
				fmt.Sprintf("%v", row))
		}
	}

	// 校验路径：非法方法 → 1001
	c.postExpect("POST 挡板规则（非法方法）→1001", rulesPath,
		map[string]any{"path": "/x", "method": "TRACE"}, 1001)
	// 规则按实例隔离：另一个实例看不到
	inst2 := c.postExpect("POST /api/v1/mock-instances（隔离用）", "/api/v1/mock-instances", map[string]any{
		"name": "冒烟挡板实例B", "httpPort": 11892, "nodeId": 1,
	}, 0)
	id2 := numberValue(inst2["id"])
	if id2 > 0 {
		other := c.expectList("GET 挡板规则（别家实例）", c.get(fmt.Sprintf("/api/v1/mock-instances/%d/rules", id2)), 0)
		c.truthy("规则按实例隔离（B 看不到 A 的）", len(other) == 0, fmt.Sprintf("共 %d 条", len(other)))
		c.delExpect("DELETE /api/v1/mock-instances/{id}（隔离用）", fmt.Sprintf("/api/v1/mock-instances/%d", id2), 0)
	}
	// 实例不存在 → 1004
	c.getExpect("GET 挡板规则（实例不存在）→1004", "/api/v1/mock-instances/999999/rules", 1004)

	report.Header("挡板状态与内置动作")
	// S-92b：状态写回口——合法值往返 + 非法值拒绝
	c.postExpect("POST 实例状态写回（RUNNING）", fmt.Sprintf("/api/v1/mock-instances/%d/status", id),
		map[string]any{"status": "RUNNING"}, 0)
	statusDetail := c.getExpect("GET 实例（状态已写回）", fmt.Sprintf("/api/v1/mock-instances/%d", id), 0)
	c.truthy("状态写回可读回", statusDetail["status"] == "RUNNING", fmt.Sprintf("%v", statusDetail["status"]))
	c.postExpect("POST 实例状态写回（非法值）→1001", fmt.Sprintf("/api/v1/mock-instances/%d/status", id),
		map[string]any{"status": "ZOMBIE"}, 1001)

	// S-92b / S-94：内置动作（进程式部署/停止 + 容器式部署/停止 + 下发）按名幂等种入
	actions := c.expectList("GET /ops/resources/actiontemplates（触发种入）", c.get("/api/v1/ops/resources/actiontemplates"), 0)
	seedNames := map[string]bool{
		"挡板部署": false, "挡板停止": false, "挡板下发": false,
		"挡板部署(容器)": false, "挡板停止(容器)": false,
	}
	for _, row := range actions {
		name := stringValue(row["name"])
		if _, ok := seedNames[name]; ok {
			seedNames[name] = true
		}
	}
	for name, seen := range seedNames {
		c.truthy("内置动作就位："+name, seen, "按名幂等种入应含五条挡板动作")
	}
	// 模板占位（编排步骤渲染的参数面）
	for _, row := range actions {
		name := stringValue(row["name"])
		// S-309 R5-2：ActionTemplate 资源的命令在 spec JSON 串里（旧扁平字段 command 已随端点删除）
		command := specField(row, "command")
		if name == "挡板部署" {
			c.truthy("进程式部署模板带 workDir/token 占位且用 $PLATFORM_URL 拉包",
				strings.Contains(command, "{workDir}") && strings.Contains(command, "{token}") &&
					strings.Contains(command, "$PLATFORM_URL"), command)
		}
		if name == "挡板部署(容器)" {
			c.truthy("容器式部署模板走 docker run 且带 image 占位",
				strings.Contains(command, "docker run") && strings.Contains(command, "{image}"), command)
		}
		if name == "挡板下发" {
			c.truthy("下发模板带 zipBase64 占位", strings.Contains(command, "{zipBase64}"), command)
		}
	}

	// S-92b：制品匿名下载令牌——上传 → 公共口无鉴权拉原始字节（curl 在目标机上就这么用）
	// **登录态**的制品接口在制品库插件（S-226：运维制品合并进制品库）；
	// **匿名**口仍在 ops（内置动作模板写死了它，目标机靠它拉包）——两者是**不同的口**。
	upResp, upErr := c.client.UploadMultipart(c.base+"/api/v1/artifacts",
		"smoke-disguiser.txt", []byte("disguiser-fat-jar-bytes"),
		map[string]string{"name": "冒烟disguiser制品", "category": c.fallback("artifact.uploadCategory", "SMOKE")}, c.auth())
	if upErr != nil {
		c.truthy("制品可上传（供挡板部署）", false, upErr.Error())
	} else {
		up := c.expect("POST /api/v1/artifacts（挡板用）", upResp, 0)
		artifactId := numberValue(up["id"])
		token32 := stringValue(up["downloadToken"])
		c.truthy("上传制品回 32 位下载令牌",
			artifactId > 0 && len(token32) == 32, fmt.Sprintf("id=%d token=%v", artifactId, token32))
		if len(token32) == 32 {
			code, body, rawErr := c.client.GetRaw(c.base+"/api/v1/public/artifacts/"+token32, nil)
			c.truthy("公共口原始字节直下（无鉴权）",
				rawErr == nil && code == 200 && body == "disguiser-fat-jar-bytes",
				fmt.Sprintf("code=%d body=%q err=%v", code, body, rawErr))
			c.getExpect("GET 公共口（胡编令牌）→1004", "/api/v1/public/artifacts/0123456789abcdef0123456789abcdef", 1004)
			c.delExpect("DELETE 制品（清场）", fmt.Sprintf("/api/v1/artifacts/%d", artifactId), 0)
			c.getExpect("GET 公共口（删除后）→1004", "/api/v1/public/artifacts/"+token32, 1004)
		}
	}

	report.Header("挡板脚本模式")
	// S-93a：脚本版规则——保存校验（缺 scriptBody / 缺 execute 定义 → 1001）+ 打包分叉（脚本原文进 main.groovy）
	c.postExpect("POST 脚本版规则（缺脚本体）→1001", rulesPath,
		map[string]any{"path": "/s1", "scriptMode": 1}, 1001)
	c.postExpect("POST 脚本版规则（无 execute 定义）→1001", rulesPath,
		map[string]any{"path": "/s1", "scriptMode": 1, "scriptBody": "println 'x'"}, 1001)
	scriptRule := c.postExpect("POST 脚本版规则", rulesPath, map[string]any{
		"name": "脚本冒烟", "method": "GET", "path": "/api/smoke/script",
		"scriptMode": 1, "scriptBody": "void execute(request, response) { response.status(200).body('{\"smoke\":true}') }",
		"enabled": true,
	}, 0)
	scriptRid := numberValue(scriptRule["id"])
	c.truthy("脚本版规则可新建", scriptRid > 0, fmt.Sprintf("%v", scriptRule))
	if scriptRid > 0 {
		scriptPack := c.getExpect("GET 打包（含脚本版）", fmt.Sprintf("/api/v1/mock-instances/%d/package", id), 0)
		c.truthy("脚本版计入交易数", numberValue(scriptPack["txnCount"]) == 2,
			fmt.Sprintf("%v", scriptPack["txnCount"]))
		zipEntries := unzipBase64(stringValue(scriptPack["content"]))
		c.truthy("脚本原文进 main.groovy（分叉生效）",
			strings.Contains(zipEntries, "void execute(request, response) { response.status(200).body('{\"smoke\":true}') }"),
			"zip 里应有脚本原文")
		c.delExpect("DELETE 脚本版规则（清场）", fmt.Sprintf("%s/%d", rulesPath, scriptRid), 0)
	}

	// ⚠️ 挡板环境池断言已随 S-215/S-234-P5c 池合并退役——`/api/v1/mock-env-pools` 整组接口已删
	// （mock 实例的挂池校验改读 ops 池成员）。按合并后契约补写「实例挂 ops 池 + 池外机器 → 拒」
	// 的冒烟断言登记为 **S-242**；ops 池自身的 CRUD 冒烟在 ops 批次（api_smoke_checks_ops.go）。

	report.Header("挡板打包")
	pack := c.getExpect("GET 打包交易组", fmt.Sprintf("/api/v1/mock-instances/%d/package", id), 0)
	c.truthy("打包返回文件名与交易数",
		pack["fileName"] == "冒烟挡板实例.zip" && numberValue(pack["txnCount"]) == 1,
		fmt.Sprintf("%v / %v", pack["fileName"], pack["txnCount"]))

	// 收尾：删规则 → 删实例（清场幂等：下一轮建同名不撞——台账无唯一键）
	c.delExpect("DELETE 挡板规则（清场）", fmt.Sprintf("%s/%d", rulesPath, rid), 0)
	c.delExpect("DELETE /api/v1/mock-instances/{id}（清场）", fmt.Sprintf("/api/v1/mock-instances/%d", id), 0)
}

// specField 从资源行 spec JSON 串里取指定字段（解析失败返回空串）。
func specField(row map[string]any, key string) string {
	raw, ok := row["spec"].(string)
	if !ok || raw == "" {
		return ""
	}
	var spec map[string]any
	if err := json.Unmarshal([]byte(raw), &spec); err != nil {
		return ""
	}
	return stringValue(spec[key])
}
