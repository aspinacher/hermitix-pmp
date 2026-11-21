package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// S-310 后全量 deploy 仍保留指纹哨兵（S-274）：宿主 target/plugins 与容器逐包 sha256 比对。
func pluginJarDigest(path string) (string, error) {
	return sha256File(path)
}

// containerPluginDigest 取容器里某个插件包的 sha256。
func containerPluginDigest(id string) (string, error) {
	cName, cBase := composeCommand()
	cArgs := append(cBase, "exec", "-T", "app", "sha256sum", "/app/modules/"+id+".jar")
	out, err := shell.Output(RepoRoot(), cName, cArgs...)
	if err != nil {
		return "", err
	}
	fields := strings.Fields(out)
	if len(fields) == 0 {
		return "", fmt.Errorf("取容器内插件指纹失败：%s", out)
	}
	return fields[0], nil
}

// verifyPluginDigests 核对宿主与容器里那几个插件包的指纹一致。
func verifyPluginDigests(ids []string) error {
	for _, id := range ids {
		host, err := pluginJarDigest(filepath.Join(pluginsOutDir(), id+".jar"))
		if err != nil {
			return fmt.Errorf("算宿主插件 %s 指纹失败：%w", id, err)
		}
		container, err := containerPluginDigest(id)
		if err != nil {
			return fmt.Errorf("取容器内插件 %s 指纹失败：%w", id, err)
		}
		if host != container {
			return fmt.Errorf("插件 %s 指纹不一致（容器 %s ≠ 宿主 %s）——换包没生效？",
				id, short(container), short(host))
		}
		report.Info("指纹核对通过：%s（%s）", id, short(host))
	}
	return nil
}

// verifyAllPluginDigests 全量核对：宿主 target/plugins/*.jar ↔ 容器 /app/modules/*.jar
// 逐个 sha256 一致（S-274，S-260 收口顺手项）——「app.jar 对了但插件包过期」正是
// S-260 工件过期的形态，全量 deploy 后加这道哨兵。宿主没有插件产物（异常路径）时
// 跳过并说明，不阻塞部署。
func verifyAllPluginDigests() error {
	outDir := pluginsOutDir()
	entries, err := os.ReadDir(outDir)
	if err != nil || len(entries) == 0 {
		report.Info("跳过插件指纹核对（宿主无插件产物：%s）", outDir)
		return nil
	}
	var ids []string
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".jar") {
			ids = append(ids, strings.TrimSuffix(e.Name(), ".jar"))
		}
	}
	if len(ids) == 0 {
		report.Info("跳过插件指纹核对（宿主无插件产物）")
		return nil
	}
	if err := verifyPluginDigests(ids); err != nil {
		return err
	}
	report.Info("插件 jar 指纹 %d/%d 一致", len(ids), len(ids))
	return nil
}

// pluginDeployStamp 记一次增量发布（写进 var/bg/，供 status 查）。
