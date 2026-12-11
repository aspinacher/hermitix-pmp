#!/usr/bin/env bash
# verify-all.sh —— BASE-04 可复探证据流水线（不依赖外部实例部分）
#
# 顺序执行四类本地门禁：docs（三件交付物结构门禁＋源码反硬编码＋交接编号校验＋交接索引新鲜度校验＋D1 引用存在性）／原型六步（生成→EXTRA 规格校验＋§4.1 pri 规则机检→产后验收→FR 锚点→设计契约机检→零漂移指纹）／前端类型测试构建／后端测试构建。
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

gate_docs() {
  python tools/srclint/input_guard.py &&
python tools/doclint/delivery_gate.py &&
  python tools/srclint/anti_hardcode.py &&
  python tools/doclint/handoff_numbering.py &&
  python tools/doclint/handoff_index.py --check &&
  python tools/doclint/dgate.py &&
  python tools/doclint/standards_audit.py &&
  python tools/doclint/requirement_quality.py && \
  python tools/doclint/yaml_audit.py && \
  python tools/doclint/changelog_audit.py
}

gate_prototype() {
  python product/prototypes/tools/build.py &&
  python product/prototypes/tools/validate.py &&
  python product/prototypes/tools/verify_output.py &&
  python product/prototypes/tools/anchor_check.py &&
  python product/prototypes/tools/design_audit.py &&
  python product/prototypes/tools/page_quality.py &&
  python product/prototypes/tools/semantic_audit.py &&
  python product/prototypes/tools/zero_drift.py
}

# npm 不在 PATH（本仓环境事实，2026-12-05 双入口对齐批改为直跑等价三步）：
# 规范形态 npm ci && npm run verify（＝typecheck＋test＋build）在 npm 可用时恢复；
# 现以 bundled node 直跑 node_modules 内 tsc/vitest/vite（与证据流水线历来执行方式一致）。
gate_frontend() { ( cd hermitix-web && node node_modules/typescript/bin/tsc --noEmit \
  && node node_modules/vitest/vitest.mjs run \
  && node node_modules/vite/bin/vite.js build ); }

gate_backend() { ( cd hermitix-orbit && ./mvnw clean verify --no-transfer-progress ); }

# IT 执行守恒门禁（禁「IT 全 PASS」假绿）：*IT 源文件数 == failsafe 报告数 == 报告用例数>0。
# 紧跟 backend gate——报告由该次构建产出，核对「宣称执行的 IT」与「实际执行证据」一一对应。
gate_it_coverage() { python tools/srclint/it_coverage_check.py; }
gate_endpoint() { python tools/doclint/endpoint_audit.py; }

# 证据摘要由 scripts/evidence_summary.py 单一写入（bash/PS 两入口共用同一证据契约）
write_summary() {
  python scripts/evidence_summary.py "$RUN_ID" "$EV_DIR" "$VERDICT" "$HEAD_SHA" "$STARTED_AT" \
    ${GATES[@]+"${GATES[@]}"} || {
      printf 'verify-all: 证据摘要写入失败\n' >&2
      exit 1
    }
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
run_gate it-coverage gate_it_coverage
run_gate endpoint gate_endpoint

write_summary
printf '\n全部 gate PASS。证据已落盘：%s\n' "$EV_DIR"
printf '判定：%s（附 summary.md ／ summary.json）\n' "$VERDICT"
exit 0