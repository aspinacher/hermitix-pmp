# -*- coding: utf-8 -*-
"""design_audit.py —— 设计契约机检（原型 gate 第五步；审计批 2026-12-02 增补）。

覆盖现有四步门禁（build/validate/verify_output/anchor_check/zero_drift）未强制、
但书面契约明确的不变量——全部判据由 manifest 单一真源推导，不硬编码页数：

  1) 导航完整性（2026-12-05 晚双壳架构起改为分壳判据）：平台壳页（space=False）侧边导航
     须覆盖全部非 space 物理页；空间壳页（space=True）阶段导航须覆盖全部 space 物理页；
     跨壳可达由每页 brand→index.html（门户全量清单 127 行）保证，另立 brand 链接存在性判据；
  2) 相关页区块唯一：模板 page-links 与自定义 body 不重复渲染（审计批修复 6 页）；
  3) 主操作纪律：主操作区（page-head 动作条＋db-normal 视图，去 drawer/modal 与
     其它演示态）Primary 按钮 ≤1（design-style §3「一页一个」；form 页归表单提交）；
  4) HTML 标签配平（custom body 手搓区，防漏闭合标签）；
  5) <title> 格式＝「{manifest title} · hermitix orbit 原型」；
  6) body[data-page]＝文件名主干；
  7) 页头域注记 tag-dom 存在（design-style §5「每页 header 注记所属域」）。

空间壳页（manifest space=True）按设计使用空间二级导航（design-style §2），
不适用全量导航判据；m01-01-login／m01-02-sso-callback 无壳（NO_SHELL），
仅校验 title 与标签配平（与 verify_output.py 同口径）。

用法：python product/prototypes/tools/design_audit.py
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOLS = os.path.dirname(os.path.abspath(__file__))
PAGES = os.path.join(ROOT, "pages")
sys.path.insert(0, TOOLS)
from manifest import PAGES as MANIFEST_PAGES  # noqa: E402

PHYS = [p for p in MANIFEST_PAGES if not p["share"]]
PHYS_SET = set(p["file"] for p in PHYS)
SPACE_SET = set(p["file"] for p in PHYS if p["space"])
PLATFORM_SET = PHYS_SET - SPACE_SET
NO_SHELL = {"m01-01-login", "m01-02-sso-callback"}
VOID_TAGS = {"meta", "link", "input", "br", "img", "hr", "source", "col"}
OVERLAY_CLASSES = ("drawer", "modal")
DEMO_CLASSES = ("db-normal", "db-empty", "db-loading", "db-403")


def spans_for(html, classes_of_interest):
    """按 div/section 配平返回含目标 class 的 (start, end, classes) 字符区间。"""
    spans = []
    stack = []
    for m in re.finditer(r'<(div|section)\b([^>]*)>|</(div|section)>', html):
        if m.group(3):
            if stack:
                start, hit = stack.pop()
                if hit:
                    spans.append((start, m.end(), hit))
        else:
            attrs = m.group(2) or ""
            cm = re.search(r'class="([^"]*)"', attrs)
            classes = cm.group(1).split() if cm else []
            stack.append((m.start(), tuple(c for c in classes if c in classes_of_interest)))
    return spans


def primary_count(html):
    """主操作区 Primary 数＝page-head 动作条＋db-normal 视图内，overlay 与其它演示态不计。"""
    overlays = spans_for(html, OVERLAY_CLASSES)
    demo = spans_for(html, DEMO_CLASSES)

    def inside(off, span_list):
        return any(s <= off < e for s, e, _ in span_list)

    n = 0
    for m in re.finditer(r"btn-primary", html):
        off = m.start()
        if inside(off, overlays):
            continue
        in_normal = inside(off, [s for s in demo if "db-normal" in s[2]])
        if not in_normal and any(inside(off, [s]) for s in demo if "db-normal" not in s[2]):
            continue
        n += 1
    return n


def balance_errors(html):
    errs = []
    stack = []
    for m in re.finditer(r'<(/?)([a-zA-Z][a-zA-Z0-9]*)\b[^>]*?(/?)>', html):
        closing, tag, selfclose = m.group(1), m.group(2).lower(), m.group(3)
        if tag in VOID_TAGS or selfclose:
            continue
        if not closing:
            stack.append(tag)
        elif stack and stack[-1] == tag:
            stack.pop()
        elif tag in stack:
            while stack and stack[-1] != tag:
                errs.append("未闭合 <%s>" % stack.pop())
            if stack:
                stack.pop()
        else:
            errs.append("多余闭合 </%s>" % tag)
    errs.extend("文档末未闭合 <%s>" % t for t in stack)
    return errs


def audit_page(p, errs):
    f = p["file"]
    path = os.path.join(PAGES, f + ".html")
    with open(path, encoding="utf-8") as fh:
        html = fh.read()
    no_shell = f in NO_SHELL

    title_m = re.search(r"<title>(.*?)</title>", html, re.S)
    if not title_m or title_m.group(1) != "%s · hermitix orbit 原型" % p["title"]:
        errs.append("%s: title 与 manifest 不一致" % f)
    errs.extend("%s: %s" % (f, e) for e in balance_errors(html))
    if no_shell:
        return

    body_m = re.search(r'<body[^>]*data-page="([^"]*)"', html)
    if not body_m or body_m.group(1) != f:
        errs.append("%s: data-page 与文件名不一致" % f)
    if html.count('class="page-links"') > 1:
        errs.append("%s: 相关页区块重复 %d 处" % (f, html.count('class="page-links"')))
    if 'class="tag tag-dom"' not in html:
        errs.append("%s: 页头缺所属域注记（tag-dom）" % f)
    # 品牌链接→门户全量清单（跨壳可达的兜底路径）
    if not re.search(r'href="(\.\./)?index\.html"', html):
        errs.append("%s: 缺品牌链接（无法回到门户全量清单）" % f)
    nav_pat = (r'<nav class="side-nav side-space">(.*?)</nav>' if p["space"]
               else r'<nav class="side-nav">(.*?)</nav>')
    nav_m = re.search(nav_pat, html, re.S)
    if not nav_m:
        errs.append("%s: 缺侧边导航" % f)
        return
    nav_set = set(h[:-5] for h in re.findall(r'href="([^"]+)"', nav_m.group(1)) if h.endswith(".html"))
    expect_set = SPACE_SET if p["space"] else PLATFORM_SET
    missing = expect_set - nav_set
    if missing:
        errs.append("%s: 侧边导航缺 %d 页：%s" % (f, len(missing), sorted(missing)[:6]))
    np = primary_count(html)
    if np > 1:
        errs.append("%s: 主操作区 Primary %d 个（design-style §3：一页一个）" % (f, np))


def main():
    errs = []
    for p in PHYS:
        audit_page(p, errs)
    if errs:
        print("设计契约校验 FAIL %d 项：" % len(errs))
        for e in errs[:40]:
            print("  - " + e)
        sys.exit(1)
    print("设计契约校验 PASS：%d 物理页分壳导航全覆盖（平台壳 %d 页／空间壳 %d 页，无孤儿）；"
          "品牌链接回门户；相关页区块唯一；主操作区 Primary≤1；HTML 配平；"
          "title／data-page／域注记与 manifest 一致。" % (len(PHYS), len(PLATFORM_SET), len(SPACE_SET)))


if __name__ == "__main__":
    main()