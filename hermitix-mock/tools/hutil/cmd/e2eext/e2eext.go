// Package e2eext 搭一个真实 jar 夹具 + 起真进程，端到端验 jar → HTTP/JSON 服务化。
//
// 从 `tools/dev/e2e_extensions.py` 迁来。对应《01》§14 验收口径：
// `curl /__api` 能看到 public 方法清单、调一个方法拿到正确 JSON、坏 jar 不拖垮
// 已上线的服务。全部用真端口真进程，不用 EmbeddedChannel。
//
// ## 三条从 Python 保留的硬结论
//
//  1. **wait_port 必须确认"是我这个进程在听"**：只等端口通时，上一次的残留进程
//     还占着端口就会对**旧进程**返回 True，于是后面所有断言都打在旧服务上
//     （症状：代码全对却各种 404/空，极具误导）。故轮询里带 `proc 是否已退出`。
//  2. **必须等「装载完成」而不是「配置启用」**：后者由 Starter 构造函数打印，
//     那时扫描还没跑，/__api 当然是空的。（竞态：早前一直等错标志，白丢一分。）
//  3. **跑完必须把夹具还原成好 jar**：否则"替换成坏 jar"那一步会把坏包留在磁盘上，
//     下一轮/别的脚本一起来就全打到坏包上——症状与代码缺陷一模一样，极难分辨。
package e2eext

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"time"
)

// 端口与目录。
var (
	port    = envInt("HERMITIX_EXT_PORT", 11000)
	extDir  = "scripts/httpServer/extensions"
	workDir = ".tmp/ext-e2e"
	logName = ".tmp/e2e-extServer.log"
)

func envInt(name string, def int) int {
	if v := os.Getenv(name); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return def
}

// 夹具源码：三个 public 方法覆盖「无参 / 带参数值 / 静态」，另有一条业务异常路径。
const fixtureJava = `package mybank;

public class Tools {
    public String ping() { return "pong"; }

    public double balance(String accountNo) {
        if (accountNo == null || accountNo.isEmpty()) {
            throw new IllegalArgumentException("accountNo 不能为空");
        }
        return 1520.40;
    }

    public static long nowMs() { return 42L; }
}
`

// fixtureName / fixturePkg 夹具类名与包名（决定 HTTP 路径 /mybank.Tools/<method>）。
const (
	fixtureName = "Tools"
	fixturePkg  = "mybank"
)

func jarPath() string { return filepath.Join(extDir, "mybank-tools.jar") }

func fixtureSrcDir() string { return filepath.Join(workDir, "src") }
func fixtureOutDir() string { return filepath.Join(workDir, "classes") }

func fixtureSrcFile() string {
	// 包名里的点换成下划线做目录名（与 Python 版一致：避免深目录也便于一眼看出是哪个类）
	return filepath.Join(fixtureSrcDir(), "mybank", fixtureName+".java")
}

func logPath() string { return logName }

// waitDurations 各等待环节（按 Python 的实测值）。
var (
	waitPortTimeout = 30 * time.Second
	waitLogTimeout  = 20 * time.Second
	hotScanGrace    = 6500 * time.Millisecond // 坏 jar 后等一个热扫周期（默认 5s）
)

func mustJar() (string, bool) {
	j := fatJar()
	if !fileExists(j) {
		fmt.Println("找不到 fat jar——先 hutil build clean 再 hutil build package")
		return "", false
	}
	return j, true
}

func fileExists(p string) bool {
	fi, err := os.Stat(p)
	return err == nil && !fi.IsDir()
}
