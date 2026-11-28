#!/usr/bin/env bash
# hermitix-pmp 本地开发环境自举（bash / Git Bash / WSL）
#
# 用法：
#   source scripts/dev-env.sh          # 在当前 shell 里生效（导出 JAVA_HOME / PATH）
#   bash scripts/dev-env.sh             # 只打印解析结果，不污染父 shell
#
# JDK 25 解析优先级：
#   1) HERMITIX_JDK_HOME 环境变量（显式覆盖）
#   2) ~/.jdks/jdk-25* （本机 Temurin 25 默认位置）
#   3) JAVA_HOME 已经是 25 时沿用
#   4) 兜底：从 PATH 里的 java 反查其安装目录，且版本号为 25

set -u

_hermitix_target_major=25

# 读某个 java 可执行文件的版本号，形如 openjdk version "25.0.5" 2025-10-21
_hermitix_java_major() {
  local java_bin="$1" raw
  raw="$("$java_bin" -version 2>&1 | head -n 1)" || return 1
  # 形如 'openjdk version "25.0.5" 2025-10-21' / 'java version "1.8.0_452"'
  case "$raw" in
    *'"'*) raw="${raw#*\"}"; raw="${raw%%\"*}" ;;
  esac
  case "$raw" in
    1.*) echo "${raw%%.*}" | sed 's/^1$/8/' ;;
    *)   echo "${raw%%.*}" ;;
  esac
}

_hermitix_resolve_jdk() {
  local candidate major

  # 1) 显式覆盖
  if [ -n "${HERMITIX_JDK_HOME:-}" ]; then
    if [ ! -x "$HERMITIX_JDK_HOME/bin/java" ]; then
      echo "dev-env.sh: HERMITIX_JDK_HOME='$HERMITIX_JDK_HOME' 下没有 bin/java" >&2
      return 1
    fi
    major="$(_hermitix_java_major "$HERMITIX_JDK_HOME/bin/java")"
    if [ "$major" != "$_hermitix_target_major" ]; then
      echo "dev-env.sh: HERMITIX_JDK_HOME='$HERMITIX_JDK_HOME' 是 Java $major，不是 $_hermitix_target_major" >&2
      return 1
    fi
    echo "$HERMITIX_JDK_HOME"
    return 0
  fi

  # 2) ~/.jdks/jdk-25*
  for candidate in "$HOME"/.jdks/jdk-25*; do
    [ -x "$candidate/bin/java" ] || continue
    major="$(_hermitix_java_major "$candidate/bin/java")"
    if [ "$major" = "$_hermitix_target_major" ]; then
      echo "$candidate"
      return 0
    fi
  done

  # 3) JAVA_HOME 已经是 25
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    major="$(_hermitix_java_major "$JAVA_HOME/bin/java")"
    if [ "$major" = "$_hermitix_target_major" ]; then
      echo "$JAVA_HOME"
      return 0
    fi
  fi

  # 4) PATH 里的 java 反查
  local java_on_path
  java_on_path="$(command -v java 2>/dev/null || true)"
  if [ -n "$java_on_path" ]; then
    major="$(_hermitix_java_major "$java_on_path")"
    if [ "$major" = "$_hermitix_target_major" ]; then
      # <jdk>/bin/java -> <jdk>
      local resolved
      resolved="$(cd "$(dirname "$java_on_path")/.." && pwd)"
      echo "$resolved"
      return 0
    fi
  fi

  echo "dev-env.sh: 找不到 JDK $_hermitix_target_major" >&2
  echo "  设置 HERMITIX_JDK_HOME=/path/to/jdk-25 后重试" >&2
  return 1
}

_hermitix_jdk_home="$(_hermitix_resolve_jdk)" || {
  echo "dev-env.sh: JDK $_hermitix_target_major 解析失败，退出" >&2
  return 1 2>/dev/null || exit 1
}

export JAVA_HOME="$_hermitix_jdk_home"
# PATH 前置：JAVA_HOME/bin 优先，其次去掉旧的 java 路径前缀
case ":$PATH:" in
  *":$JAVA_HOME/bin:"*) ;;
  *) export PATH="$JAVA_HOME/bin:$PATH" ;;
esac

echo "dev-env.sh: JAVA_HOME=$JAVA_HOME"
"$JAVA_HOME/bin/java" -version 2>&1 | head -n 1
