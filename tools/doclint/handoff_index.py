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
"""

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

> 本文件由 `python tools/doclint/handoff_index.py` 自动生成，勿手改；刷新＝重跑该命令（cwd 无关，与 handoff_numbering.py 同款结构锚定）。索引只做跨篇检索与提交对账，不替代单篇内容；单篇内部结构由 `handoff_numbering.py` 机检。

## 1. 用途与刷新纪律

- 用途：按批次首次入库序给全部交接文档一本总账——文件名、主题（文档 H1）、首次提交短哈希与日期四列，支持「哪个批次写了什么、落在哪个提交」双向检索。
- 刷新时机：每批新交接文档 `git add` 并提交后重跑一次（`python tools/doclint/handoff_index.py`）；同批多篇同时入库时表内相邻，序次按 git 报告顺序。
- 与门禁分工：`handoff_numbering.py` 管单篇 `## N.` 1..N 连续（本索引自身同样受检）；本索引管跨篇台账，不设机检——漏刷的后果仅是索引缺行，可由任意一次刷新自愈，不产生错误事实。
- 表内「未提交」行＝文件已落盘但未入库，提交后重跑即转正。

## 2. 批次总表（按首次提交入库序）

| 序号 | 交接文档 | 主题（文档 H1） | 首次提交 | 日期 |
|---|---|---|---|---|
"""

EPILOGUE_NOTE = """
> 索引自身（本文件）不入表；批次总表行数＝handoffs/ 下批次交接文档数（不含本索引）。
"""


def render(rows):
    lines = [PROLOGUE.rstrip("\n")]
    for idx, (rel, title, commit) in enumerate(rows, 1):
        sha, date = commit if commit else ("未提交", "-")
        lines.append("| %d | [%s](%s) | %s | %s | %s |" % (idx, rel, rel, title, sha, date))
    lines.append(EPILOGUE_NOTE.rstrip("\n"))
    lines.append("")
    return "\n".join(lines)


def main():
    if not os.path.isdir(HANDOFF_DIR):
        print("交接索引生成 FAIL：handoffs/ 目录缺失——范围漂移")
        return 1

    names = sorted(
        n for n in os.listdir(HANDOFF_DIR)
        if n.endswith(".md") and os.path.isfile(os.path.join(HANDOFF_DIR, n))
        and n != INDEX_NAME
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

    content = render(ordered)
    with open(INDEX_PATH, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)

    print("交接索引生成 PASS：handoffs/README.md 台账 %d 行（已入库 %d 篇＋未提交 %d 篇）。"
          % (len(ordered), len(committed), len(pending)))
    return 0


if __name__ == "__main__":
    sys.exit(main())