#!/usr/bin/env bash
# verify-all.sh —— BASE-04 可复探证据流水线（不依赖外部实例部分）
#
# 顺序执行四类本地门禁：文档门禁／原型生成＋产后验收＋零漂移指纹／前端类型测试构建／后端测试构建。
# 每个 gate 的完整输出与退出码落盘 .evidence/run-<UTC>/<gate>.log，并生成 summary.md/summary.json。
# 任一 gate 失败即整体阻断（退出码 1）：无证据状态不能标完成，反例必须能阻断。
#
# 用法：bash scripts/verify-all.sh
#
# 边界（不提前宣称就绪）：
#   - MySQL 真库数据验收、契约对面（需前后端双边切片）、CI 平台与浏览器端到端流水线
#     依赖 BASE-02 外部环境与 Q-12 平台裁定，不在本流水线范围；
#   - 本流水线只证明「本地四门禁＋原型零漂移」可通过，不代表任何业务切片验收。
set -u

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# 隔离工具链：JDK 25/Maven、统一临时目录；缺失即失败，不回落系统默认
# shellcheck source=scripts/dev-env.sh
source "$REPO_ROOT/scripts/dev-env.sh" || {
  printf 'verify-all: dev-env 加载失败（工具链或临时目录未就绪）\n' >&2
  exit 1
}

RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)"
EV_DIR="$REPO_ROOT/.evidence/run-$RUN_ID"
mkdir -p "$EV_DIR" || {
  printf 'verify-all: 无法创建证据目录 %s\n' "$EV_DIR" >&2
  exit 1
}

GATES=()
VERDICT="PASS"
HEAD_SHA="$(cd "$REPO_ROOT" && git rev-parse HEAD 2>/dev/null || echo unknown)"
STARTED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

gate_docs() { python tools/doclint/delivery_gate.py; }

gate_prototype() {
  python product/prototypes/tools/build.py &&
  python product/prototypes/tools/verify_output.py &&
  python - <<'PY'
import hashlib, os, subprocess, sys
root = os.getcwd()

def snap():
    h = {}
    for d in ("product/prototypes/pages", "product/prototypes/assets", "product/prototypes/index.html"):
        p = os.path.join(root, d)
        files = [p] if os.path.isfile(p) else [os.path.join(dp, fn) for dp, _, fns in os.walk(p) for fn in fns]
        for f in sorted(files):
            h[f] = hashlib.sha256(open(f, "rb").read()).hexdigest()
    return h

a = snap()
r = subprocess.run([sys.executable, "product/prototypes/tools/build.py"], capture_output=True, text=True)
if r.returncode != 0:
    sys.stderr.write(r.stdout + r.stderr)
    sys.exit("零漂移复核：重建失败")
b = snap()
diff = [k for k in a if a[k] != b[k]]
print("零漂移指纹：%d 文件，%s" % (len(a), "NONE（一致）" if not diff else "DRIFT: %s" % diff))
sys.exit(1 if diff else 0)
PY
}

gate_frontend() { ( cd hermitix-web && npm ci --no-audit --no-fund && npm run verify ); }

gate_backend() { ( cd hermitix-orbit && ./mvnw clean verify --no-transfer-progress ); }

write_summary() {
  {
    printf '# 证据摘要 %s\n\n' "$RUN_ID"
    printf -- '- 判定：**%s**\n' "$VERDICT"
    printf -- '- 起始（UTC）：%s\n' "$STARTED_AT"
    printf -- '- 结束（UTC）：%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    printf -- '- 提交：%s\n' "$HEAD_SHA"
    printf -- '- 证据目录：.evidence/run-%s/\n\n' "$RUN_ID"
    printf '| gate | 结果 | 耗时 | 完整日志 |\n|---|---|---|---|\n'
    local g name rest rc dur verdict
    for g in ${GATES[@]+"${GATES[@]}"}; do
      name="${g%% rc=*}"; rest="${g#* rc=}"; rc="${rest%% *}"; dur="${rest##*dur=}"
      [ "$rc" = "0" ] && verdict="PASS" || verdict="FAIL"
      printf '| %s | %s | %s | %s.log |\n' "$name" "$verdict" "$dur" "$name"
    done
    printf '\n边界：本流水线覆盖四类本地门禁与原型零漂移指纹；MySQL 真库数据验收、契约对面、CI 平台与浏览器端到端属 BASE-02/Q-12 依赖范围，未覆盖不视为通过。\n'
  } >"$EV_DIR/summary.md"
  EV_DIR="$EV_DIR" RUN_ID="$RUN_ID" VERDICT="$VERDICT" HEAD_SHA="$HEAD_SHA" STARTED_AT="$STARTED_AT" \
  GATES_JOINED="$(IFS='|'; echo "${GATES[*]-}")" python - >"$EV_DIR/summary.json" <<'PY'
import json, os
gates = [dict(zip(("gate", "rc", "dur"), (p.split()[0], int(p.split()[1].split("=")[1]), p.split()[2].split("=")[1])))
         for p in os.environ.get("GATES_JOINED", "").split("|") if p.strip()]
print(json.dumps({
    "run": os.environ["RUN_ID"],
    "verdict": os.environ["VERDICT"],
    "started_at": os.environ["STARTED_AT"],
    "head": os.environ["HEAD_SHA"],
    "evidence_dir": os.environ["EV_DIR"],
    "gates": gates,
    "scope_note": "本地四门禁＋原型零漂移；MySQL 真库/契约/CI 平台/浏览器流水线属 BASE-02 依赖，未覆盖",
}, ensure_ascii=False, indent=2))
PY
}

run_gate() {
  name="$1"; fn="$2"
  log="$EV_DIR/$name.log"
  printf '== %s ==\n' "$name"
  s="$(date -u +%s)"
  ( cd "$REPO_ROOT" && "$fn" ) >"$log" 2>&1
  rc=$?
  e="$(date -u +%s)"
  tail -n 3 "$log" | sed 's/^/    /'
  GATES+=("$name rc=$rc dur=$((e - s))s")
  if [ "$rc" -ne 0 ]; then
    VERDICT="FAIL"
    printf '    ↓ %s 失败（完整日志 %s），流水线阻断\n' "$name" "$log"
    write_summary
    printf '\n证据已落盘：%s（判定 FAIL）\n' "$EV_DIR"
    exit 1
  fi
  printf '    ↓ PASS（完整日志 %s）\n' "$log"
}

printf '证据流水线启动：%s\n' "$RUN_ID"
run_gate docs gate_docs
run_gate prototype gate_prototype
run_gate frontend gate_frontend
run_gate backend gate_backend

write_summary
printf '\n全部 gate PASS。证据已落盘：%s\n' "$EV_DIR"
printf '判定：%s（附 summary.md ／ summary.json）\n' "$VERDICT"
exit 0