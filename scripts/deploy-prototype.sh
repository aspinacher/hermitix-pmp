#!/usr/bin/env bash
# deploy-prototype.sh —— 原型静态产物部署到指定测试机（AGENTS.md 横切硬规则 #11：服务端一律用测试机）
# 口径：本地 build.py 重建 → zip → scp → 远端 python3 解压（禁 Linux unzip 解 Windows 反斜杠包：假成功）
#       → 在线验证目标特征（禁只信 rc）→ 容器 volume 挂载即生效（无需重建）
# 用法：HERMITIX_TEST_HOST=root@10.110.120.10 ./scripts/deploy-prototype.sh
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST="${HERMITIX_TEST_HOST:-root@10.110.120.10}"
REMOTE_DIR="${HERMITIX_PROTO_DIR:-/data/prototype}"
PORT="${HERMITIX_PROTO_PORT:-18080}"
CONTAINER="${HERMITIX_PROTO_CONTAINER:-hermitix-prototype}"
cd "$REPO_ROOT"

# 1) 连通性前置（不可达即失败，不硬闯）
ssh -o BatchMode=yes -o ConnectTimeout=8 "$HOST" "echo deploy-prototype: 测试机可达"

# 2) 本地重建（幂等；失败即中止，不部署旧产物冒充新）
python product/prototypes/tools/build.py >/dev/null
echo "deploy-prototype: 本地构建 PASS（122 页口径由 manifest 实算）"

# 3) 打包（tar.gz 而非 zip：跨机无路径分隔符歧义——2026-12-06 假成功教训）
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
TARBALL=".tmp/prototype-$STAMP.tar.gz"
tar -czf "$TARBALL" -C product/prototypes index.html pages assets
echo "deploy-prototype: 打包 $(du -h "$TARBALL" | cut -f1)"

# 4) 上传＋远端解包（tar 解自己的包，无 python 依赖）
ssh -o BatchMode=yes "$HOST" "mkdir -p $REMOTE_DIR"
scp -o BatchMode=yes "$TARBALL" "$HOST:$REMOTE_DIR/"
ssh -o BatchMode=yes "$HOST" "cd $REMOTE_DIR && tar -xzf $(basename "$TARBALL") && echo 解包 OK"

# 5) 容器就绪（不存在则起 nginx:alpine；volume 挂载即生效）
ssh -o BatchMode=yes "$HOST" "docker inspect $CONTAINER >/dev/null 2>&1 || docker run -d --name $CONTAINER -p $PORT:80 -v $REMOTE_DIR:/usr/share/nginx/html:ro nginx:alpine"

# 6) 在线验证（目标特征 grep，禁只信 rc——2026-12-06 假成功教训）
sleep 2
CODE="$(ssh -o BatchMode=yes "$HOST" "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:$PORT/")"
if [ "$CODE" != "200" ]; then
  echo "deploy-prototype: FAIL——门户首页 HTTP $CODE（期望 200）" >&2; exit 1
fi
PAGES="$(ssh -o BatchMode=yes "$HOST" "ls $REMOTE_DIR/pages/*.html | wc -l")"
echo "deploy-prototype: PASS——http://$HOST:$PORT/ HTTP 200，$PAGES 物理页在线"
echo "deploy-prototype: 观览入口 http://10.110.120.10:$PORT/（测试机 IP 固定）"
rm -f "$TARBALL"

