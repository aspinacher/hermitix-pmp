#!/usr/bin/env bash
# Check the current engineering baseline in an isolated subprocess.
set -u
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FAILED=0

# shellcheck source=dev-env.sh
if ! source "$REPO_ROOT/scripts/dev-env.sh" >/dev/null; then
  printf 'FAIL  toolchain initialization\n'
  exit 1
fi

for required in \
  "docs/01_需求文档/需求文档-v1.md" \
  "docs/02_方案文档/解决方案-v1.md" \
  "docs/02_方案文档/实施计划-v1.md" \
  "hermitix-orbit/pom.xml" \
  "hermitix-orbit/lockfile.json" \
  "hermitix-web/package.json" \
  "hermitix-web/package-lock.json"
do
  if [ -f "$REPO_ROOT/$required" ]; then
    printf 'PASS  %s\n' "$required"
  else
    printf 'FAIL  %s missing\n' "$required"
    FAILED=$((FAILED + 1))
  fi
done

if [ "$(_hermitix_java_major "$JAVA_HOME")" = "25" ]; then
  printf 'PASS  Java 25\n'
else
  printf 'FAIL  Java 25\n'
  FAILED=$((FAILED + 1))
fi

NODE_VERSION="$(node --version)"
NODE_MAJOR="${NODE_VERSION#v}"
NODE_MAJOR="${NODE_MAJOR%%.*}"
if [ "$NODE_MAJOR" -ge 22 ]; then
  printf 'PASS  Node.js >= 22\n'
else
  printf 'FAIL  Node.js >= 22\n'
  FAILED=$((FAILED + 1))
fi

# scripts/ 下交付的 .ps1 必须带 UTF-8 BOM：PS 5.1 对无 BOM 脚本按系统 ANSI 代码页解码，
# 非 ASCII 内容会被乱码化并吞换行、造成解析错位（2026-12-02 实测踩坑）。
for ps1 in "$REPO_ROOT"/scripts/*.ps1; do
  [ -e "$ps1" ] || continue
  name="${ps1#"$REPO_ROOT"/}"
  if [ "$(head -c 3 "$ps1" | od -An -tx1 | tr -d ' \n')" = "efbbbf" ]; then
    printf 'PASS  UTF-8 BOM %s\n' "$name"
  else
    printf 'FAIL  UTF-8 BOM %s\n' "$name"
    FAILED=$((FAILED + 1))
  fi
done

printf 'HERMITIX_TMP_DIR=%s\n' "$HERMITIX_TMP_DIR"
if [ "$FAILED" -eq 0 ]; then
  printf 'RESULT: PASS\n'
  exit 0
fi
printf 'RESULT: FAIL (%s checks)\n' "$FAILED"
exit 1
