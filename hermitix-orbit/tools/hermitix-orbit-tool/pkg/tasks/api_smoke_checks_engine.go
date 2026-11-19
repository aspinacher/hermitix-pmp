package tasks

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"fmt"

	"hermitix-orbit/tool/pkg/report"
)

// runEnginePackChecks 覆盖**执行引擎安装包**（JMeter / JDK）平台侧（S-4a）：
// 上传（版本从包内顶级目录读，不由人填）→ 列表 → 下载字节一致 → 重复 1005 →
// 非法 kind 1001 → 删除。
//
// 为什么单独一节：这组接口此前**只有编译验证、从没在容器里跑过**（S-4a 那条待办），
// 而它恰好压着三处「只在真环境炸」的地方——multipart 解析、文件存储往返、
// **二进制以 RawBytes 原样回**（若被 JSON 信封套一层，字节会被 UTF-8 转坏）。
// 故这里对**下载字节**专门断言，而不是只看列表字段。
func runEnginePackChecks(c *Checks) {
	report.Header("引擎安装包")

	// **先读引擎清单**（S-222）：内置四引擎由幂等种子种出来，code 是稳定键（小写）。
	engines := c.expectList("GET /api/v1/perf-engines/catalog", c.get("/api/v1/perf-engines/catalog"), 0)
	jmeterCode := ""
	jdkCode := ""
	for _, row := range engines {
		switch stringValue(row["code"]) {
		case "jmeter":
			jmeterCode = "jmeter"
		case "jdk":
			jdkCode = "jdk"
		}
	}
	c.truthy("引擎清单含内置 jmeter", jmeterCode != "", fmt.Sprintf("共 %d 个", len(engines)))
	if jdkCode == "" {
		jdkCode = jmeterCode
	}

	zipBytes := buildSmokeZip("apache-jmeter-smoke/bin/jmeter")
	uploaded := c.uploadEngine("smoke-jmeter.zip", zipBytes, jmeterCode)
	version := stringValue(uploaded["version"])
	c.truthy("上传 JMeter zip：版本从包内顶级目录读出",
		version == "apache-jmeter-smoke", fmt.Sprintf("%v", uploaded))

	rows := c.expectList("GET /api/v1/perf-engines", c.get("/api/v1/perf-engines"), 0)
	id := int64(0)
	if row := findWhere(rows, func(r map[string]any) bool {
		return stringValue(r["version"]) == version && stringValue(r["engineCode"]) == jmeterCode
	}); row != nil {
		id = numberValue(row["id"])
	}
	c.truthy("列表含刚上传的包", id > 0, fmt.Sprintf("共 %d 个", len(rows)))

	if id > 0 {
		status, raw, err := c.client.GetRaw(
			fmt.Sprintf("%s/api/v1/perf-engines/%d/download", c.base, id), c.auth())
		c.truthy("下载字节原样（RawBytes，未被 JSON 套壳）",
			err == nil && status == 200 && raw == string(zipBytes),
			fmt.Sprintf("status=%d size=%d", status, len(raw)))
	}

	c.uploadEngineExpect("POST /api/v1/perf-engines（重复上传）", "smoke-jmeter.zip", zipBytes, jmeterCode, 1005)
	c.uploadEngineExpect("POST /api/v1/perf-engines（引擎不存在）", "smoke-jmeter.zip", zipBytes, "bogus-engine", 1001)
	c.uploadEngineExpect("POST /api/v1/perf-engines（未选引擎）", "smoke-jmeter.zip", zipBytes, "", 1001)
	c.uploadEngineExpect("POST /api/v1/perf-engines（非压缩包）", "smoke-note.txt", []byte("x"), jmeterCode, 1001)

	// JDK 走**另一条版本识别路径**（tar 头前 512 字节），故单独验一遍
	jdk := c.uploadEngine("smoke-jdk.tar.gz", buildSmokeTarGz("jdk-smoke/bin/java"), jdkCode)
	c.truthy("上传 JDK tar.gz：版本从 tar 头读出",
		stringValue(jdk["version"]) == "jdk-smoke", fmt.Sprintf("%v", jdk))

	// 清理：本轮建的两条（自清，免得污染下一轮——重复上传会撞 1005）
	for _, row := range c.expectList("GET /api/v1/perf-engines（清理前）", c.get("/api/v1/perf-engines"), 0) {
		if v := stringValue(row["version"]); v == "apache-jmeter-smoke" || v == "jdk-smoke" {
			c.delExpect("DELETE /api/v1/perf-engines/{id}（清理 "+v+"）",
				fmt.Sprintf("/api/v1/perf-engines/%d", numberValue(row["id"])), 0)
		}
	}
}

// uploadEngine 上传一个安装包，按成功（code=0）断言。
func (c *Checks) uploadEngine(filename string, content []byte, engineCode string) map[string]any {
	resp, err := c.client.UploadMultipart(c.base+"/api/v1/perf-engines", filename, content,
		map[string]string{"engineCode": engineCode}, c.auth())
	if err != nil {
		c.truthy("POST /api/v1/perf-engines（"+filename+"）", false, err.Error())
		return map[string]any{}
	}
	return c.expect("POST /api/v1/perf-engines（"+filename+"）", resp, 0)
}

// uploadEngineExpect 上传并断言返回指定业务码（反例用）。
func (c *Checks) uploadEngineExpect(label, filename string, content []byte, engineCode string, want int) {
	resp, err := c.client.UploadMultipart(c.base+"/api/v1/perf-engines", filename, content,
		map[string]string{"engineCode": engineCode}, c.auth())
	if err != nil {
		c.truthy(label, false, err.Error())
		return
	}
	c.expect(label, resp, want)
}

// buildSmokeZip 造一个含**顶级目录**的最小 zip——平台从顶级目录名识别版本。
func buildSmokeZip(entry string) []byte {
	buf := &bytes.Buffer{}
	writer := zip.NewWriter(buf)
	file, err := writer.Create(entry)
	if err == nil {
		_, _ = file.Write([]byte("#!/bin/sh\n"))
	}
	_ = writer.Close()
	return buf.Bytes()
}

// buildSmokeTarGz 造一个最小 tar.gz——平台按 tar 头前 512 字节的文件名字段识别版本。
func buildSmokeTarGz(entry string) []byte {
	buf := &bytes.Buffer{}
	gz := gzip.NewWriter(buf)
	tarball := tar.NewWriter(gz)
	body := []byte("x\n")
	_ = tarball.WriteHeader(&tar.Header{Name: entry, Mode: 0o644, Size: int64(len(body))})
	_, _ = tarball.Write(body)
	_ = tarball.Close()
	_ = gz.Close()
	return buf.Bytes()
}
