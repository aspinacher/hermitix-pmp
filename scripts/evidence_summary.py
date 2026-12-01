#!/usr/bin/env python3
"""证据摘要写入器：BASE-04 可复探证据流水线的 summary.md / summary.json 单一实现。

用法（在仓库根执行，run_id 形如 20261202T031800Z）：
    python scripts/evidence_summary.py <run_id> <evidence_dir> <verdict> <head_sha> <started_at> [<gate> rc=<n> dur=<n>s]...

参数：
    run_id        证据运行标识（.evidence/run-<run_id>/）
    evidence_dir  证据目录绝对路径
    verdict       整体判定：PASS / FAIL
    head_sha      运行时的提交 SHA（未知为 unknown）
    started_at    起始时间（UTC ISO8601）
    gates         零到多个 gate 记录，格式 "name rc=0 dur=12s"

被 scripts/verify-all.sh 与 scripts/verify-all.ps1 共用：两个入口的证据格式必须一致，
供后续 CI 平台（Q-12 裁定后）按同一契约消费。
"""

import datetime
import json
import os
import sys

SCOPE_NOTE = (
    "本地四门禁＋原型零漂移；MySQL 真库/契约/CI 平台/浏览器流水线属 BASE-02 依赖，未覆盖"
)
SUMMARY_MD_BOUNDARY = (
    "边界：本流水线覆盖四类本地门禁与原型零漂移指纹；MySQL 真库数据验收、契约对面、"
    "CI 平台与浏览器端到端属 BASE-02/Q-12 依赖范围，未覆盖不视为通过。"
)


def parse_gates(raw_tokens):
    gates = []
    for token in raw_tokens:
        parts = token.split()
        if len(parts) != 3 or not parts[1].startswith("rc=") or not parts[2].startswith("dur="):
            raise SystemExit("evidence_summary: 非法 gate 记录 %r" % token)
        gates.append(
            {
                "gate": parts[0],
                "rc": int(parts[1][len("rc="):]),
                "dur": parts[2][len("dur="):],
            }
        )
    return gates


def main(argv):
    if len(argv) < 6:
        raise SystemExit(
            "usage: evidence_summary.py <run_id> <evidence_dir> <verdict> <head_sha> "
            "<started_at> [name rc=N dur=Ns]..."
        )
    run_id, evidence_dir, verdict, head_sha, started_at = argv[1:6]
    gates = parse_gates(argv[6:])
    ended_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    lines = [
        "# 证据摘要 %s" % run_id,
        "",
        "- 判定：**%s**" % verdict,
        "- 起始（UTC）：%s" % started_at,
        "- 结束（UTC）：%s" % ended_at,
        "- 提交：%s" % head_sha,
        "- 证据目录：.evidence/run-%s/" % run_id,
        "",
        "| gate | 结果 | 耗时 | 完整日志 |",
        "|---|---|---|---|",
    ]
    for entry in gates:
        gate_verdict = "PASS" if entry["rc"] == 0 else "FAIL"
        lines.append(
            "| %s | %s | %s | %s.log |" % (entry["gate"], gate_verdict, entry["dur"], entry["gate"])
        )
    lines.extend(["", SUMMARY_MD_BOUNDARY, ""])

    with open(os.path.join(evidence_dir, "summary.md"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines))

    payload = {
        "run": run_id,
        "verdict": verdict,
        "started_at": started_at,
        "head": head_sha,
        "evidence_dir": evidence_dir,
        "gates": gates,
        "scope_note": SCOPE_NOTE,
    }
    with open(os.path.join(evidence_dir, "summary.json"), "w", encoding="utf-8") as handle:
        json.dump(payload, handle, ensure_ascii=False, indent=2)
        handle.write("\n")


if __name__ == "__main__":
    main(sys.argv)