package tasks

import (
	"fmt"
	"path/filepath"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// build_jmeter_plugin：构建 JMeter **后端监听器插件** jar（engine/jmeter-plugin）。
//
// 产物 target/hermitix-orbit-jmeter-plugin.jar 是 **Java 8 字节码**、JMeter 核心为
// provided——拷到 <JMETER_HOME>/lib/ext/ 重启即被 JMeter 识别（见压测执行机文档）。
// 与 agent 主工程共用同一份 sink 源码，这里只编 sink 包。
//
// 为什么要单独一个任务而不是并进 package：字节码级别不同（必须 8），
// 混在主工程的 package 里会互相污染。
type buildJMeterPluginTask struct{}

func (buildJMeterPluginTask) Run(opts []config.Option) error { return runBuildJMeterPlugin(opts) }

func (buildJMeterPluginTask) RunWith(opts []config.Option, _ []string) error {
	return runBuildJMeterPlugin(opts)
}

func (buildJMeterPluginTask) Desc() string {
	return "构建 JMeter 后端监听器插件 jar（Java 8 字节码）"
}

func init() { Register("build_jmeter_plugin", buildJMeterPluginTask{}) }

// jmeterPluginPom 是插件的 Maven 工程（相对仓库根）。
const jmeterPluginPom = "services/jmeter-plugin/pom.xml"

func runBuildJMeterPlugin(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	report.Header("构建 JMeter 插件")

	pom := filepath.Join(RepoRoot(), jmeterPluginPom)
	if !isFile(pom) {
		return fmt.Errorf("找不到插件工程：%s", jmeterPluginPom)
	}

	if err := runMaven(cfg, "-f", jmeterPluginPom, "-DskipTests", "package"); err != nil {
		return fmt.Errorf("JMeter 插件构建失败：%w", err)
	}

	jar := jmeterPluginJar()
	if isFile(jar) {
		report.Info("JMeter 插件成功：%s", jar)
	} else {
		report.Info("JMeter 插件构建成功（未在预期路径找到产物，可能被 relocation 改了名）")
	}
	return nil
}

// jmeterPluginJar 预期产物路径。
func jmeterPluginJar() string {
	return filepath.Join(RepoRoot(), "services", "jmeter-plugin", "target", "hermitix-orbit-jmeter-plugin.jar")
}
