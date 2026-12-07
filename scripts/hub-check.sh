#!/usr/bin/env bash
# hub-check.sh —— 本工作空间原型在 dev01 共用容器的在线自检（#15 验收的最小复跑）  # hardcode-exempt: URL/IP 均为 #11/#15 dev01 拓扑固定值
# 只验本会话路径（http://10.110.120.10/<WS>/），不碰其他会话内容；机器不可达即 FAIL。
set -euo pipefail
HOST="${HERMITIX_TEST_HOST:-root@10.110.120.10}"  # hardcode-exempt: dev01 来自 AGENTS.md #11/#15 唯一测试机
WS="${HERMITIX_PROTO_WS:-hermitix-pmp}"  # hardcode-exempt: 本会话工作空间标识（#15 路径分区）
ssh -o BatchMode=yes -o ConnectTimeout=8 "$HOST" "docker inspect proto-hub >/dev/null" || { echo "hub-check: FAIL——共用容器 proto-hub 不存在"; exit 1; }
CODE="$(ssh -o BatchMode=yes "$HOST" "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:80/$WS/")"  # hardcode-exempt: 容器内回环自检
if [ "$CODE" != "200" ]; then echo "hub-check: FAIL——/$WS/ HTTP $CODE"; exit 1; fi
PAGES="$(ssh -o BatchMode=yes "$HOST" "ls /data/proto-hub/$WS/pages/*.html 2>/dev/null | wc -l")"  # hardcode-exempt: hub 挂载点＋原型 pages 结构为 #15 拓扑固定值
# 内容特征抽检（2026-12-06 八轮修复的关键锚点——机器恢复后一条命令验收全批）
FEAT="$(ssh -o BatchMode=yes "$HOST" "curl -s http://127.0.0.1:80/$WS/pages/m01-11-system-info.html" || true  # hardcode-exempt: 容器内回环抽检页（127.0.0.1）)"
ok_feat=1
echo "$FEAT" | grep -q "<b>62</b>" || { echo "hub-check: 特征缺失——stats 值域 DOM（<b>值</b>）"; ok_feat=0; }
echo "$FEAT" | grep -q "在线率" || { echo "hub-check: 特征缺失——在线率（量纲修正）"; ok_feat=0; }
echo "$FEAT" | grep -q "测试环境" || { echo "hub-check: 特征缺失——环境筛选池"; ok_feat=0; }
echo "$FEAT" | grep -q "服务版本" || { echo "hub-check: 特征缺失——检查项列"; ok_feat=0; }
if [ "$ok_feat" != "1" ]; then exit 1; fi
echo "hub-check: 特征抽检 PASS（stats DOM／在线率量纲／环境筛选池／检查项配对）"
echo "hub-check: PASS——http://10.110.120.10/$WS/ HTTP 200，$PAGES 物理页"  # hardcode-exempt: 观览入口 URL（#11/#15 拓扑固定）
