package tasks

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// startProcess 起一个进程并把输出写进给定 writer，返回其 Process 供 Kill。
func startProcess(bin string, args, env []string, out *os.File) (*os.Process, error) {
	cmd := exec.Command(bin, args...)
	cmd.Env = env
	cmd.Dir = RepoRoot()
	cmd.Stdout = out
	cmd.Stderr = out
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	return cmd.Process, nil
}

// service 是一次「起 jar → 等就绪 → 用完杀进程」的封装。
//
// 原先 runSmoke 与 api-smoke 各写了一遍（连 SQLite URL 要正斜杠这种坑都抄了两份），
// 现在 api-doc 也要起服务，抽成一份共用。
type service struct {
	cfg    *config.Config
	jar    string
	port   int
	base   string
	root   string
	cmd    *os.Process
	logTag string // 日志文件名后缀（smoke / api-smoke / api-doc），便于区分
}

// startService 起服务并等到 /health 就绪；失败时已启动的进程会被杀掉。
//
// extraEnv 是调用方要追加的环境变量（形如 "K=V"），用于场景化启动——
// 如 browser_smoke 的零插件场景要传 PLUGIN_ENABLED=false。
func startService(cfg *config.Config, port int, logTag string, extraEnv ...string) (*service, error) {
	root := RepoRoot()
	jar := cfg.App.JarPath
	if !filepath.IsAbs(jar) {
		jar = filepath.Join(root, jar)
	}
	if !isFile(jar) {
		return nil, fmt.Errorf("未找到打包产物：%s（先执行 --task package）", jar)
	}

	// 一次性数据库：内核建表脚本是 create table if not exists，拿旧库跑会缺列报错
	dbPath := filepath.Join(root, "target", logTag+".db")
	for _, suffix := range []string{"", "-wal", "-shm"} {
		_ = os.Remove(dbPath + suffix)
	}
	// SQLite JDBC 在 Windows 上要正斜杠，反斜杠会 SQLITE_CANTOPEN
	dbURL := "jdbc:sqlite:" + filepath.ToSlash(dbPath)

	env := os.Environ()
	env = append(env, "SERVER_PORT="+itoa(port))
	env = append(env, "DB_URL="+dbURL)
	env = append(env, "PLUGIN_DIR="+filepath.Join(root, "target", "plugins"))
	if cfg.Build.JavaHome != "" {
		env = append(env, "JAVA_HOME="+cfg.Build.JavaHome)
	}
	env = append(env, extraEnv...)

	java, err := javaBin(cfg.Build.JavaHome)
	if err != nil {
		return nil, err
	}

	logPath := filepath.Join(root, "target", logTag+".log")
	logFile, err := os.Create(logPath)
	if err != nil {
		return nil, fmt.Errorf("创建日志文件失败: %w", err)
	}

	svc := &service{
		cfg: cfg, jar: jar, port: port,
		base: fmt.Sprintf("http://127.0.0.1:%d", port), root: root, logTag: logTag,
	}
	report.Info("启动应用（%s，端口 %d）…", filepath.Base(jar), port)
	cmd, err := startProcess(java, []string{"-jar", jar}, env, logFile)
	if err != nil {
		_ = logFile.Close()
		return nil, fmt.Errorf("启动应用失败: %w", err)
	}
	svc.cmd = cmd

	if !waitReady(svc.base, cfg.Smoke.WaitSec) {
		svc.Stop()
		return nil, fmt.Errorf("服务 %ds 内未就绪，日志见 %s", cfg.Smoke.WaitSec, logPath)
	}
	return svc, nil
}

// Stop 杀掉进程（幂等）。
func (s *service) Stop() {
	if s.cmd != nil {
		_ = s.cmd.Kill()
		s.cmd = nil
	}
}

// LogPath 服务日志路径（失败时指给用户看）。
func (s *service) LogPath() string {
	return filepath.Join(s.root, "target", s.logTag+".log")
}
