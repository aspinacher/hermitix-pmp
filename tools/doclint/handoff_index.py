#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""handoff_index.py —— 交接文档索引台账生成器。

扫描 handoffs/ 全部批次交接文档，提取每篇 H1 主题与 git 首次入库提交
（短哈希＋日期），生成目录级索引 handoffs/README.md，解决「批次细节查
handoffs/」只能 ls 翻找的问题。与 render.py 生成 design-index.md 同一
模式：生成物勿手改，刷新＝重跑本命令。

职责边界：
  - 本生成器只做跨篇检索与提交对账，不判定单篇内容质量；
  - 单篇内部结构由 handoff_numbering.py 机检（`## N.` 1..N 连续），
    索引文件自身同样过该检，故本文件输出的两个章节从 1 起连续编号；
  - 数据来源只有两类真实输入：文件系统（文件名／H1）与 git 历史
    （首次入库提交）；取不到 git 历史的文件标「未提交」，不造占位值。

用法：python tools/doclint/handoff_index.py（cwd 无关，按本文件位置锚定仓库根）。
      python tools/doclint/handoff_index.py --check（仅校验新鲜度，不重写文件）。
"""

import io
import os
import re
import subprocess
import sys

# 仓库根：从本文件位置向上查找含 tools/doclint/delivery_gate.py 的目录
# （结构锚定，不数层级、不依赖调用方 cwd，与 handoff_numbering.py 同一手法）
def find_repo_root(start):
    path = os.path.dirname(os.path.abspath(start))
    while True:
        if os.path.isfile(os.path.join(path, "tools", "doclint", "delivery_gate.py")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            raise SystemExit("交接索引生成：未找到仓库根（缺少 tools/doclint/delivery_gate.py）")
        path = parent


REPO_ROOT = find_repo_root(__file__)
HANDOFF_DIR = os.path.join(REPO_ROOT, "handoffs")
INDEX_NAME = "README.md"
INDEX_PATH = os.path.join(HANDOFF_DIR, INDEX_NAME)

H1 = re.compile(r"^#\s+(.+?)\s*$")


def doc_title(path):
    """取文档首个 H1 行作主题；无 H1 回落文件名（去扩展名）。"""
    with open(path, encoding="utf-8") as f:
        for line in f:
            m = H1.match(line)
            if m:
                return m.group(1).strip()
    return os.path.basename(path)[:-3]


def first_commit(rel):
    """git 首次入库提交（短哈希＋日期）；无记录返回 None（未提交）。"""
    try:
        out = subprocess.run(
            ["git", "log", "--reverse", "--diff-filter=A", "--date=short",
             "--format=%h|%ad", "--", rel],
            cwd=REPO_ROOT, capture_output=True, text=True, check=False,
        )
    except OSError:
        return None
    first = (out.stdout or "").strip().splitlines()
    if out.returncode != 0 or not first or "|" not in first[0]:
        return None
    sha, date = first[0].split("|", 1)
    return sha, date


def commit_order_key(rel):
    """排序键：git 全史中该文件首次入库提交的时序位置（越早越小）。"""
    try:
        out = subprocess.run(
            ["git", "log", "--reverse", "--diff-filter=A", "--format=%H", "--", rel],
            cwd=REPO_ROOT, capture_output=True, text=True, check=False,
        )
    except OSError:
        return None
    shas = [s.strip() for s in (out.stdout or "").splitlines() if s.strip()]
    if out.returncode != 0 or not shas:
        return None
    full = subprocess.run(
        ["git", "log", "--reverse", "--format=%H"], cwd=REPO_ROOT,
        capture_output=True, text=True, check=False,
    )
    order = [s.strip() for s in (full.stdout or "").splitlines() if s.strip()]
    try:
        return order.index(shas[0])
    except ValueError:
        return None


PROLOGUE = """# 交接文档索引（handoffs/ 台账）

> 本文件由 `python tools/doclint/handoff_index.py` 自动生成，勿手改；刷新＝重跑该命令（cwd 无关，与 handoff_numbering.py 同款结构锚定）。新鲜度校验＝`python tools/doclint/handoff_index.py --check`（已挂 `scripts/verify-all.sh`／`.ps1` 的 docs gate）。索引只做跨篇检索与提交对账，不替代单篇内容；单篇内部结构由 `handoff_numbering.py` 机检。

## 1. 用途与刷新纪律

- 用途：按批次首次入库序给全部交接文档一本总账——文件名、主题（文档 H1）、首次提交短哈希与日期四列，支持「哪个批次写了什么、落在哪个提交」双向检索。
- 刷新时机：每批新交接文档 `git add` 并提交后重跑一次（`python tools/doclint/handoff_index.py`）；同批多篇同时入库时表内相邻，序次按 git 报告顺序。
- 与门禁分工：`handoff_numbering.py` 管单篇 `## N.` 1..N 连续（本索引自身同样受检）；本索引管跨篇台账，其**新鲜度由本工具 `--check` 机检**（docs gate 第五步）——行集与 handoffs/ 文件集不一致、或已入库行仍标「未提交」，即 FAIL，处置＝重跑生成器（自愈路径唯一且明确）。
- 表内「未提交」行＝文件已落盘但未入库，提交后重跑即转正。

## 2. 批次总表（按首次提交入库序）

| 序号 | 交接文档 | 主题（文档 H1） | 首次提交 | 日期 |
|---|---|---|---|---|
"""

EPILOGUE_NOTE = """
> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
"""


def render(rows, start_idx=1, prologue=None, epilogue=None):
    lines = [(prologue if prologue is not None else PROLOGUE).rstrip(chr(10))]
    for idx, (rel, title, commit) in enumerate(rows, start_idx):
        sha, date = commit if commit else (PENDING_MARK, "-")
        lines.append("| %d | [%s](%s) | %s | %s | %s |" % (idx, rel, rel, title, sha, date))
    lines.append((epilogue if epilogue is not None else EPILOGUE_NOTE).rstrip(chr(10)))
    lines.append("")
    return chr(10).join(lines)

ROW = re.compile(r"^\| \d+ \| \[([^\]]+)\]\(([^)]+)\) \|")
PENDING_MARK = "未提交"
ARCHIVE_PREFIX = 'README-LEDGER-'
KEEP_RECENT = 60


def scan_files():
    """handoffs/ 下批次交接文档相对路径集合（不含索引自身）。"""
    if not os.path.isdir(HANDOFF_DIR):
        return None
    return set(
        "handoffs/" + n
        for n in os.listdir(HANDOFF_DIR)
        if n.endswith(".md") and os.path.isfile(os.path.join(HANDOFF_DIR, n))
        and n != INDEX_NAME and not n.startswith(ARCHIVE_PREFIX)
    )


def check():
    """新鲜度机检：索引行集==handoffs/ 文件集，且已入库行不得仍标「未提交」。

    漏刷的两种真实形态都能堵：① 新文档入库后忘重跑→缺行／多行；
    ② 提交后忘重跑→行在但提交列仍是「未提交」。处置永远唯一：
    重跑 `python tools/doclint/handoff_index.py`（自愈）。
    """
    files = scan_files()
    if files is None:
        print("交接索引校验 FAIL：handoffs/ 目录缺失——范围漂移")
        return 1
    if not os.path.isfile(INDEX_PATH):
        print("交接索引校验 FAIL：handoffs/README.md 缺失——重跑"
              " python tools/doclint/handoff_index.py 生成")
        return 1

    rows = {}
    stale_pending = []
    index_files = [INDEX_PATH] + [os.path.join(HANDOFF_DIR, n) for n in sorted(os.listdir(HANDOFF_DIR)) if n.startswith(ARCHIVE_PREFIX) and n.endswith('.md')]
    all_lines = []
    for _p in index_files:
        if os.path.isfile(_p):
            all_lines += io.open(_p, encoding='utf-8').read().splitlines()
    for line in all_lines:
            m = ROW.match(line)
            if not m:
                continue
            rel = m.group(1).strip()
            # 行内「未提交」标记：提交列（倒数第二列）为未提交 即视为未转正
            cols = [c.strip() for c in line.strip().strip("|").split("|")]
            rows[rel] = cols

    missing = sorted(files - set(rows))
    extra = sorted(set(rows) - files)
    for rel in sorted(set(rows) & files):
        cols = rows[rel]
        if len(cols) >= 4 and cols[-2] == PENDING_MARK and first_commit(rel) is not None:
            stale_pending.append(rel)

    violations = []
    if missing:
        violations.append("索引缺行 %d 篇：%s" % (len(missing), "、".join(missing)))
    if extra:
        violations.append("索引多行 %d 条（文件已不在 handoffs/）：%s"
                          % (len(extra), "、".join(extra)))
    if stale_pending:
        violations.append("已入库但仍标「未提交」%d 篇：%s"
                          % (len(stale_pending), "、".join(stale_pending)))

    if violations:
        print("交接索引校验 FAIL：%s" % "；".join(violations))
        print("处置：重跑 python tools/doclint/handoff_index.py（刷新后自愈）")
        return 1

    print("交接索引校验 PASS：台账 %d 行与 handoffs/ %d 篇一致（无缺行／多行／滞留未提交标记）。"
          % (len(rows), len(files)))
    return 0


def main():
    if not os.path.isdir(HANDOFF_DIR):
        print("交接索引生成 FAIL：handoffs/ 目录缺失——范围漂移")
        return 1
    if "--check" in sys.argv[1:]:
        return check()

    names = sorted(
        n for n in os.listdir(HANDOFF_DIR)
        if n.endswith(".md") and os.path.isfile(os.path.join(HANDOFF_DIR, n))
        and n != INDEX_NAME and not n.startswith(ARCHIVE_PREFIX)
    )

    entries = []
    for name in names:
        path = os.path.join(HANDOFF_DIR, name)
        rel = "handoffs/" + name
        entries.append((rel, doc_title(path), first_commit(rel), commit_order_key(rel)))

    # 已入库的按首次提交时序升序；未入库（无 git 历史）排表尾，组内按文件名
    committed = [e for e in entries if e[3] is not None]
    pending = [e for e in entries if e[3] is None]
    committed.sort(key=lambda e: (e[3], e[0]))
    pending.sort(key=lambda e: e[0])
    ordered = [((rel, title, commit)) for rel, title, commit, _ in committed] + \
              [(rel, title, commit) for rel, title, commit, _ in pending]

    recent = ordered[-KEEP_RECENT:]
    older = ordered[:-KEEP_RECENT]
    by_year = {}
    for rel, title, commit in older:
        sha, date = commit if commit else (PENDING_MARK, '-')
        year = date[:10] if date and date != '-' else 'PENDING'
        by_year.setdefault(year, []).append((rel, title, commit))
    # 清理过期归档分册（本次 by_year 未覆盖的历史 ARCHIVE_PREFIX 文件）
    for n in os.listdir(HANDOFF_DIR):
        if n.startswith(ARCHIVE_PREFIX) and n.endswith('.md') and n != INDEX_NAME:
            stem = n[len(ARCHIVE_PREFIX):-3]
            if stem not in by_year:
                os.remove(os.path.join(HANDOFF_DIR, n))
                print('LEDGER-STALE-ARCHIVE-REMOVED', n)
    for year, rows in sorted(by_year.items()):
        apath = os.path.join(HANDOFF_DIR, ARCHIVE_PREFIX + year + '.md')
        ahead = []
        ahead.append('# HANDOFF-LEDGER-ARCHIVE-' + year)
        ahead.append('')
        ahead.append('| DOC-VERSION | v1.0（2026-12-07 SPLIT） | DOC-STATUS | REVIEW | MOTHER | handoffs/README.md |')
        ahead.append('')
        ahead.append('> SPLIT-POINTER-LINE')
        ahead.append('')
        ahead.append('| # | HANDOFF-DOC | TITLE-H1 | STATUS-COMMIT | DATE |')
        ahead.append('|---|---|---|---|---|')
        ac = chr(10).join(ahead) + chr(10) + render(rows)
        if not ac.endswith(chr(10)):
            ac += chr(10)
        io.open(apath, 'w', encoding='utf-8', newline='\n').write(ac)
    archive_links = chr(12288) + "、".join("handoffs/" + ARCHIVE_PREFIX + y + ".md" for y in sorted(by_year)) or "无"
    pointer_lines = [
        "",
        "## 3. 归档指针（AGENTS 硬规则 22 拆分：近 %d 批在主索引，更早按提交年归档）" % KEEP_RECENT,
        "",
        "- 归档分册：%s" % archive_links,
        "- 全量台账合计：%d 份（本索引近 %d 批＋归档分册）" % (len(ordered), len(recent)),
        "- 校验口径：`--check` 合并主索引＋全部分册覆盖 handoffs/ 全部 .md",
    ]
    recent_prologue = PROLOGUE + chr(10) + chr(10).join(pointer_lines) + chr(10)
    content = render(recent, start_idx=len(older) + 1, prologue=recent_prologue)
    with open(INDEX_PATH, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)

    print("交接索引生成 PASS：handoffs/README.md 台账 %d 行（已入库 %d 篇＋未提交 %d 篇）。"
          % (len(ordered), len(committed), len(pending)))
    return 0


if __name__ == "__main__":
    sys.exit(main())