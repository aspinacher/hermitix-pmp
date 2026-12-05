#!/usr/bin/env bash
# Load an isolated Java 25 / Maven / Node development environment.
# Usage: source scripts/dev-env.sh

set -u

HERMITIX_REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
HERMITIX_TMP_DIR="${HERMITIX_TMP_DIR:-$HERMITIX_REPO_ROOT/.tmp}"
if command -v cygpath >/dev/null 2>&1; then
  HERMITIX_TMP_DIR="$(cygpath -m "$HERMITIX_TMP_DIR")"
fi
export HERMITIX_TMP_DIR
export TMP="$HERMITIX_TMP_DIR"
export TEMP="$HERMITIX_TMP_DIR"
export TMPDIR="$HERMITIX_TMP_DIR"
export NODE_COMPILE_CACHE="${NODE_COMPILE_CACHE:-$HERMITIX_TMP_DIR/node-compile-cache}"
mkdir -p "$HERMITIX_TMP_DIR/java" "$HERMITIX_TMP_DIR/maven/repository" "$HERMITIX_TMP_DIR/npm" "$NODE_COMPILE_CACHE"

_hermitix_java_major() {
  local raw
  raw="$("$1/bin/java" -version 2>&1 | head -n 1)" || return 1
  case "$raw" in
    *\"*\"*) raw="${raw#*\"}"; raw="${raw%%\"*}" ;;
  esac
  printf '%s\n' "${raw%%.*}"
}

_hermitix_find_jdk() {
  local candidate
  if [ -n "${HERMITIX_JDK_HOME:-}" ]; then
    candidate="$HERMITIX_JDK_HOME"
  elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ] && [ "$(_hermitix_java_major "$JAVA_HOME")" = "25" ]; then
    candidate="$JAVA_HOME"
  else
    candidate=""
    for candidate in "$HERMITIX_REPO_ROOT"/.tmp/toolchain/jdk-25* "$HOME"/.jdks/jdk-25*; do
      [ -x "$candidate/bin/java" ] || continue
      [ "$(_hermitix_java_major "$candidate")" = "25" ] && break
      candidate=""
    done
  fi
  if [ -z "$candidate" ] || [ ! -x "$candidate/bin/java" ]; then
    printf 'dev-env: JDK 25 not found; set HERMITIX_JDK_HOME\n' >&2
    return 1
  fi
  if [ "$(_hermitix_java_major "$candidate")" != "25" ]; then
    printf 'dev-env: HERMITIX_JDK_HOME is not Java 25: %s\n' "$candidate" >&2
    return 1
  fi
  printf '%s\n' "$candidate"
}

_hermitix_find_maven() {
  local candidate
  if [ -n "${HERMITIX_MAVEN_HOME:-}" ]; then
    candidate="$HERMITIX_MAVEN_HOME"
  else
    candidate=""
    for candidate in "$HERMITIX_REPO_ROOT"/.tmp/toolchain/apache-maven-*; do
      [ -x "$candidate/bin/mvn" ] && break
      candidate=""
    done
  fi
  if [ -n "$candidate" ] && [ -x "$candidate/bin/mvn" ]; then
    printf '%s\n' "$candidate"
  elif command -v mvn >/dev/null 2>&1; then
    dirname "$(dirname "$(command -v mvn)")"
  else
    printf 'dev-env: Maven not found; set HERMITIX_MAVEN_HOME\n' >&2
    return 1
  fi
}

JAVA_HOME="$(_hermitix_find_jdk)" || {
  return 1 2>/dev/null || exit 1
}
MAVEN_HOME="$(_hermitix_find_maven)" || {
  return 1 2>/dev/null || exit 1
}
export JAVA_HOME MAVEN_HOME
export MAVEN_USER_HOME="${MAVEN_USER_HOME:-$HERMITIX_TMP_DIR/maven}"
export HERMITIX_MAVEN_REPO="${HERMITIX_MAVEN_REPO:-$MAVEN_USER_HOME/repository}"
export MAVEN_OPTS="${MAVEN_OPTS:-} -Djava.io.tmpdir=$HERMITIX_TMP_DIR/java"
export npm_config_cache="${npm_config_cache:-$HERMITIX_TMP_DIR/npm}"
export PATH="$JAVA_HOME/bin:$MAVEN_HOME/bin:$PATH"

printf 'JAVA_HOME=%s\nMAVEN_HOME=%s\nHERMITIX_TMP_DIR=%s\n' \
  "$JAVA_HOME" "$MAVEN_HOME" "$HERMITIX_TMP_DIR"
"$JAVA_HOME/bin/java" -version
"$MAVEN_HOME/bin/mvn" -version
node --version
# npm 不在 PATH 时降级：本仓前端以 bundled node 直跑 tsc/vitest/vite（未 npm ci），
# npm 仅在使用包管理器时需要——缺失不阻塞工具链初始化（2026-12-05 check-env FAIL 定位后修复）。
if command -v npm >/dev/null 2>&1; then
  npm --version
else
  printf 'npm: not on PATH (degraded, frontend uses bundled node directly)\n' >&2
fi
