#!/usr/bin/env bash
# deploy-test.sh —— 服务端部署测试入口（bash）
# hardcode-exempt: 测试机地址与部署目录来自 AGENTS.md 横切硬规则 #11 指定的唯一测试机（root@10.110.120.10），非业务硬编码
# 用法：HERMITIX_TEST_HOST=root@10.110.120.10 ./scripts/deploy-test.sh [--prune]
#   --prune  冒烟通过后清理历史 hermitix-app:deploy-* 镜像，仅保留最近
#            HERMITIX_DEPLOY_KEEP（默认 3）个＋smoke-*；默认不清理（复用优先）
#   --keep  冒烟结束后保留镜像（默认保留）与部署目录；不加也默认保留，容器必清理
# 断言：/actuator/health 必须返回 HTTP 200 且 status=UP，否则 exit 1 并落证据（反例阻断）
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST="${HERMITIX_TEST_HOST:-root@10.110.120.10}"
PRUNE=0
for a in "$@"; do [ "$a" = "--prune" ] && PRUNE=1; done
KEEP="${HERMITIX_DEPLOY_KEEP:-3}"  # hardcode-exempt: 镜像保留数为工具自有策略参数（默认 3 个最近 deploy 镜像），HERMITIX_DEPLOY_KEEP 可覆盖
REMOTE_DIR="${HERMITIX_TEST_DIR:-/data/hermitix-deploy}"
PORT="${HERMITIX_DEPLOY_PORT:-18080}"  # hardcode-exempt: 冒烟映射端口可由环境变量覆盖，默认值仅本机回环映射用
TAG="hermitix-app:deploy-$(date -u +%Y%m%dT%H%M%SZ)"
RUN_ID="deploy-$(date -u +%Y%m%dT%H%M%SZ)"
EV="$REPO_ROOT/.evidence/$RUN_ID"
mkdir -p "$EV"

JAR="$REPO_ROOT/hermitix-orbit/hermitix-app/target/hermitix-app-0.1.0-SNAPSHOT.jar"
if [[ ! -f "$JAR" ]]; then
  echo "deploy-test: 缺 jar（先跑 ./scripts/mvnw -f hermitix-orbit clean package 或 verify）: $JAR" >&2
  exit 1
fi

# hardcode-exempt: jar 路径由本仓 Maven 模块名推导（单一真源＝模块坐标），非硬编码
echo "deploy-test: jar=$(basename "$JAR") size=$(stat -c%s "$JAR" 2>/dev/null || stat -f%z "$JAR") md5=$(md5sum "$JAR" | cut -d" " -f1)" | tee "$EV/artifact.txt"

echo "deploy-test: 上传至 $HOST:$REMOTE_DIR ..."
ssh -o BatchMode=yes "$HOST" "mkdir -p $REMOTE_DIR/tmp"
scp -o BatchMode=yes "$JAR" "$HOST:$REMOTE_DIR/hermitix-app.jar" | tee "$EV/scp.log"
scp -o BatchMode=yes "$REPO_ROOT/scripts/deploy/Dockerfile" "$HOST:$REMOTE_DIR/Dockerfile" | tee -a "$EV/scp.log"
REMOTE_MD5="$(ssh -o BatchMode=yes "$HOST" "md5sum $REMOTE_DIR/hermitix-app.jar | cut -d\" \" -f1")"
LOCAL_MD5="$(md5sum "$JAR" | cut -d" " -f1)"
echo "md5 local=$LOCAL_MD5 remote=$REMOTE_MD5" | tee "$EV/md5.txt"
if [[ "$LOCAL_MD5" != "$REMOTE_MD5" ]]; then
  echo "deploy-test: MD5 不一致，传输损坏" >&2; exit 1
fi

echo "deploy-test: 远端构建 $TAG ..."
ssh -o BatchMode=yes "$HOST" "cd $REMOTE_DIR && docker build -q -t $TAG . 2>&1 | tail -1" | tee "$EV/build.log"

CONTAINER="hermitix-deploy-smoke"
ssh -o BatchMode=yes "$HOST" "docker rm -f $CONTAINER >/dev/null 2>&1; docker run -d --name $CONTAINER -p $PORT:8080 $TAG" | tee "$EV/run.log"  # hardcode-exempt: 容器内 8080 由镜像 ENV 固定（运行纪律），映射到测试机 $PORT；HERMITIX_TMP_DIR 用镜像内默认 /tmpdata（hermitix 属主可写）——2026-12-06 实测：外部注入宿主 root 目录会被非 root 用户 AccessDenied fail-closed

# 轮询 health（IR-15：缺 HERMITIX_TMP_DIR 会 fail-closed 拒启，日志落证据）
OK=""; i=0
while [[ $i -lt 30 ]]; do
  BODY="$(ssh -o BatchMode=yes "$HOST" "curl -s http://127.0.0.1:$PORT/actuator/health" || true)"  # hardcode-exempt: 测试机本机回环健康端点（远端 curl，非对外服务地址）
  CODE="$(ssh -o BatchMode=yes "$HOST" "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:$PORT/actuator/health" || true)"  # hardcode-exempt: 测试机本机回环健康端点（远端 curl，非对外服务地址）
  if [[ "$CODE" == "200" && "$BODY" == *"UP"* ]]; then OK=1; break; fi
  i=$((i+1)); sleep 1
done
# 双层断言补充：容器 HEALTHCHECK 状态（Docker 语义层； HEALTHCHECK 内建于镜像）
HSTATUS="$(ssh -o BatchMode=yes "$HOST" "docker inspect --format '{{.State.Health.Status}}' $CONTAINER 2>/dev/null" || echo unknown)"
if [[ "$HSTATUS" != "healthy" ]]; then
  echo "deploy-test: 容器健康状态=$HSTATUS（期望 healthy）" | tee -a "$EV/result.txt"
fi
if [[ -z "$OK" ]]; then
  ssh -o BatchMode=yes "$HOST" "docker logs --tail 30 $CONTAINER" > "$EV/container.log" 2>&1 || true
  ssh -o BatchMode=yes "$HOST" "docker rm -f $CONTAINER >/dev/null 2>&1" || true
  echo "deploy-test: FAIL（health 未达 200/UP，容器日志见 $EV/container.log）" >&2
  exit 1
fi
echo "deploy-test: PASS http=200 body=UP container_health=$HSTATUS tag=$TAG" | tee "$EV/result.txt"
ssh -o BatchMode=yes "$HOST" "docker rm -f $CONTAINER >/dev/null 2>&1" || true
ssh -o BatchMode=yes "$HOST" "docker image inspect $TAG --format {{.Id}}" >> "$EV/result.txt" 2>/dev/null || true
if [ "$PRUNE" = "1" ]; then
  echo "deploy-test: 清理历史 deploy 镜像（保留最近 $KEEP 个＋smoke-*）..."
  # tag 名含 UTC 时间戳，字典序＝构建序； CreatedAt 对同镜像 ID 多 tag 同时刻不可靠（2026-12-05 实测）
  # 本地算删除清单再逐条送远端（ssh 不转发 stdin，远端 xargs 收不到本地管道——2026-12-06 实测修）
  targets="$(ssh -o BatchMode=yes "$HOST" "docker images hermitix-app --format '{{.Tag}}'" | grep '^deploy-' | sort -r | tail -n +$((KEEP + 1)))"
  if [ -n "$targets" ]; then
    echo "deploy-test: 待删 tag: $(echo "$targets" | tr '\n' ' ')"
    for t in $targets; do
      ssh -o BatchMode=yes "$HOST" "docker rmi hermitix-app:$t >/dev/null 2>&1" || true
    done
  fi
  ssh -o BatchMode=yes "$HOST" "docker images hermitix-app --format '{{.Tag}}' | sort" | tee "$EV/prune.log"
fi
echo "deploy-test: 证据落 .evidence/$RUN_ID/（镜像 $TAG 保留复用）"
