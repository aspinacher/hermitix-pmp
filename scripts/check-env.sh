#!/usr/bin/env bash
# hermitix-pmp 本地环境体检（只读：检测并报告，不修改任何环境变量）
#
# 用法：bash scripts/check-env.sh
# 退出码：0 = 全部 PASS；1 = 有 FAIL

set -u

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT" || exit 1

FAIL_COUNT=0

pass() { printf 'PASS  %-22s %s\n' "$1" "$2"; }
fail() { printf 'FAIL  %-22s %s\n' "$1" "$2"; FAIL_COUNT=$((FAIL_COUNT + 1)); }
info() { printf 'INFO  %-22s %s\n' "$1" "$2"; }

echo "=== hermitix-pmp 环境体检 ==="
echo "repo root: $REPO_ROOT"
echo

# ---- JDK 25 ----
# 只读探测：优先 HERMITIX_JDK_HOME，再 ~/.jdks/jdk-25*，再 JAVA_HOME，最后 PATH
jdk_candidate=""
if [ -n "${HERMITIX_JDK_HOME:-}" ] && [ -x "$HERMITIX_JDK_HOME/bin/java" ]; then
  jdk_candidate="$HERMITIX_JDK_HOME"
else
  for c in "$HOME"/.jdks/jdk-25*; do
    [ -x "$c/bin/java" ] && { jdk_candidate="$c"; break; }
  done
  if [ -z "$jdk_candidate" ] && [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    jdk_candidate="$JAVA_HOME"
  fi
  if [ -z "$jdk_candidate" ] && command -v java >/dev/null 2>&1; then
    jdk_candidate="$(cd "$(dirname "$(command -v java)")/.." && pwd)"
  fi
fi

if [ -z "$jdk_candidate" ] || [ ! -x "$jdk_candidate/bin/java" ]; then
  fail "JDK" "未找到 java 可执行文件"
else
  jdk_line="$("$jdk_candidate/bin/java" -version 2>&1 | head -n 1)"
  jdk_ver="$jdk_line"
  case "$jdk_line" in
    *'"'*) jdk_ver="${jdk_line#*\"}"; jdk_ver="${jdk_ver%%\"*}" ;;
  esac
  case "$jdk_ver" in
    1.*) jdk_major="${jdk_ver%%.*}" ;;
    *)   jdk_major="${jdk_ver%%.*}" ;;
  esac
  if [ "$jdk_major" = "25" ]; then
    pass "JDK" "25 -> $jdk_candidate ($jdk_line)"
  else
    fail "JDK" "版本不是 25（实际 $jdk_major）-> $jdk_candidate ($jdk_line)"
  fi
fi

# ---- 当前需求与原型资产 ----
for required in \
  "docs/README.md" \
  "product/prototypes/tools/manifest.py" \
  "product/prototypes/tools/build.py" \
  "product/prototypes/tools/verify_output.py" \
  "tools/doclint/dgate.py"
do
  if [ -f "$required" ]; then
    pass "asset" "$required 存在"
  else
    fail "asset" "$required 缺失"
  fi
done

# ---- Node ----
if command -v node >/dev/null 2>&1; then
  node_v="$(node -v)"
  node_major="${node_v#v}"; node_major="${node_major%%.*}"
  if [ "$node_major" -ge 20 ] 2>/dev/null; then
    pass "node" "$node_v"
  else
    fail "node" "$node_v（期望 >= 20）"
  fi
else
  fail "node" "node 不在 PATH"
fi

# ---- pnpm ----
if command -v pnpm >/dev/null 2>&1; then
  pass "pnpm" "$(pnpm -v)"
else
  fail "pnpm" "pnpm 不在 PATH（前端依赖用 pnpm 安装）"
fi

# 新工程尚未建立，不检查已删除的旧锁文件或 node_modules。
# 新前端落地后必须增加新锁文件、类型检查、测试和构建检查。

# ---- Rust ----
if command -v cargo >/dev/null 2>&1; then
  pass "cargo" "$(cargo --version)"
else
  fail "cargo" "cargo 不在 PATH"
fi

# ---- Go ----
if command -v go >/dev/null 2>&1; then
  pass "go" "$(go version)"
else
  fail "go" "go 不在 PATH"
fi

# ---- Python（文档门禁脚本需要）----
if command -v python >/dev/null 2>&1; then
  pass "python" "$(python --version 2>&1)"
elif command -v python3 >/dev/null 2>&1; then
  pass "python" "$(python3 --version 2>&1)"
else
  fail "python" "python / python3 都不在 PATH（doclint 门禁需要）"
fi

echo
if [ "$FAIL_COUNT" -eq 0 ]; then
  echo "RESULT: PASS (0 failed)"
  exit 0
else
  echo "RESULT: FAIL ($FAIL_COUNT failed)"
  exit 1
fi
