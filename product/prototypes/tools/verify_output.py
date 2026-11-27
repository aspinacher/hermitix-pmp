# -*- coding: utf-8 -*-
"""verify_output.py —— 产后验收（build.py 落盘后运行）。
证明产物可用，而非仅存在：
  1) 120 个物理页文件＋index.html＋assets/pages-index.js＋design-index.md 齐备；
  2) 每页内部链接全部可解析（pages/ 内相对 href/src）；
  3) 无外网资源依赖（属性中的 http(s) 引用＝0，离线可开）；
  4) 每页含壳要件（app.css/app.js/demo 四态/page-foot 元数据）；
  5) pages-index.js 条目数＝120；design-index.md 行数＝125。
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
    if len(files) != 120:
        errs.append("pages/ 文件数 %d != 120" % len(files))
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
        if n != 120:
            errs.append("pages-index.js 条目 %d != 120" % n)
    if os.path.exists(di):
        rows = len(re.findall(r"^\| \d+ \|", open(di, encoding="utf-8").read(), re.M))
        if rows != 125:
            errs.append("design-index.md 数据行 %d != 125" % rows)
    if errs:
        print("验收失败 %d 项：" % len(errs))
        for e in errs[:40]:
            print("  - " + e)
        sys.exit(1)
    print("产后验收 PASS：pages/ 120/120；死链 0；外网依赖 0；壳要件齐备；"
          "pages-index.js 120 条；design-index.md 125 行。")


if __name__ == "__main__":
    main()