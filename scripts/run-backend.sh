#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# 后端监听端口无代码兜底默认：缺 HERMITIX_PORT 显式失败（反硬编码纪律）
: "${HERMITIX_PORT:?HERMITIX_PORT must be set (backend server port)}"
# shellcheck source=dev-env.sh
source "$REPO_ROOT/scripts/dev-env.sh" >/dev/null
JAR="$REPO_ROOT/hermitix-orbit/hermitix-app/target/hermitix-app-0.1.0-SNAPSHOT.jar"
if [ ! -f "$JAR" ]; then
  printf 'Backend artifact missing; run ./scripts/mvnw clean verify first\n' >&2
  exit 1
fi
exec "$JAVA_HOME/bin/java" \
  -Djava.io.tmpdir="$HERMITIX_TMP_DIR" \
  -jar "$JAR" "$@"
