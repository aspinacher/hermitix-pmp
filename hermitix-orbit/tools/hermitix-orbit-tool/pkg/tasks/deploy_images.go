package tasks

import (
	"fmt"
	"os"
	"strings"

	"hermitix-orbit/tool/pkg/report"
	"hermitix-orbit/tool/pkg/shell"
)

// 容器镜像的**国内镜像源**拉取（S-239，用户 2026-11-12 指示「容器镜像全部通过国内源进行拉取」）。
//
// 起因（2026-11-12 实测）：Docker Desktop 重置后本地镜像全空，`docker compose up`
// 要从 Docker Hub 拉镜像，而 registry-1.docker.io 直连不通（部署失败在半路）；
// 国内镜像源（daocloud / 1panel / rat.dev / xuanyuan）全部可达。
//
// 做法保持**仓库与 compose 干净**：compose 里的 image 仍是权威名（mysql:8.4 …），
// 拉取时换成「镜像源/权威名」拉下来，再 tag 回权威名。deploy 在 compose up 前
// 自动自检清单，缺哪个补哪个；手工补齐的镜像会被跳过（幂等）。
//
// **按 profile 过滤**（2026-11-12 首跑实测暴露）：编排里有 streaming / sso / agent /
// design 等**本次部署不起的**服务（kafka、keycloak 各约 0.7 GB）——只确保
// 「无 profile 的服务 ∪ 本次激活 profile 的服务」用到的镜像，别替用不到的 profile 白拉。
// 镜像源顺序即优先级；config 化（换项目/换源不改代码）归 V2-13 的工具链配置。
var registryMirrors = []string{
	"docker.m.daocloud.io",
	"docker.1panel.live",
	"hub.rat.dev",
	"docker.xuanyuan.me",
}

// quay.io 的镜像在 docker.io 镜像源里没有，走 daocloud 的 quay 专属源。
const quayMirror = "quay.m.daocloud.io"

// composeService 是编排里一个服务用到的镜像与其 profile 归属。
type composeService struct {
	image    string
	profiles []string
}

// parseComposeServices 按服务块解析编排文本（image + profiles）。
//
// 只认本仓库 compose 的实际缩进形态：服务名 2 空格、属性 4 空格、profiles 列表项 6 空格。
// 独立成纯函数是为可单测——profile 判错就是「该拉的没拉（部署半路炸）」或
// 「不该拉的白拉（2 GB 级浪费）」，2026-11-12 首跑已吃过后者。
func parseComposeServices(content string) []composeService {
	var out []composeService
	var cur *composeService
	var inProfiles bool
	for _, raw := range strings.Split(content, "\n") {
		line := strings.TrimRight(raw, "\r")
		t := strings.TrimSpace(line)
		if t == "" || strings.HasPrefix(t, "#") {
			continue
		}
		indent := len(line) - len(strings.TrimLeft(line, " "))
		// 服务名块：2 空格缩进、以冒号结尾、不是列表项
		if indent == 2 && strings.HasSuffix(t, ":") && !strings.HasPrefix(t, "-") {
			if cur != nil && cur.image != "" {
				out = append(out, *cur)
			}
			cur = &composeService{}
			inProfiles = false
			continue
		}
		if cur == nil {
			continue
		}
		if indent >= 4 && strings.HasPrefix(t, "image:") {
			cur.image = strings.TrimSpace(strings.TrimPrefix(t, "image:"))
			inProfiles = false
			continue
		}
		if indent >= 4 && strings.HasPrefix(t, "profiles:") {
			inProfiles = true
			// 行内形态 profiles: ["agent"]（本仓库用列表形态，行内顺手支持）
			rest := strings.TrimSpace(strings.TrimPrefix(t, "profiles:"))
			if strings.HasPrefix(rest, "[") {
				for _, p := range strings.Split(strings.Trim(rest, "[]"), ",") {
					if p = strings.Trim(strings.TrimSpace(p), "\"'"); p != "" {
						cur.profiles = append(cur.profiles, p)
					}
				}
				inProfiles = false
			}
			continue
		}
		if inProfiles && indent >= 6 && strings.HasPrefix(t, "- ") {
			cur.profiles = append(cur.profiles, strings.Trim(strings.TrimPrefix(t, "- "), "\"'"))
		}
	}
	if cur != nil && cur.image != "" {
		out = append(out, *cur)
	}
	return out
}

// neededImageRefs 取「本次部署真正要起」的服务镜像：
// 无 profile 的服务（默认栈）∪ 激活 profile 的服务；`:local` 是本地构建物，跳过。
func neededImageRefs(services []composeService, active map[string]bool) []string {
	var refs []string
	for _, s := range services {
		if s.image == "" || strings.HasSuffix(s.image, ":local") {
			continue
		}
		if len(s.profiles) > 0 {
			used := false
			for _, p := range s.profiles {
				if active[p] {
					used = true
					break
				}
			}
			if !used {
				continue
			}
		}
		refs = append(refs, s.image)
	}
	return refs
}

// mirrorCandidates 给出一个权威名在镜像源上的候选引用（按优先级）。
// 已带 registry 主机的引用（如 docker.m.daocloud.io/apache/kafka:latest）：
// 先试它自己（compose 里可能已写成镜像源路径），不再重复前缀；
// quay.io 走 daocloud 的 quay 专属源；官方镜像（无主机）逐个镜像源试。
// **主机判定不能用「含点」**——tag 本身带点（mysql:8.4），会误判成带主机（单测钉住）。
func mirrorCandidates(ref string) []string {
	host := ""
	if slash := strings.Index(ref, "/"); slash > 0 {
		first := ref[:slash]
		if strings.Contains(first, ".") || strings.Contains(first, ":") || first == "localhost" {
			host = first
		}
	}
	if host == "" {
		// 官方镜像（docker.io）：逐个国内镜像源。
		// **无命名空间的官方库镜像必须带 library/ 前缀**（2026-11-12 实测：
		// docker.m.daocloud.io/mysql:8.4 四源全败，library/mysql:8.4 一次到位；
		// 命名空间形态 prom/prometheus、rustfs/rustfs 不加 library/，实测可拉）。
		prefix := ""
		if !strings.Contains(ref, "/") {
			prefix = "library/"
		}
		out := make([]string, 0, len(registryMirrors))
		for _, m := range registryMirrors {
			out = append(out, m+"/"+prefix+ref)
		}
		return out
	}
	out := []string{ref}
	if host == "quay.io" {
		out = append(out, quayMirror+"/"+strings.TrimPrefix(ref, host+"/"))
		return out
	}
	for _, m := range registryMirrors {
		if m == host {
			continue
		}
		out = append(out, m+"/"+ref)
	}
	return out
}

// pullArgs 组装 docker pull 的参数：**显式钉 linux/amd64**（S-239 遗留）——
// 镜像源的 blob 曾出现 arch 漂移（oraclelinux:9-slim 拉下来构建镜像时 exec format error，
// 2026-11-12 B1④ 用 --platform linux/amd64 重拉验证 arch=amd64）；
// 不钉平台就是把这个风险放回去。平台值先写死：全仓编排目标都是 amd64；config 化归 V2-13。
func pullArgs(ref string) []string {
	return []string{"pull", "--platform", "linux/amd64", ref}
}

// ensureImages 确保本次部署要起的镜像全在本地：缺的按镜像源顺序拉取并 tag 回权威名。
// 全部就位（本来就有，或这次补齐了）才返回 nil——把「镜像缺失」这个失败
// 从 compose up 的半路挪到前面，报错也能点名是哪个镜像、试过哪些源。
func ensureImages(compose string, activeProfiles map[string]bool) error {
	data, err := os.ReadFile(compose)
	if err != nil {
		return fmt.Errorf("读编排失败：%w", err)
	}
	refs := neededImageRefs(parseComposeServices(string(data)), activeProfiles)
	var missing []string
	for _, ref := range refs {
		out, err := shell.Output(RepoRoot(), "docker", "images", "-q", ref)
		if err == nil && strings.TrimSpace(out) != "" {
			continue
		}
		missing = append(missing, ref)
	}
	if len(missing) == 0 {
		return nil
	}
	report.Header("补拉缺失镜像（经国内镜像源，S-239）")
	for _, ref := range missing {
		var pulled string
		for _, cand := range mirrorCandidates(ref) {
			report.Info("拉取 %s", cand)
			if err := shell.Run(RepoRoot(), "docker", pullArgs(cand)...); err == nil {
				pulled = cand
				break
			}
			report.Info("该源失败，换下一个")
		}
		if pulled == "" {
			return fmt.Errorf("镜像 %s 在所有配置的镜像源都拉不到（网络不通或镜像源未同步）", ref)
		}
		if pulled != ref {
			if err := shell.Run(RepoRoot(), "docker", "tag", pulled, ref); err != nil {
				return fmt.Errorf("重打 tag 失败 %s -> %s：%w", pulled, ref, err)
			}
			_ = shell.Run(RepoRoot(), "docker", "rmi", pulled) // 清掉镜像源名（镜像本体保留在权威名下）
		}
		report.Info("就位：%s", ref)
	}
	return nil
}
