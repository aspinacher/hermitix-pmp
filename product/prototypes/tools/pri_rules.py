# -*- coding: utf-8 -*-
"""pri_rules.py —— 视觉优先级（pri）规则机检（manifest × page-layout-spec §4.1）。

判据单一真源＝product/design-docs/page-layout-spec.md §4.1「机械化规则」**文档原文**：
  1. §4.1 规则级联齐全且顺序符合结构性不变量（R1／R2a-c／R3a-b／R4a-b，先匹配先定格）；
  2. manifest 每个物理页的 pri 必须可由级联定格值解释（缺失出处＝未登记例外）；
  3. 规则不得引用不存在的物理页（悬空引用）；
  4. §4.1 声明的分布（P0 N／P1 N／P2 N／P3 N）与总量（共 N 物理页）必须与 manifest 实算一致。

纪律：
- 本工具只做机检，**不在代码内维护规则副本**——改规则＝改 spec 文档 §4.1，
  门禁自动按新文档校验（跑得太死＝漏检，跑得太松＝空转）；
- 「域 ∈ {…}」集合型域规则（R1 条件范围域）按域展开（域内全部物理页定格）；
  「M09/M12/M16 域页」类域条款（R3a）不展开——域内配置页按 R4 定格，域条款先匹配会误夺，
  其页面由 R3b 明列＋第 2 条覆盖机检兜底（新页必须显式登列，不默认继承域档）；
- 规则条目增删＝结构性变更，须同步 CANONICAL_ORDER 并出具决策记录后方可放行。
"""
import io
import os
import re
import sys
from collections import Counter

TOOLS = os.path.dirname(os.path.abspath(__file__))
SPEC_PATH = os.path.abspath(os.path.join(TOOLS, "..", "..", "design-docs", "page-layout-spec.md"))

sys.path.insert(0, TOOLS)
from manifest import PAGES  # noqa: E402

LEVELS = ("P0", "P1", "P2", "P3")
# §4.1 规则级联的规范性顺序（先匹配先定格；结构性不变量，增删规则条目须出决策记录后同步）
CANONICAL_ORDER = ("R1", "R2a", "R2b", "R2c", "R3a", "R3b", "R4a", "R4b")
RULE_RE = re.compile(r"^\s*-\s+\*\*(R\d)([a-c])?\s*→\s*(P\d)\*\*")
SUB_RE = re.compile(r"^\s+-\s+(R\d[a-c])[^：]*：([^\n]+)$")
DOMAIN_SET_RE = re.compile(r"域\s*∈")       # 「域 ∈ {…}」集合型域规则标记
DOMAIN_TOKEN_RE = re.compile(r"M(\d{2})")   # 大写 MNN＝域代号（小写 mNN-KK＝页代号，不混用）
PAGE_RE = re.compile(r"m\d{2}-\d{2}")
CODE_RE = re.compile(r"^(m\d{2}-\d{2})")  # file 全名（mNN-KK-slug）→ 页代号（规则引用形态）
RANGE_RE = re.compile(r"m(\d{2})-(\d{2})\.\.(\d{2})")
SLASH_RE = re.compile(r"m(\d{2})-(\d{2})((?:/\d{2})+)")
DIST_RE = re.compile(r"P0\s*(\d+)／P1\s*(\d+)／P2\s*(\d+)／P3\s*(\d+)")
TOTAL_RE = re.compile(r"共\s*(\d+)\s*物理页")


def _section(text, header):
    """提取 '### <header>' 小节正文各行（至下一个 ## 或 ### 标题）；不存在返回 None。"""
    lines = text.splitlines()
    start = None
    for i, ln in enumerate(lines):
        if re.match(r"^###\s+" + re.escape(header), ln):
            start = i + 1
            break
    if start is None:
        return None
    out = []
    for ln in lines[start:]:
        if re.match(r"^#{2,3}\s", ln):
            break
        out.append(ln)
    return out


def _expand_pages(seg):
    """展开页代号：mNN-KK 单页／mNN-AA..BB 区间／mNN-AA/BB/CC 斜杠压缩；括注内页代号一并展开
    （跨层提级括注由级联顺序定格，不在此处特判）。"""
    pages = set()
    for mm, a, b in RANGE_RE.findall(seg):
        pages.update("m%s-%02d" % (mm, n) for n in range(int(a), int(b) + 1))
    for mm, a, rest in SLASH_RE.findall(seg):
        pages.add("m%s-%s" % (mm, a))
        pages.update("m%s-%s" % (mm, n) for n in re.findall(r"/(\d{2})", rest))
    pages.update(PAGE_RE.findall(seg))
    return pages


def _domains(content):
    """集合型域规则（「域 ∈ {…}」）的域代号集合；无该标记返回空集（见模块 docstring 纪律）。"""
    if not DOMAIN_SET_RE.search(content):
        return set()
    return {int(d) for d in DOMAIN_TOKEN_RE.findall(content)}


def parse_rules(spec_lines):
    """解析 §4.1 规则行 → [(rule_id, level, pages, domains)]，顺序＝文档级联顺序。
    结构违规（子规无父规／父子字母不符／父规行携带内容）直接 AssertionError。"""
    rules = []
    parent = None  # (rule_id, level)
    for ln in spec_lines:
        m = RULE_RE.match(ln)
        if m:
            rid = m.group(1) + (m.group(2) or "")
            content = ln.split("：", 1)[1] if "：" in ln else ""
            if m.group(2):  # 顶规直接带子字母（现行格式不存在）——防呆：无父可承
                raise AssertionError("§4.1 结构错误：顶规 %s 不应直接携带子字母" % rid)
            if rid == "R1":
                rules.append((rid, m.group(3), _expand_pages(content), _domains(content)))
                parent = None
                continue
            if content.strip():
                raise AssertionError("§4.1 结构错误：父规 %s 行携带内容（子规应为缩进条目）" % rid)
            parent = (rid, m.group(3))
            continue
        m = SUB_RE.match(ln)
        if m:
            rid, content = m.group(1), m.group(2)
            if parent is None or not rid.startswith(parent[0]):
                raise AssertionError("§4.1 结构错误：子规 %s 不在父规 %s 之下"
                                     % (rid, parent[0] if parent else "无"))
            rules.append((rid, parent[1], _expand_pages(content), _domains(content)))
    return rules


def check():
    """执行机检；全部通过返回 (物理页数, 级联顺序, 实算分布)，否则 AssertionError（消息含全部违规项）。"""
    def _load_spec():
        raw = io.open(SPEC_PATH, encoding="utf-8").read()
        lines = _section(raw, "4.1 机械化规则")
        parsed = parse_rules(lines) if lines else []
        # AGENTS 硬规则 22：母文件 §4.1 拆分后仅剩指针（解析不出级联）——改读分册
        if lines is not None and not parsed:
            import re as _re
            m = _re.search(r"page-layout-\S+-v1\.md", raw)
            if m:
                child = io.open(os.path.join(os.path.dirname(SPEC_PATH), m.group(0)),
                                encoding="utf-8").read()
                lines = _section(child, "4.1 机械化规则") or lines
        return lines
    spec_lines = _load_spec()
    if spec_lines is None:
        raise AssertionError("page-layout-spec.md 缺 §4.1「机械化规则」小节（pri 判据单一真源）")
    rules = parse_rules(spec_lines)
    if not rules:
        raise AssertionError("规则22⑨：§4.1 级联解析为空（拆分后母文件仅剩指针时未读分册）")
    order = tuple(r[0] for r in rules)
    if order != CANONICAL_ORDER:
        raise AssertionError("§4.1 规则级联顺序与结构性不变量不符：%s（期望 %s）"
                             % (list(order), list(CANONICAL_ORDER)))

    phys = [p for p in PAGES if not p["share"]]
    # 比对键＝页代号（mNN-KK）：manifest file 全名 vs §4.1 规则引用形态
    actual = {}
    for p in phys:
        cm = CODE_RE.match(p["file"])
        assert cm, "manifest file 名缺页代号前缀: %s" % p["file"]
        actual[cm.group(1)] = p["pri"]
    expect = {}
    for rid, level, pages, domains in rules:  # 先匹配先定格
        for pg in pages:
            expect.setdefault(pg, level)
        for d in domains:
            for f in actual:
                if f.startswith("m%02d-" % d):
                    expect.setdefault(f, level)

    errors = []
    stale = sorted(set(expect) - set(actual))
    if stale:
        errors.append("§4.1 规则引用不存在的物理页: %s" % stale)
    uncovered = sorted(set(actual) - set(expect))
    if uncovered:
        errors.append("物理页无 §4.1 规则出处（须明列或补规则）: %s" % uncovered)
    mism = sorted((f, expect[f], actual[f]) for f in expect
                  if f in actual and expect[f] != actual[f])
    if mism:
        errors.append("pri 与 §4.1 级联定格不符 %d 页（页, 期望, 实值）: %s" % (len(mism), mism))
    body = "\n".join(spec_lines)
    dm = DIST_RE.search(body)
    if not dm:
        errors.append("§4.1 未找到声明分布（形如 P0 N／P1 N／P2 N／P3 N）")
    else:
        declared = {"P0": int(dm.group(1)), "P1": int(dm.group(2)),
                    "P2": int(dm.group(3)), "P3": int(dm.group(4))}
        real = Counter(actual.values())
        if declared != dict(real):
            errors.append("§4.1 声明分布 %s 与 manifest 实算 %s 不符" % (declared, dict(real)))
    tm = TOTAL_RE.search(body)
    if not tm:
        errors.append("§4.1 未找到物理页总量声明（形如 共 N 物理页）")
    elif int(tm.group(1)) != len(phys):
        errors.append("§4.1 声明总量 %s 与 manifest 实算 %d 不符" % (tm.group(1), len(phys)))
    if errors:
        raise AssertionError("；".join(errors))
    return len(phys), list(order), dict(Counter(actual.values()))


if __name__ == "__main__":
    n, order, dist = check()
    print("视觉优先级规则机检 PASS：%d 物理页全部有 §4.1 规则出处（级联 %s）；"
          "分布 %s 与声明一致；规则引用零悬空" % (n, order, dist))