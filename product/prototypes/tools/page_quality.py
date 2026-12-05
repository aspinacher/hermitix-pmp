#!/usr/bin/env python3
"""page_quality.py —— 页面完备度审计（设计系统的机器等价物）。

针对「页面风格不一/半成品」问题：把 page-layout-spec §2 四模板契约落成逐页可检项，
对全部物理页打分并输出记分板与违规清单（exit 1＝有页未达完备度底线）。

判据只认生成物 HTML（用户实际看到的面貌），不认 spec 声明；NO_SHELL 页（登录/回调）
按壳外页豁免壳内项（page-head/meta/side-nav），其余项不豁免。

用法：python product/prototypes/tools/page_quality.py（cwd 无关，按文件位置锚定仓库根）
"""
import importlib.util as _ilu
import os
import re
import sys

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
PAGES_DIR = os.path.join(REPO_ROOT, "product", "prototypes", "pages")

NO_SHELL = {"m01-01-login", "m01-02-sso-callback"}

REQUIRED = {
    "list": [("page-sub", "页副标题（目的说明）"), ("stats", "统计卡"), ("filters", "筛选区"),
             ("tbl3", "表格≥3列"), ("pager", "分页/总数"), ("actions", "操作条"),
             ("links", "相关页链接"), ("aaa", "A-A-A 四态演示块"), ("meta", "页脚元数据")],
    "detail": [("page-sub", "页副标题（目的说明）"), ("tabs", "页签组"), ("tbl3", "表格≥3列"),
              ("pane", "页签内容块"), ("links", "相关页链接"), ("aaa", "A-A-A 四态演示块"),
              ("meta", "页脚元数据")],
    # form 页 flow 为条件项：EXTRA 声明 flow 才必渲染（CRUD 型表单无流程态，见工具 docstring）
    "form": [("page-sub", "页副标题（目的说明）"), ("fields3", "表单项≥3"),
             ("formfoot", "表单操作按钮"), ("links", "相关页链接"),
             ("aaa", "A-A-A 四态演示块"), ("meta", "页脚元数据")],
    "monitor": [("page-sub", "页副标题（目的说明）"), ("stats", "统计卡"), ("tbl3", "表格≥3列"),
               ("links", "相关页链接"), ("aaa", "A-A-A 四态演示块"), ("meta", "页脚元数据")],
    "timeline": [("page-sub", "页副标题（目的说明）"), ("tl3", "时间轴≥3节点"),
                ("links", "相关页链接"), ("aaa", "A-A-A 四态演示块"), ("meta", "页脚元数据")],
    "custom": [("page-sub", "页副标题（目的说明）"), ("block", "≥1结构化内容块"),
              ("links", "相关页链接"), ("aaa", "A-A-A 四态演示块"), ("meta", "页脚元数据")],
}


def flow_declared(name):
    """该 form 页 EXTRA 是否声明 flow（域册 CRUD 表单无流程态，条件项豁免）。"""
    for f in ("spec_f1", "spec_f2", "spec_f3", "spec_f4", "spec_f5", "spec_f6"):
        try:
            spec = _ilu.spec_from_file_location(f, os.path.join(os.path.dirname(PAGES_DIR), "tools", f + ".py"))
            mod = _ilu.module_from_spec(spec)
            spec.loader.exec_module(mod)
        except Exception:
            continue
        e = getattr(mod, "EXTRA", {}).get(name)
        if e is not None:
            return bool(e.get("flow"))
    return False


def check_page(path):
    name = os.path.basename(path)[:-5]
    with open(path, encoding="utf-8") as f:
        html = f.read()
    shell = name not in NO_SHELL
    m = re.search(r'<title>([^<]*) · hermitix orbit 原型</title>', html)
    title_ok = bool(m)
    m2 = re.search(r'data-page="([^"]+)"', html)
    page_ok = bool(m2) and m2.group(1) == name
    sub = re.search(r'<p class="page-sub">(.+?)</p>', html, re.S)
    sub_ok = bool(sub and sub.group(1).strip())
    stats = 'class="stats"' in html
    filters = 'class="filters"' in html
    ths = [re.sub(r"<[^>]+>", "", t).strip() for t in re.findall(r"<th[^>]*>(.*?)</th>", html, re.S)]
    tbl3 = len(ths) >= 3
    pager = 'class="pager"' in html
    actions = 'class="actions-bar"' in html
    links = bool(re.search(r'class="page-links"', html))
    aaa = all(("db-" + s) in html for s in ("normal", "403", "loading", "empty"))
    meta = shell and ("所属域" in html)
    tabs = 'class="tabs"' in html
    pane = 'class="tab-pane"' in html
    flow = 'class="flow"' in html
    fields = len(re.findall(r'class="form-item"', html))
    formfoot = 'class="form-foot"' in html
    tl = len(re.findall(r'class="tl-item"', html))
    block = any(k in html for k in ('class="tbl"', 'class="detail-shell"', 'class="stats"', 'login-card',
                                        'class="timeline"', 'class="form-panel"'))
    kind = "list"
    km = re.search(r'<span class="tag tag-kind">([^<]+)</span>', html)
    if km:
        kind = km.group(1)
    if kind not in REQUIRED:
        kind = "custom"
    if not shell:
        # 壳外页（登录/回调）：无 page-head/meta/侧边栏，底线＝标题规范＋结构化内容块＋pri 角标
        missing0 = []
        if not title_ok:
            missing0.append("title 格式不符")
        if not block:
            missing0.append("结构化内容块")
        if "tag-pri" not in html:
            missing0.append("pri 角标")
        return name, kind, 3 - len(missing0), 3, missing0
    facts = {
        "page-sub": sub_ok, "stats": stats, "filters": filters, "tbl3": tbl3,
        "pager": pager, "actions": actions, "links": links, "aaa": aaa, "meta": meta,
        "tabs": tabs, "pane": pane, "flow": flow, "fields3": fields >= 3,
        "formfoot": formfoot, "tl3": tl >= 3, "block": block,
    }
    missing = [why for key, why in REQUIRED[kind] if not facts.get(key)]
    if kind == "form" and "流程条" in missing and not flow_declared(name):
        missing = [x for x in missing if x != "流程条"]
    extra_checks = []
    if shell and not title_ok:
        extra_checks.append("title 格式不符")
    if shell and not page_ok:
        extra_checks.append("data-page 与文件名不一致")
    total = len(REQUIRED[kind]) + len(extra_checks)
    passed = total - len(missing) - len(extra_checks)
    return name, kind, passed, total, missing + extra_checks


def main():
    rows = []
    for f in sorted(os.listdir(PAGES_DIR)):
        if f.endswith(".html"):
            rows.append(check_page(os.path.join(PAGES_DIR, f)))
    full = [r for r in rows if not r[4]]
    bad = [r for r in rows if r[4]]
    print("页面完备度审计：%d 页——达标 %d／未达标 %d" % (len(rows), len(full), len(bad)))
    for name, kind, passed, total, missing in bad:
        print("  %s [%s] %d/%d 缺：%s" % (name, kind, passed, total, "、".join(missing)))
    rate = (len(full) * 100.0 / len(rows)) if rows else 0
    print("完备度：%.1f%%（%d/%d）" % (rate, len(full), len(rows)))
    if bad:
        print("PAGE_QUALITY: FAIL（有页未达完备度底线；逐页补救后方可提交）")
        return 1
    print("PAGE_QUALITY: PASS（全部物理页达到模板完备度底线）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
