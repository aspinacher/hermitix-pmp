#!/usr/bin/env bash
# hub-check.sh —— 本工作空间原型在 dev01 共用容器的在线自检（#15 验收的最小复跑）
# 只验本会话路径（http://10.110.120.10/<WS>/），不碰其他会话内容；机器不可达即 FAIL。
set -euo pipefail
HOST="${HERMITIX_TEST_HOST:-root@10.110.120.10}"
WS="${HERMITIX_PROTO_WS:-hermitix-pmp}"
ssh -o BatchMode=yes -o ConnectTimeout=8 "$HOST" "docker inspect proto-hub >/dev/null" || { echo "hub-check: FAIL——共用容器 proto-hub 不存在"; exit 1; }
CODE="$(ssh -o BatchMode=yes "$HOST" "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:80/$WS/")"
if [ "$CODE" != "200" ]; then echo "hub-check: FAIL——/$WS/ HTTP $CODE"; exit 1; fi
PAGES="$(ssh -o BatchMode=yes "$HOST" "ls /data/proto-hub/$WS/pages/*.html 2>/dev/null | wc -l")"
echo "hub-check: PASS——http://10.110.120.10/$WS/ HTTP 200，$PAGES 物理页"
