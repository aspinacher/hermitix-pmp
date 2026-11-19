package tasks

import (
	"fmt"
	"io"
	"os"
	"path/filepath"

	"hermitix-orbit/tool/pkg/config"
	"hermitix-orbit/tool/pkg/report"
)

// build_agent：在**宿主**构建压测执行机（agent）fat-jar，产出 target/hermitix-orbit-agent.jar。
//
// 为什么在宿主构建、而不是镜像里：与仓库根 Dockerfile 同一哲学——容器里是**另一套工具链**
// （OL9 的旧 Maven vs 宿主的 3.9.x），同一个构建两边结果可能不同，出问题要两处排查；
// 构建在宿主做一次、产物复用。镜像（services/agent/Dockerfile.agent）只负责
// 把这份 jar 摆进 JRE 运行，容器内不再执行 mvn。
//
// 产物路径 target/hermitix-orbit-agent.jar 是 .dockerignore 唯一放行的执行机产物——镜像 COPY 的
// 就是它，故构建后必须把 Maven 的输出（services/agent/target/hermitix-orbit-agent.jar）拷过去。
type buildAgentTask struct{}

func (buildAgentTask) Run(opts []config.Option) error { return runBuildAgent(opts) }

func (buildAgentTask) RunWith(opts []config.Option, _ []string) error { return runBuildAgent(opts) }

func (buildAgentTask) Desc() string {
	return "构建压测执行机 fat-jar（宿主 mvn → target/hermitix-orbit-agent.jar）"
}

func init() { Register("build_agent", buildAgentTask{}) }

// agentPom 是执行机的 Maven 工程（相对仓库根）。
const agentPom = "services/agent/pom.xml"

// agentJarProduced 是 Maven 直接产出的位置（finalName=hermitix-orbit-agent）。
func agentJarProduced() string {
	return filepath.Join(RepoRoot(), "services", "agent", "target", "hermitix-orbit-agent.jar")
}

// agentJarOut 是镜像取用的产物路径（仓库根相对，与 .dockerignore 放行项一致）。
func agentJarOut() string { return filepath.Join(RepoRoot(), "target", "hermitix-orbit-agent.jar") }

func runBuildAgent(opts []config.Option) error {
	cfg, err := config.Load(opts...)
	if err != nil {
		return err
	}
	report.Header("构建压测执行机")

	pom := filepath.Join(RepoRoot(), agentPom)
	if !isFile(pom) {
		return fmt.Errorf("找不到执行机工程：%s", agentPom)
	}
	// -DskipTests：执行机的端到端冒烟要真机 / 真引擎环境，不属于「打包」这一步
	if err := runMaven(cfg, "-f", agentPom, "-DskipTests", "package"); err != nil {
		return fmt.Errorf("执行机构建失败：%w", err)
	}

	produced := agentJarProduced()
	if !isFile(produced) {
		return fmt.Errorf("未在预期路径找到产物：%s（finalName 被改？）", relToRoot(produced))
	}
	if err := copyFile(produced, agentJarOut()); err != nil {
		return fmt.Errorf("拷贝产物到 target/ 失败：%w", err)
	}
	report.Info("执行机产物就位：%s", relToRoot(agentJarOut()))
	return nil
}

// copyFile 拷贝文件（覆盖目标）。
func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}
