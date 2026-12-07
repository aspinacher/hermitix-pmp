# -*- coding: utf-8 -*-
"""verify_output.py —— 产后验收（build.py 落盘后运行）。
证明产物可用，而非仅存在：
  1) 物理页文件＋index.html＋assets/pages-index.js＋design-index.md 齐备（页数＝manifest 实算）；
  2) 每页内部链接全部可解析（pages/ 内相对 href/src）；
  3) 无外网资源依赖（属性中的 http(s) 引用＝0，离线可开）；
  4) 每页含壳要件（app.css/app.js/demo 四态/page-foot 元数据）；
  5) pages-index.js 条目数＝manifest 物理页数；design-index.md 行数＝manifest 行数。
期望值一律由 manifest 推导（单一真源），不硬编码页数，防清单变更与文档持账漂移。
用法：python tools/verify_output.py
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOLS = os.path.join(ROOT, "tools")
PAGES = os.path.join(ROOT, "pages")
sys.path.insert(0, TOOLS)
from manifest import PAGES as MANIFEST_PAGES  # noqa: E402

PHYS = [p["file"] for p in MANIFEST_PAGES if not p["share"]]
HREF = re.compile(r'(?:href|src)="([^"]+)"')
errs = []


def main():
    files = sorted(f for f in os.listdir(PAGES) if f.endswith(".html"))
    if len(files) != len(PHYS):
        errs.append("pages/ 文件数 %d != manifest 物理页 %d" % (len(files), len(PHYS)))
    if set(files) != set(f + ".html" for f in PHYS):
        errs.append("pages/ 文件名与 manifest 物理页不一致")
    for req in ("index.html", "assets/pages-index.js", "assets/app.css", "assets/app.js"):
        if not os.path.exists(os.path.join(ROOT, req)):
            errs.append("缺产物: " + req)
    di = os.path.join(os.path.dirname(ROOT), "design-docs", "design-index.md")
    if not os.path.exists(di):
        errs.append("缺产物: design-docs/design-index.md")
    # 每页要件
    NO_SHELL = {"m01-01-login", "m01-02-sso-callback"}
    for f in PHYS:
        path = os.path.join(PAGES, f + ".html")
        with open(path, encoding="utf-8") as fh:
            html = fh.read()
        needles = ["assets/app.css", "assets/app.js", "<title>", "data-demo-state"]
        if f not in NO_SHELL:
            needles += ["demo-block", "page-foot"]
        for needle in needles:
            if needle not in html:
                errs.append("%s: 缺要件 %s" % (f, needle))
        for m in HREF.finditer(html):
            u = m.group(1)
            if u.startswith(("http://", "https://", "//")):
                errs.append("%s: 外网资源依赖 %s" % (f, u))
                continue
            if u.startswith("#") or u.startswith("data:"):
                continue
            frag = ""
            if "#" in u:
                u, frag = u.split("#", 1)
                if not u:
                    continue
            tgt = os.path.normpath(os.path.join(PAGES, u))
            if not os.path.exists(tgt):
                errs.append("%s: 死链 %s" % (f, u))
    # 索引与 design-index
    pij = os.path.join(ROOT, "assets", "pages-index.js")
    if os.path.exists(pij):
        n = len(re.findall(r'\{"f":"', open(pij, encoding="utf-8").read()))
        if n != len(PHYS):
            errs.append("pages-index.js 条目 %d != manifest 物理页 %d" % (n, len(PHYS)))
    # AGENTS 硬规则 22 拆分后：design-index 逐页行迁至分册——行数＝母＋分册合并统计
    dd = os.path.dirname(di)
    di_files = [di] + [os.path.join(dd, n) for n in sorted(os.listdir(dd))
                     if n.startswith("design-index-") and n.endswith(".md")]
    if all(os.path.exists(x) for x in di_files):
        rows = sum(len(re.findall(r"^\| \d+ \|", open(x, encoding="utf-8").read(), re.M))
                   for x in di_files)
        if rows != len(MANIFEST_PAGES):
            errs.append("design-index.md 数据行 %d != manifest 行数 %d" % (rows, len(MANIFEST_PAGES)))
    # 规则22⑨：结果集空即 FAIL——manifest 物理页集合为空视为解析失效
    if not PHYS:
        errs.append("规则22⑨：manifest 物理页集合为空（解析失效，非空断言）")
    if errs:
        print("验收失败 %d 项：" % len(errs))
        for e in errs[:40]:
            print("  - " + e)
        sys.exit(1)
    print("产后验收 PASS：pages/ %d 个物理页与 manifest 一致；死链 0；外网依赖 0；壳要件齐备；"
          "pages-index.js %d 条；design-index.md %d 行。"
          % (len(PHYS), len(PHYS), len(MANIFEST_PAGES)))


if __name__ == "__main__":
    main()