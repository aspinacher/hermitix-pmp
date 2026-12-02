# -*- coding: utf-8 -*-
"""handoff_numbering.py —— 交接文档章节编号机检：`## N.` 标题必须 1..N 连续。

守护用户交接文档纪律的机器等价物（第七要素结构的可机检子集）。判据只认
章节编号序列，不强制段数——批次交接是七段（目标/范围/改动/验证/限制/
未完成/接手上下文），决策包与申请清单是六段或四段，结构不同但编号同样
必须自洽。断档/重复/不从 1 起即FAIL，堵三类真实缺陷：

  1) 漏章节：写串了删掉一节（如 5 缺失成 1,2,3,4,6,7）——正是「提前生成
     交接文档」或「删了未完成事项却忘重排编号」的典型痕记；
  2) 编号重复：复制粘贴段落忘改号（1,2,3,3,4…）；
  3) 首节非 1：文档从 `## 2.` 起笔（搬运片段入场）。

特殊结构豁免：正文引用他处标题的行不计（只认行首 `## N.`）；标题后缀
括注（如「## 4. 验证方式及结果（命令＋真实输出）」）编号照提，不误报。
空 handoffs/ 判 FAIL（范围漂移）。

用法：python tools/doclint/handoff_numbering.py（cwd 无关，按本文件位置锚定仓库根）。
"""

import os
import re
import sys

# 仓库根：从本文件位置向上查找含 tools/doclint/delivery_gate.py 的目录
# （结构锚定，不数层级、不依赖调用方 cwd，与 anchor_check.py 同一手法）
def find_repo_root(start):
    path = os.path.dirname(os.path.abspath(start))
    while True:
        if os.path.isfile(os.path.join(path, "tools", "doclint", "delivery_gate.py")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            raise SystemExit("交接编号校验：未找到仓库根（缺少 tools/doclint/delivery_gate.py）")
        path = parent


REPO_ROOT = find_repo_root(__file__)
HANDOFF_DIR = os.path.join(REPO_ROOT, "handoffs")
# 行首章节标题：`## N. …`（正文内嵌 Markdown 引用不计）
HEADING = re.compile(r"^## (\d+)\.")


def violations_for(path):
    name = os.path.basename(path)
    with open(path, encoding="utf-8") as f:
        nums = []
        for lineno, line in enumerate(f, 1):
            m = HEADING.match(line)
            if m:
                nums.append((int(m.group(1)), lineno))
    if not nums:
        return ["%s: 无编号章节标题（交接文档须以 `## N.` 编号组织）" % name]
    seq = [n for n, _ in nums]
    if seq[0] != 1:
        return ["%s: 首节编号为 %d，须从 1 起（第 %d 行）" % (name, seq[0], nums[0][1])]
    if seq != sorted(seq):
        return ["%s: 章节编号非递增，存在倒挂 %s（第 %d 行起）" % (name, seq, nums[seq.index(max(seq))][1])]
    expected = list(range(1, len(seq) + 1))
    if seq != expected:
        seen = set()
        detail = []
        for n, lineno in nums:
            if n in seen:
                detail.append("第 %d 行编号 %d 重复" % (lineno, n))
            seen.add(n)
        missing = sorted(set(expected) - seen)
        if missing:
            detail.append("缺失编号 %s" % missing)
        return ["%s: 章节编号非 1..N 连续：%s" % (name, "；".join(detail))]
    return []


def main():
    if not os.path.isdir(HANDOFF_DIR):
        print("交接编号校验 FAIL：handoffs/ 目录缺失——范围漂移")
        return 1
    files = sorted(
        os.path.join(HANDOFF_DIR, n)
        for n in os.listdir(HANDOFF_DIR)
        if n.endswith(".md") and os.path.isfile(os.path.join(HANDOFF_DIR, n))
    )
    if not files:
        print("交接编号校验 FAIL：handoffs/ 无 .md 文档——范围漂移")
        return 1

    violations = []
    for path in files:
        violations.extend(violations_for(path))

    if violations:
        print("交接编号校验 FAIL：%d 处章节编号缺陷：" % len(violations))
        for v in violations:
            print("  %s" % v)
        print("处置：补齐/重排 `## N.` 标题编号为 1..N 连续（断档、重复、不从 1 起均判缺陷）")
        return 1

    print("交接编号校验 PASS：handoffs/ %d 份文档章节编号全部 1..N 连续（无断档/重复/首节非 1）。" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())