# -*- coding: utf-8 -*-
"""build.py —— 原型生成器（单一出口）。
合并 manifest.py（页面清单）＋spec_f1..f6.py（EXTRA 设计载荷）
＋ tools/bodies/*.html（custom 页 body 片段），产出：
  pages/<file>.html ×物理页数（随 manifest 实算）
  index.html（门户）
  assets/pages-index.js（全局检索索引）
  ../design-docs/design-index.md（全量索引＋逐页规格）
用法：
  python tools/build.py            # 生成（先校验后落盘）
  python tools/build.py --check    # 只校验＋试渲染，不写文件
校验：EXTRA 全覆盖全部物理页、custom body 齐备、links 目标存在、试渲染无异常。
"""
import os
import re
import sys

TOOLS = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # product/prototypes
sys.path.insert(0, TOOLS)

import render  # noqa: E402
from manifest import PAGES  # noqa: E402

SPECS = ["spec_f1.py", "spec_f2.py", "spec_f3.py", "spec_f4.py", "spec_f5.py", "spec_f6.py"]
PHYS = [p for p in PAGES if not p["share"]]
SHARE = [p for p in PAGES if p["share"]]


def load_extras():
    extras = {}
    for name in SPECS:
        path = os.path.join(TOOLS, name)
        ns = {}
        with open(path, encoding="utf-8") as f:
            exec(compile(f.read(), path, "exec"), ns)
        extra = ns.get("EXTRA")
        assert isinstance(extra, dict), "%s: 无 EXTRA" % name
        for k, v in extra.items():
            assert k not in extras, "EXTRA 跨文件重复: %s" % k
            extras[k] = v
    return extras


def check_overlay_hooks(file, html, errs):
    """钩子必须指向本页真实元素，且元素 ID 全页唯一。"""
    ids = re.findall(r'\bid="([^"]+)"', html)
    duplicates = sorted({x for x in ids if ids.count(x) > 1})
    for target in duplicates:
        errs.append("%s: 元素 id 重复 %s" % (file, target))
    id_set = set(ids)
    for attr, target in re.findall(r'\bdata-(drawer|modal)-open="([^"]+)"', html):
        if target not in id_set:
            errs.append("%s: data-%s-open 目标不存在 %s" % (file, attr, target))


def check(extras):
    errs = []
    # 0) 视觉优先级标注齐备（P0..P3 物理页必填；判据＝page-layout-spec §4 机械化规则）
    bad_pri = [p["file"] for p in PHYS if p.get("pri") not in ("P0", "P1", "P2", "P3")]
    if bad_pri:
        errs.append("物理页 pri 缺失或非法 %d: %s" % (len(bad_pri), bad_pri))
    # 1) 物理页全覆盖
    miss = sorted(set(p["file"] for p in PHYS) - set(extras))
    if miss:
        errs.append("EXTRA 未覆盖物理页 %d: %s" % (len(miss), miss))
    # 2) custom body 齐备
    customs = [p["file"] for p in PHYS if p["kind"] == "custom"]
    for c in customs:
        bp = os.path.join(TOOLS, "bodies", c + ".html")
        if not os.path.exists(bp):
            errs.append("缺 custom body: tools/bodies/%s.html" % c)
    # 3) links 目标存在
    phys_set = set(p["file"] for p in PHYS)
    for f, e in extras.items():
        for lk in e.get("links", []):
            if lk[1] != "__portal__" and lk[1] not in phys_set:
                errs.append("%s: links 目标不存在 %s" % (f, lk[1]))
    # 4) 试渲染（全部页＋门户＋索引）
    for p in PHYS:
        try:
            html = render.page_html(p, extras.get(p["file"]), PHYS)
            check_overlay_hooks(p["file"], html, errs)
        except Exception as ex:  # noqa: BLE001
            errs.append("渲染失败 %s: %s" % (p["file"], ex))
    try:
        render.portal_html(PAGES, extras)
        render.pages_index_js(PAGES)
        render.design_index_md(PAGES, extras)
    except Exception as ex:  # noqa: BLE001
        errs.append("门户/索引渲染失败: %s" % ex)
    return errs


def build(extras):
    os.makedirs(os.path.join(ROOT, "pages"), exist_ok=True)
    os.makedirs(os.path.join(ROOT, "assets"), exist_ok=True)
    for p in PHYS:
        html = render.page_html(p, extras.get(p["file"]), PHYS)
        with open(os.path.join(ROOT, "pages", p["file"] + ".html"), "w", encoding="utf-8") as f:
            f.write(html)
    with open(os.path.join(ROOT, "index.html"), "w", encoding="utf-8") as f:
        f.write(render.portal_html(PAGES, extras))
    with open(os.path.join(ROOT, "assets", "pages-index.js"), "w", encoding="utf-8") as f:
        f.write(render.pages_index_js(PAGES))
    dd = os.path.join(os.path.dirname(ROOT), "design-docs")
    if os.path.isdir(dd):
        for _rel, _content in render.design_index_md(PAGES, extras).items():
            _target = os.path.join(ROOT, "..", "..", _rel)
            os.makedirs(os.path.dirname(_target), exist_ok=True)
            with open(_target, "w", encoding="utf-8") as f:
                f.write(_content)


def main():
    extras = load_extras()
    print("manifest 行数 %d（物理页 %d＋共页挂注 %d）；EXTRA 覆盖 %d"
          % (len(PAGES), len(PHYS), len(SHARE), len(extras)))
    errs = check(extras)
    if errs:
        print("校验失败 %d 项：" % len(errs))
        for e in errs:
            print("  - " + e)
        sys.exit(1)
    print("校验通过：%d/%d 物理页 EXTRA 全覆盖、links 可解析、试渲染无异常。" % (len(PHYS), len(PHYS)))
    if "--check" in sys.argv:
        print("--check 模式：不写文件。")
        return
    build(extras)
    n = len(PHYS)
    print("已生成：pages/*.html ×%d、index.html、assets/pages-index.js、design-docs/design-index.md" % n)
    print("提示：assets/app.css 与 assets/app.js 为静态资产（若缺失需手工落盘 design-style.md 组件规范）。")


if __name__ == "__main__":
    main()