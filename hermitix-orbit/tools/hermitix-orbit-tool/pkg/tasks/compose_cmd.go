package tasks

import (
	"os"
	"os/exec"
	"path/filepath"
	"sync"
)

// composeCommand 返回调用 Docker Compose 的「可执行名 + 固定前缀参数」。
//
// 首选 `docker compose`（CLI 插件形态：docker + [compose]）。**兜底**：CLI 的插件发现失效时
// （2026-11-12 本机实测：Docker Desktop 用户级安装、`docker info` 的 Plugins 列表为空，
// `docker compose version` 报 unknown command，但 ~/.docker/cli-plugins/docker-compose.exe
// 单独跑是好的），回退到独立 docker-compose.exe（前缀为空）——没有这个兜底，
// deploy / deploy_plugins / changed 在这类机器上全部不可用。
// 探测只做一次（进程内缓存）。返回拆成「名 + 前缀」两段，是因为 shell.Run/Output 的
// 第二参（可执行名）是**固定参数**——Go 不允许一个切片展开同时填固定参数与变参。
var (
	composeOnce   sync.Once
	composeName   string
	composePrefix []string
)

func composeCommand() (string, []string) {
	composeOnce.Do(func() {
		// 静默探测：shell.Output 会把 stderr 透传（探测失败必刷一行 unknown command），这里直接 exec。
		if err := exec.Command("docker", "compose", "version").Run(); err == nil {
			composeName, composePrefix = "docker", []string{"compose"}
			return
		}
		if p, err := exec.LookPath("docker-compose"); err == nil {
			composeName, composePrefix = p, nil
			return
		}
		if home, err := os.UserHomeDir(); err == nil {
			cand := filepath.Join(home, ".docker", "cli-plugins", "docker-compose.exe")
			if isFile(cand) {
				composeName, composePrefix = cand, nil
				return
			}
		}
		composeName, composePrefix = "docker", []string{"compose"} // 兜底也失效：保持原样，让错误在调用处如实暴露
	})
	return composeName, composePrefix
}
