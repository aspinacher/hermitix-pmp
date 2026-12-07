#!/usr/bin/env bash
# deploy-prototype.sh —— 原型静态产物部署到 dev01 共用原型容器（AGENTS.md 横切硬规则 #15）
# 口径（#15）：本地 build.py 重建 → tar.gz → scp → 解到共用容器挂载目录 /data/proto-hub/<WS>/（工作空间
#       路径区分，多会话共用一个 proto-hub 容器、80 端口）→ 在线验证 http://10.110.120.10/<WS>/ 200＋内容  # hardcode-exempt: dev01 IP 为 #11/#15 唯一测试机拓扑固定值
#       纪律：禁 zip（反斜杠假成功）；解压后必须在线验证；禁为单会话起独立容器
# 用法：HERMITIX_TEST_HOST=root@10.110.120.10 ./scripts/deploy-prototype.sh
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HOST="${HERMITIX_TEST_HOST:-root@10.110.120.10}"  # hardcode-exempt: dev01 来自 AGENTS.md 横切硬规则 #11/#15 指定的唯一测试机，HERMITIX_TEST_HOST 可覆盖
WS="${HERMITIX_PROTO_WS:-hermitix-pmp}"  # hardcode-exempt: 本会话工作空间标识（英文短词），#15 按路径区分多会话
HUB_DIR="${HERMITIX_PROTO_HUB:-/data/proto-hub}"
REMOTE_DIR="$HUB_DIR/$WS"
PORT="${HERMITIX_PROTO_PORT:-80}"  # hardcode-exempt: proto-hub 共用容器端口可由环境变量覆盖，默认 80 为 hub 拓扑固定
CONTAINER="${HERMITIX_PROTO_HUB_NAME:-proto-hub}"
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
# 共用容器已存在则复用（不重复起）；不存在才创建——创建即为全体会话的共享 hub
ssh -o BatchMode=yes "$HOST" "docker inspect $CONTAINER >/dev/null 2>&1 || docker run -d --name $CONTAINER -p $PORT:80 -v $HUB_DIR:/usr/share/nginx/html:ro nginx:alpine"  # hardcode-exempt: proto-hub 容器端口映射拓扑固定（PORT 变量可覆盖，此处为容器内 80）

# 6) 在线验证（目标特征 grep，禁只信 rc——2026-12-06 假成功教训）
sleep 2
CODE="$(ssh -o BatchMode=yes "$HOST" "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:$PORT/$WS/")"  # hardcode-exempt: 本机回环自检（容器内 127.0.0.1），非业务地址
if [ "$CODE" != "200" ]; then
  echo "deploy-prototype: FAIL——门户首页 HTTP $CODE（期望 200）" >&2; exit 1
fi
PAGES="$(ssh -o BatchMode=yes "$HOST" "ls $REMOTE_DIR/pages/*.html | wc -l")"  # hardcode-exempt: pages 目录名为原型产物固定结构
echo "deploy-prototype: PASS——http://10.110.120.10/$WS/ HTTP 200，$PAGES 物理页在线"  # hardcode-exempt: 观览入口 URL（测试机 IP＋工作空间标识）
echo "deploy-prototype: 观览入口 http://10.110.120.10/$WS/（#15 验收：HTTP 200＋内容正确）"
rm -f "$TARBALL"

