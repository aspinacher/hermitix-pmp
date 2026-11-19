package tasks

import (
	"archive/zip"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// installerTask 离线安装包（S-289）：把**已构建的镜像**（docker save）+ compose 编排 +
// deploy 配置 + 安装脚本 打成一个 zip——目标机 docker load 后 compose up 即起（空气隙可装）。
// 平台只在容器跑（规则 20）⇒ 安装包的形态就是「镜像 + 编排」，不带裸进程安装器。
type installerTask struct{}

func (installerTask) Run(opts []config.Option) error { return runInstaller(nil) }
func (installerTask) RunWith(opts []config.Option, args []string) error { return runInstaller(args) }
func (installerTask) Desc() string {
	return "制作离线安装包（镜像 tar + compose + 安装脚本 → zip）；前置：deploy 已构建镜像"
}

func init() { Register("installer", installerTask{}) }

func runInstaller(args []string) error {
	base := RepoRoot()
	outDir := filepath.Join(base, "target", "installer")
	_ = os.MkdirAll(outDir, 0o755)

	// compose profile 组装（与 deploy 的默认面对齐：可观测默认带，SSO/streaming 可选）
	profiles := []string{}
	noObs := false
	for _, a := range args {
		switch a {
		case "--with-sso":
			profiles = append(profiles, "--profile", "sso")
		case "--with-streaming":
			profiles = append(profiles, "--profile", "streaming")
		case "--without-observability":
			noObs = true
		}
	}
	if !noObs {
		profiles = append(profiles, "--profile", "observability")
	}

	// ① 镜像清单：docker compose config --images（权威——与编排完全一致）
	composeArgs := append([]string{"compose"}, append(profiles, "config", "--images")...)
	cmd := exec.Command("docker", composeArgs...)
	cmd.Dir = base
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("docker compose config 失败（镜像是否已构建？先 deploy）：%s", strings.TrimSpace(string(out)))
	}
	images := []string{}
	for _, ln := range strings.Split(string(out), "\n") {
		if s := strings.TrimSpace(ln); s != "" {
			images = append(images, s)
		}
	}
	if len(images) == 0 {
		return fmt.Errorf("镜像清单为空")
	}
	report.Info("镜像 %d 个（docker save 中，体积大需数分钟）", len(images))

	// ② docker save → images/hermitix-orbit-images.tar
	imgDir := filepath.Join(outDir, "images")
	_ = os.MkdirAll(imgDir, 0o755)
	tarPath := filepath.Join(imgDir, "hermitix-orbit-images.tar")
	saveArgs := append([]string{"save", "-o", tarPath}, images...)
	saveCmd := exec.Command("docker", saveArgs...)
	saveCmd.Stdout = os.Stdout
	if err := saveCmd.Run(); err != nil {
		return fmt.Errorf("docker save 失败：%w", err)
	}

	// ③ compose 与 deploy 配置原样进包
	copyFile := func(src, dst string) error {
		in, err := os.Open(src)
		if err != nil {
			return err
		}
		defer in.Close()
		_ = os.MkdirAll(filepath.Dir(dst), 0o755)
		f, err := os.Create(dst)
		if err != nil {
			return err
		}
		defer f.Close()
		_, err = io.Copy(f, in)
		return err
	}
	if err := copyFile(filepath.Join(base, "docker-compose.yml"), filepath.Join(outDir, "docker-compose.yml")); err != nil {
		return err
	}
	deployDir := filepath.Join(base, "deploy")
	_ = filepath.Walk(deployDir, func(path string, info os.FileInfo, werr error) error {
		if werr != nil || info.IsDir() {
			return nil
		}
		rel, _ := filepath.Rel(deployDir, path)
		return copyFile(path, filepath.Join(outDir, "deploy", rel))
	})

	// ④ 安装脚本（PowerShell + bash，语义一致：load → up → 等健康）
	ps := strings.Join([]string{
		"# hermitix-orbit 离线安装（PowerShell）——docker load + compose up + 健康等待",
		"docker load -i images/hermitix-orbit-images.tar",
		"docker compose up -d",
		"for ($i = 0; $i -lt 60; $i++) {",
		"  try {",
		"    $h = Invoke-WebRequest -Uri 'http://localhost:8080/health' -UseBasicParsing -TimeoutSec 3",
		"    if ($h.StatusCode -eq 200) { Write-Host '安装完成：http://localhost:8080'; break }",
		"  } catch { Start-Sleep -Seconds 5 }",
		"  if ($i -eq 59) { Write-Host '健康等待超时——查 docker compose logs app'; exit 1 }",
		"  Start-Sleep -Seconds 5",
		"}",
	}, "\n")
	_ = os.WriteFile(filepath.Join(outDir, "install.ps1"), []byte(ps+"\n"), 0o644)
	sh := strings.Join([]string{
		"#!/usr/bin/env bash",
		"# hermitix-orbit 离线安装（bash）——docker load + compose up + 健康等待",
		"set -e",
		"docker load -i images/hermitix-orbit-images.tar",
		"docker compose up -d",
		"for i in $(seq 1 60); do",
		"  if curl -fsS http://localhost:8080/health >/dev/null 2>&1; then echo OK; exit 0; fi",
		"  sleep 5",
		"done",
		"echo '健康等待超时——查 docker compose logs app'; exit 1",
	}, "\n")
	_ = os.WriteFile(filepath.Join(outDir, "install.sh"), []byte(sh+"\n"), 0o755)

	// ⑤ 打 zip
	zipPath := filepath.Join(base, "target", "hermitix-orbit-installer.zip")
	zf, err := os.Create(zipPath)
	if err != nil {
		return err
	}
	defer zf.Close()
	w := zip.NewWriter(zf)
	_ = filepath.Walk(outDir, func(path string, info os.FileInfo, werr error) error {
		if werr != nil || info.IsDir() {
			return nil
		}
		rel, _ := filepath.Rel(outDir, path)
		zf2, zerr := w.Create(rel)
		if zerr != nil {
			return zerr
		}
		in, oerr := os.Open(path)
		if oerr != nil {
			return oerr
		}
		defer in.Close()
		_, cerr := io.Copy(zf2, in)
		return cerr
	})
	w.Close()
	report.Info("安装包就绪：%s（镜像 %d 个）", relToRoot(zipPath), len(images))
	return nil
}
