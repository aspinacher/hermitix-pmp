#!/usr/bin/env bash
# serve-prototype.sh —— 原型静态预览服务（bash 平行入口）
#
# 用法（仓库根）：
#   bash scripts/serve-prototype.sh            # 默认 127.0.0.1:4173   # hardcode-exempt: 文档示例默认值，实际由下方 PORT 变量注入
#   HERMITIX_PROTO_PORT=4180 bash scripts/serve-prototype.sh   # hardcode-exempt: 文档示例覆盖值，演示 HERMITIX_PROTO_PORT 用法
#
# 口径：
#   - 服务目录＝product/prototypes（manifest 单一真源构建产物；改动后重跑 build.py）；
#   - 仅绑 127.0.0.1（工具自有参数，可覆盖；不对外暴露，不设代码兜底端口策略）；   # hardcode-exempt: 预览服务工具自有默认绑定地址，HERMITIX_PROTO_PORT 可覆盖
#   - python -m http.server（Gate 运行时同款 python；无需 npm/node 依赖）；
#   - 解释器按「真能跑」判定（WindowsApps 存根只在场不能跑，实测 2026-12-05）；
#   - Ctrl+C 停止；端口占用即失败并提示，不静默换端口；解释器不可用即失败并提示 .ps1 入口。
set -u

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PORT="${HERMITIX_PROTO_PORT:-4173}"   # hardcode-exempt: 原型预览默认端口属工具自有参数，与 dev socket 5173 同口径，HERMITIX_PROTO_PORT 可覆盖
DIR="$REPO_ROOT/product/prototypes"

if [ ! -f "$DIR/index.html" ]; then
  printf 'serve-prototype: %s/index.html 缺失——先跑 python product/prototypes/tools/build.py\n' "$DIR" >&2
  exit 1
fi

# 解释器选拔：存在≠可用（WindowsApps 存根 python3/python 只在场不能跑，实测 2026-12-05）
PY=""
for cand in python3 python; do
  if command -v "$cand" >/dev/null 2>&1 && "$cand" -c 'import sys' >/dev/null 2>&1; then
    PY="$cand"
    break
  fi
done
if [ -z "$PY" ]; then
  printf 'serve-prototype: python3/python 均不可用（在场≠能跑；WindowsApps 存根会静默失败）\n' >&2
  printf 'serve-prototype: 改用 PowerShell 入口：powershell -NoProfile -ExecutionPolicy Bypass -File scripts/serve-prototype.ps1\n' >&2
  exit 1
fi

printf '原型预览：http://127.0.0.1:%s/ （服务目录 %s，解释器 %s，Ctrl+C 停止）\n' "$PORT" "$DIR" "$PY"   # hardcode-exempt: 回显文案内置 localhost 预览地址，端口来自 PORT 变量
cd "$DIR" && exec "$PY" -m http.server "$PORT" --bind 127.0.0.1   # hardcode-exempt: 静态预览仅绑本机回环，属工具自有 socket 参数
