package tasks

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/http"
	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// 插件的**增量发布**（S-214）：只换插件 jar + 热加载，**不重建宿主镜像**。
//
// 为什么能这么做：插件运行时本来就支持热加载——`PluginRuntime.reload()` 关掉旧的
// `URLClassLoader`、重扫插件目录、按记号回滚路由再重建。路由按记号回滚的实现见
// `PluginRuntime.start()`（记号在首次调用时取，内核路由不受影响）。
//
// **前提（缺一不可，缺了就是「假增量」）**：
// ① 插件的类**不能**同时在宿主 fat jar 里——否则父加载器先命中，跑的仍是旧类。
//    （`pom.xml` 的 shade 排除清单管这个；S-214 补上了漏掉的 4 个。）
// ② 宿主 jar 本身没改——改了就必须重建镜像（宿主影响所有插件的装载）。
// ③ 插件包能**覆盖**容器里那一份——`docker cp` 覆盖正在被类加载器占用的 jar 在
//    Windows 上会失败，但容器里是 Linux，不锁文件，可以直接覆盖。
//
// **为什么值得做**：全量 `deploy` 要 1m41s（重建镜像 + 20+ 插件逐个建表 + 等就绪），
// 而改一个插件真正需要的只是「换那一个 jar + 热加载」，秒级完成。

// deployPlugins 是「只更新这几个插件」的执行体。
//
// ids 是插件 id 列表（非空）。base 是容器地址（用于热加载接口）。
func deployPlugins(ids []string, base string) error {
	if len(ids) == 0 {
		return fmt.Errorf("没有要更新的插件")
	}
	report.Header("增量发布插件（不重建镜像）")

	// ① 产物必须先在宿主上打好
	outDir := pluginsOutDir()
	for _, id := range ids {
		jar := filepath.Join(outDir, id+".jar")
		if !isFile(jar) {
			return fmt.Errorf("插件产物不存在：%s（先执行 build_plugin --changed 或 build_plugin --id %s）", jar, id)
		}
	}

	// ② 逐个覆盖容器里的 jar
	// 用 `docker compose cp`（按**服务名** app 定位容器）而不是 `docker cp` + 容器名：
	// 容器名带项目前缀（hermitix-orbit-app-1），compose 自己认服务名，换项目名也不会失效。
	// 插件目录没挂 volume（镜像里 COPY 进去的），故只能 cp 进去。
	for _, id := range ids {
		jar := filepath.Join(outDir, id+".jar")
		report.Info("换插件包：%s.jar", id)
		cName, cBase := composeCommand()
		cArgs := append(cBase, "cp", jar, "app:/app/plugins/"+id+".jar")
		if err := shell.Run(RepoRoot(), cName, cArgs...); err != nil {
			return fmt.Errorf("复制插件包 %s 到容器失败：%w", id, err)
		}
	}

	// ③ 热加载：让运行中的实例换掉旧类加载器、重扫目录
	if err := reloadPlugins(base); err != nil {
		return err
	}

	// ④ **指纹核对**：增量发布最危险的失败是「以为换成功了、其实没换」——
	// 包名相同、内容不同，日志照样说成功。故发布后必须核对容器里那份与宿主刚打的
	// 那份逐字节一致。核对很便宜（两个 sha256sum），没理由省。
	if err := verifyPluginDigests(ids); err != nil {
		return err
	}

	pluginDeployStamp(ids)
	report.Info("增量发布完成：%d 个插件已更新（宿主镜像未动）", len(ids))
	return nil
}

// reloadPlugins 调插件热加载接口。
//
// **要走认证**：热加载是管理端点（`ctx.requireAdmin()`），匿名调会回 1002。
// 故先登录拿令牌再调——与 api_smoke 同一套登录逻辑。
func reloadPlugins(base string) error {
	token, err := login(base)
	if err != nil {
		return fmt.Errorf("登录失败（热加载要管理员令牌）：%w", err)
	}
	client := http.NewClient(30 * time.Second)
	resp, err := client.PostJSON(base+"/api/v1/plugins/reload", nil, authHeader(token))
	if err != nil {
		return fmt.Errorf("调插件热加载接口失败：%w", err)
	}
	if resp.StatusCode != 200 {
		return fmt.Errorf("插件热加载失败（HTTP %d）：查看日志 docker compose logs app", resp.StatusCode)
	}
	report.Info("插件已热加载（路由按记号回滚后重建，内核路由不受影响）")
	return nil
}

// pluginDeployTask 是 `deploy --plugins` 的入口。
type pluginDeployTask struct{}

func (pluginDeployTask) Run(opts []config.Option) error {
	return runPluginDeploy(nil)
}

func (pluginDeployTask) RunWith(opts []config.Option, args []string) error {
	return runPluginDeploy(args)
}

func (pluginDeployTask) Desc() string {
	return "增量发布插件（只换插件 jar + 热加载，不重建镜像）"
}

func init() { Register("deploy_plugins", pluginDeployTask{}) }

// runPluginDeploy 执行增量发布。
//
// 用法：`deploy_plugins <插件id…>` 或 `deploy_plugins --changed`。
func runPluginDeploy(args []string) error {
	port := envInt("APP_PORT", 8080)
	base := fmt.Sprintf("http://127.0.0.1:%d", port)

	var ids []string
	for _, a := range args {
		if strings.HasPrefix(a, "-") {
			continue
		}
		ids = append(ids, a)
	}
	if hasFlag(args, "--changed") {
		changed, err := changedPluginIDs("")
		if err != nil {
			return err
		}
		ids = changed
	}
	if len(ids) == 0 {
		return fmt.Errorf("用法：hermitix-orbit-tool deploy_plugins <插件id…> | --changed")
	}
	return deployPlugins(ids, base)
}

// pluginJarDigest 算插件包的 sha256（核对「容器里那份」与「宿主刚打的那份」一致）。
//
// 为什么要有：增量发布最危险的失败是「以为换成功了、其实没换」——包名相同、
// 内容不同，日志照样说成功。故发布后必须核对指纹。
func pluginJarDigest(path string) (string, error) {
	return sha256File(path)
}

// containerPluginDigest 取容器里某个插件包的 sha256。
func containerPluginDigest(id string) (string, error) {
	cName, cBase := composeCommand()
	cArgs := append(cBase, "exec", "-T", "app", "sha256sum", "/app/plugins/"+id+".jar")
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

// verifyAllPluginDigests 全量核对：宿主 target/plugins/*.jar ↔ 容器 /app/plugins/*.jar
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
func pluginDeployStamp(ids []string) {
	dir := filepath.Join(RepoRoot(), "var", "bg")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return
	}
	body := fmt.Sprintf("time=%s plugins=%s\n", time.Now().Format("2006-01-02 15:04:05"), strings.Join(ids, ","))
	_ = os.WriteFile(filepath.Join(dir, "deploy-plugins.log"), []byte(body), 0o644)
}
