package tasks

import (
	"strings"
	"testing"
)

// S-239：镜像源候选的判定是「拉得到正确镜像」的前提，判错就是拉了个错仓库。
func TestMirrorCandidates(t *testing.T) {
	// 官方库镜像（无主机、无命名空间）：镜像源上必须带 library/ 前缀（2026-11-12 实测）
	if got := mirrorCandidates("mysql:8.4"); len(got) != 4 || got[0] != "docker.m.daocloud.io/library/mysql:8.4" {
		t.Fatalf("官方库镜像候选不对：%v", got)
	}
	// 命名空间镜像不加 library/（四源直拼）
	if got := mirrorCandidates("prom/prometheus:v2.53.0"); len(got) != 4 || got[0] != "docker.m.daocloud.io/prom/prometheus:v2.53.0" {
		t.Fatalf("命名空间镜像候选不对：%v", got)
	}
	// 命名空间镜像：镜像源 + 原命名空间
	if got := mirrorCandidates("rustfs/rustfs:latest"); len(got) != 4 || got[0] != "docker.m.daocloud.io/rustfs/rustfs:latest" {
		t.Fatalf("命名空间镜像候选不对：%v", got)
	}
	// 已带镜像源主机的引用：先试它自己，不重复前缀
	got := mirrorCandidates("docker.m.daocloud.io/apache/kafka:latest")
	if len(got) != 4 || got[0] != "docker.m.daocloud.io/apache/kafka:latest" {
		t.Fatalf("已带主机引用的候选不对：%v", got)
	}
	for _, c := range got {
		if strings.Count(c, "docker.m.daocloud.io") > 1 {
			t.Fatalf("镜像源前缀被重复：%v", got)
		}
	}
	// quay.io：走 daocloud 的 quay 专属源
	if got := mirrorCandidates("quay.io/keycloak/keycloak:latest"); len(got) != 2 || got[1] != "quay.m.daocloud.io/keycloak/keycloak:latest" {
		t.Fatalf("quay 候选不对：%v", got)
	}
}

// S-239 遗留：pull 必须**显式钉平台**——镜像源 blob 的 arch 漂移曾让 oraclelinux:9-slim
// 构建镜像时 exec format error（2026-11-12 B1④ 实测重拉验证）；漏掉 --platform 就是把风险放回去。
func TestPullArgsPinsPlatform(t *testing.T) {
	got := pullArgs("docker.m.daocloud.io/library/oraclelinux:9-slim")
	want := []string{"pull", "--platform", "linux/amd64", "docker.m.daocloud.io/library/oraclelinux:9-slim"}
	if strings.Join(got, " ") != strings.Join(want, " ") {
		t.Fatalf("pull 参数应显式钉 linux/amd64：%v", got)
	}
}

// profile 过滤：本次部署要起的服务才补镜像——判错就是「该拉的没拉」或「白拉 2 GB」。
func TestNeededImageRefs(t *testing.T) {
	content := "services:\n" +
		"  db:\n" +
		"    image: mysql:8.4\n" +
		"  app:\n" +
		"    image: hermitix-orbit:local\n" +
		"    build: .\n" +
		"  influxdb:\n" +
		"    image: influxdb:1.8-alpine\n" +
		"    profiles: [\"observability\"]\n" +
		"  kafka:\n" +
		"    image: docker.m.daocloud.io/apache/kafka:latest\n" +
		"    profiles:\n" +
		"      - \"streaming\"\n" +
		"  keycloak:\n" +
		"    image: quay.io/keycloak/keycloak:latest\n" +
		"    profiles:\n" +
		"      - \"sso\"\n"
	services := parseComposeServices(content)
	if len(services) != 5 {
		t.Fatalf("服务块解析数不对：%d（%+v）", len(services), services)
	}
	// 默认部署（observability）：mysql + influxdb；kafka/keycloak（别的 profile）不拉；:local 不拉
	refs := neededImageRefs(services, map[string]bool{"observability": true})
	if len(refs) != 2 || refs[0] != "mysql:8.4" || refs[1] != "influxdb:1.8-alpine" {
		t.Fatalf("默认部署镜像清单不对：%v", refs)
	}
	// 不带可观测：只有 mysql
	if refs := neededImageRefs(services, map[string]bool{}); len(refs) != 1 || refs[0] != "mysql:8.4" {
		t.Fatalf("--no-observability 清单不对：%v", refs)
	}
}
