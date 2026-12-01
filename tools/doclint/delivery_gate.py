#!/usr/bin/env python3
"""Validate the three current review deliverables without legacy assumptions."""
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DOCS = REPO / "docs"
EXPECTED = {
    "需求文档-v1.md": ["## 1. 项目背景与目标", "## 5. 功能需求", "## 7. 非功能需求", "## 9. 验收标准", "## 10. 待确认问题"],
    "解决方案-v1.md": ["## 1. 需求拆解与方案响应", "## 3. 总体设计", "## 4. 关键流程与边界", "## 5. 关键技术决策与取舍"],
    "实施计划-v1.md": ["## 2. 阶段与里程碑", "## 3. 最小可交付任务拆解", "## 4. 时间安排与责任分工", "## 7. 风险应对"],
}


def count(text, pattern):
    return len(set(re.findall(pattern, text, re.M)))


def main():
    errors = []
    actual = {path.name for path in DOCS.glob("*.md")}
    if actual != set(EXPECTED):
        errors.append(f"docs files mismatch: {sorted(actual)}")
    texts = {}
    for name, headings in EXPECTED.items():
        path = DOCS / name
        if not path.is_file():
            continue
        text = path.read_text(encoding="utf-8")
        texts[name] = text
        for heading in headings:
            if heading not in text:
                errors.append(f"{name}: missing heading {heading}")
        if "评审稿" not in text:
            errors.append(f"{name}: review status missing")
        if re.search(r"\b(?:TODO|TBD)\b", text):
            errors.append(f"{name}: unresolved placeholder found")
        for target in re.findall(r"\[[^]]+\]\(([^)]+\.md)\)", text):
            if "://" in target:
                continue
            if not (path.parent / target).resolve().is_file():
                errors.append(f"{name}: broken link {target}")

    req = texts.get("需求文档-v1.md", "")
    counts = {
        "FR": count(req, r"^\| (FR-M\d{2}) \|"),
        "IR": count(req, r"^\| (IR-\d{2}) "),
        "NFR": count(req, r"^\| (NFR-\d{2}) "),
        "Q": count(req, r"^\| (Q-\d{2}) "),
    }
    expected_counts = {"FR": 26, "IR": 17, "NFR": 11, "Q": 15}
    if counts != expected_counts:
        errors.append(f"requirement counts mismatch: {counts}")

    plan = texts.get("实施计划-v1.md", "")
    task_pattern = r"^\| ((?:BASE|AUTH|CORE|MGMT|QA|PERF|EXEC|MOCK|SEED|DATA|REL|KNOW|OPS|OPT)-\d{2}) \|.*\| P[012] \| [^|]+ \|$"
    tasks = re.findall(task_pattern, plan, re.M)
    if len(tasks) != 39 or len(set(tasks)) != 39:
        errors.append(f"task count/uniqueness mismatch: total={len(tasks)} unique={len(set(tasks))}")
    for milestone in range(6):
        if f"M{milestone}" not in plan:
            errors.append(f"plan: milestone M{milestone} missing")

    if errors:
        print("DELIVERY_GATE: FAIL")
        for error in errors:
            print("- " + error)
        return 1
    print(
        "DELIVERY_GATE: PASS "
        f"docs={len(texts)} FR={counts['FR']} IR={counts['IR']} "
        f"NFR={counts['NFR']} Q={counts['Q']} tasks={len(tasks)} milestones=6"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
