#!/usr/bin/env python3
r'''changelog_audit.py —— 解法 §10 变更记录可追性门禁。

治「版本链断追」：解法变更记录每行必须能回到代码——含 7 位十六进制提交号，
或显式佐证注记（无法自指的首建行＝本批提交＋快照号形态）。

判据：cwd 无关逐级上跳找锚（与 yaml_audit 同款，不用 __file__ 链——execSync 实测挂）。
只验行内可追引用形态；哈希是否真在 git 历史属交付对表（已验，见 handoffs）。
'''
import io
import os
import re
import sys

ANCHOR = os.path.join("product", "prototypes", "tools", "build.py")


def find_repo_root():
    path = os.getcwd()
    for _ in range(8):
        if os.path.isfile(os.path.join(path, ANCHOR)):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            break
        path = parent
    raise SystemExit("changelog_audit: 未找到仓库根")


def main():
    repo = find_repo_root()
    sol_rel = "docs/方案文档/解决方案-v1.md"
    sol = io.open(os.path.join(repo, sol_rel), encoding="utf-8").read()
    i = sol.find("## 10. 变更记录")
    # AGENTS 硬规则 22 拆分后：母文件 §10 可能仅剩指针（记录迁至分册）——此时改读分册
    if i >= 0 and sol[i:i + 400].count("|") < 4:
        import re as _re
        m = _re.search(r"`(docs/方案文档/变更事件记录-v1\.md)`", sol)
        if m:
            sol = io.open(os.path.join(repo, m.group(1)), encoding="utf-8").read()
            i = sol.find("## 10. 变更记录")
    if i < 0:
        print("changelog_audit: 解法缺 §10 变更记录节")
        return 1
    sec = sol[i:]
    pattern = r"^\| \d{4}-\d{2}-\d{2} \| v[\d.]+ \|"
    lines = sec.split("\n")
    # 折行表格：记录行从 | date | vX | 起，到以 | 结尾的行止；提交引用取该记录的最后单元格
    records = []
    i = 0
    while i < len(lines):
        m = re.match(pattern, lines[i])
        if not m:
            i += 1
            continue
        start = i
        while i < len(lines) and not lines[i].rstrip().endswith("|"):
            i += 1
        block = "\n".join(lines[start:i + 1])
        cells = [c.strip() for c in block.split("|") if c.strip()]
        ver = cells[1] if len(cells) > 1 else "?"
        commit_cell = cells[-1] if cells else ""
        records.append((ver, commit_cell, block))
        i += 1
    if not records:
        print("changelog_audit: §10 无变更记录行")
        return 1
    errors = []
    for ver, commit_cell, block in records:
        # 合规形态：提交单元格含反引号包裹的 7 位哈希
        ok = re.search(r"`[0-9a-f]{7}`", commit_cell) is not None
        # 或显式佐证注记（无法自指的首建行：本批提交＋快照号同在提交列）
        ok = ok or ("本批提交" in commit_cell and re.search(r"`[0-9a-f]{7}`", commit_cell) is not None)
        if not ok:
            errors.append("%s 提交列无可追引用（既无反引号哈希也无快照佐证）" % ver)
    print("变更记录可追性机检：解法 §10 共 %d 条版本记录" % len(records))
    for e in errors:
        print("  GAP " + e)
    if errors:
        print("CHANGELOG_AUDIT: FAIL %d 处" % len(errors))
        return 1
    print("CHANGELOG_AUDIT: PASS（每行均可追溯到代码提交）")
    return 0


if __name__ == "__main__":
    sys.exit(main())

