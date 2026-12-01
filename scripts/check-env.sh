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
  "docs/需求文档-v1.md" \
  "docs/解决方案-v1.md" \
  "docs/实施计划-v1.md" \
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

printf 'HERMITIX_TMP_DIR=%s\n' "$HERMITIX_TMP_DIR"
if [ "$FAILED" -eq 0 ]; then
  printf 'RESULT: PASS\n'
  exit 0
fi
printf 'RESULT: FAIL (%s checks)\n' "$FAILED"
exit 1
