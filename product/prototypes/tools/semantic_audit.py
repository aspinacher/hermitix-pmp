#!/usr/bin/env python3
"""semantic_audit.py —— 原型语义级机检（page_quality 结构机检的语义补充）。

用户 2026-12-05 令「对原型 122 页做 A-A-A/mock 标注复审」建立，治「结构全对但语义糊弄」：
  S1 四态齐全：120 个壳内页有 db-normal/loading/403/empty 四块（壳外页 m01-01/m01-02 按
     page-layout-spec §5 例外豁免）；
  S2 403 不泄露：db-403 块内不得出现表格、业务编号（CASE-/DEF-/SCN- 等）、中文姓氏人名；
  S3 空态有引导：db-empty 块必须含按钮或链接（空态不得死路）；
  S4 加载是骨架：db-loading 块必须含 .skeleton（不得把 normal 数据原样当加载态）；
  S5 mock 标注：每页必须含示例/mock 声明（不得把虚构数据当事实）。

用法：python product/prototypes/tools/semantic_audit.py（cwd 无关）
"""
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
PAGES = os.path.join(REPO, "product", "prototypes", "pages")
NO_SHELL = {"m01-01-login", "m01-02-sso-callback"}  # page-layout-spec §5 例外
SURNAMES = "张王李刘陈赵孙周吴郑冯蒋沈韩杨朱秦许何吕施黄田马林高胡"
BIZ_ID = re.compile(r"(CASE|DEF|BUG|REQ|SCN|PRJ|REL|MOCK|API|OPS|KNOW)-?[A-Z]*\d{2,}")


def seg_after(html, marker, span=1600):
    i = html.find(marker)
    return "" if i < 0 else html[i:i + span]


def main():
    errors = []
    files = sorted(f for f in os.listdir(PAGES) if f.endswith(".html"))
    for f in files:
        name = f[:-5]
        with open(os.path.join(PAGES, f), encoding="utf-8") as fh:
            html = fh.read()
        if name in NO_SHELL:
            continue
        # S1 四态齐全
        for state in ("db-normal", "db-loading", "db-403", "db-empty"):
            if state not in html:
                errors.append("%s S1 缺 %s 演示态" % (name, state))
        # S2 403 不泄露
        s403 = seg_after(html, "db-403")
        if "<tr>" in s403 or "<table" in s403:
            errors.append("%s S2 403 态含表格" % name)
        if BIZ_ID.search(s403):
            errors.append("%s S2 403 态含业务编号" % name)
        if any(c in s403 for c in SURNAMES):
            errors.append("%s S2 403 态含人名" % name)
        # S3 空态有引导
        s_empty = seg_after(html, "db-empty")
        if not re.search(r'class="btn"|<a class="lk"|href=', s_empty):
            errors.append("%s S3 空态无下一步引导" % name)
        # S4 加载是骨架
        s_load = seg_after(html, "db-loading")
        if "skeleton" not in s_load:
            errors.append("%s S4 加载态非骨架" % name)
        # S5 mock 标注
        if not re.search(r"示例数据|mock|虚构|演示数据", html):
            errors.append("%s S5 缺 mock/示例声明" % name)
    print("原型语义机检：%d 页（壳内 %d）" % (len(files), len(files) - len(NO_SHELL)))
    for e in errors:
        print("  " + e)
    if errors:
        print("SEMANTIC_AUDIT: FAIL %d 处" % len(errors))
        return 1
    print("SEMANTIC_AUDIT: PASS（四态齐全／403 不泄露／空态有引导／加载是骨架／mock 标注全覆盖）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
