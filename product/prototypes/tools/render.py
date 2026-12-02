# -*- coding: utf-8 -*-
"""render.py —— HTML 原型渲染层（build.py 调用；不含 EXTRA 业务数据）。
输入：manifest.PAGES + EXTRA dict + tools/bodies/*.html 自定义 body 片段。
输出：每页完整 HTML、门户页 index.html、pages-index.js、design-index.md 的字符串。
类名与设计令牌规范：product/design-docs/design-style.md（v1）——实现与规范一一对应。
确定性：所有演示数据由 pools.py 池按 (行, 列) 下标取模采样，重复构建结果一致。
"""
import html as _html
import os

from pools import POOLS, BADGE_EXPLICIT

TOOLS = os.path.dirname(os.path.abspath(__file__))
BODIES = os.path.join(TOOLS, "bodies")

NO_SHELL = {"m01-01-login", "m01-02-sso-callback"}
NAV_GROUPS = [
    ("F1", "平台基础", ["M01 平台壳与认证", "M02 权限与策略", "M03 审计"]),
    ("F2", "交付生命周期", ["M06 需求与设计", "M07 发布与验收", "M08 计划与协作"]),
    ("F3", "质量工程", ["M09 测试计划", "M10 用例与规格", "M11 缺陷", "M16 挡板联调"]),
    ("F4", "性能与数据", ["M12 数据与知识", "M13 性能场景", "M18 调研与问卷"]),
    ("F5", "执行与运维", ["M14 制品与引擎", "M15 执行机与调度", "M17 运维值班"]),
    ("F6", "集成与横切", ["M04 通知与投递", "M05 开放集成", "M19 检索与追溯"]),
]
SETTINGS_DOMS = {"M01 平台壳与认证", "M02 权限与策略", "M03 审计"}
SPACE_GROUPS = [
    ("项目协作", ["M01 平台壳与认证"]), ("需求与设计", ["M06 需求与设计"]),
    ("发布与验收", ["M07 发布与验收"]), ("计划与协作", ["M08 计划与协作"]),
    ("测试计划", ["M09 测试计划"]), ("用例与规格", ["M10 用例与规格"]),
    ("缺陷", ["M11 缺陷"]), ("数据与知识", ["M12 数据与知识"]),
]
ROLES = ["平台管理员", "项目经理", "测试工程师", "开发工程师", "运维值班", "客户验收方"]
DEMO_STATES = [("normal", "正常"), ("loading", "加载中（链 mock）"), ("403", "403 无权限"), ("empty", "空态")]
# 门户「按角色快速进入」主链映射：导航结构定义（设计裁诀，随 design-index 同步）；
# 标题一律自 manifest 取，此处只登记 file 名，不写死页面标题等业务数据。
ROLE_ENTRIES = [
    ("平台管理员", ["m01-11-system-info", "m01-17-menu-config", "m03-01-audit"]),
    ("项目经理", ["m01-05-projects", "m06-01-charter", "m08-01-board"]),
    ("测试工程师", ["m10-01-cases", "m11-01-defects", "m09-01-plans"]),
    ("开发工程师", ["m06-04-requirements", "m07-01-release-checks", "m08-05-canvas"]),
    ("运维值班", ["m17-01-resources", "m14-01-exec-nodes", "m13-01-scenarios"]),
    ("客户验收方", ["m01-21-approvals", "m19-01-trace", "m12-07-reports"]),
]


def esc(s):
    return _html.escape(str(s))


def _is_seq(spec):
    return isinstance(spec, (list, tuple)) and bool(spec) and spec[0] not in ("id", "dt", "num")


def _resolve(spec):
    if isinstance(spec, str):
        if spec not in POOLS:
            raise AssertionError("未知数据池: %s" % spec)
        return POOLS[spec]
    return spec


def sample(spec, row, col):
    """按 (行, 列) 确定性取样；池名 / ("id",前缀,起始) / ("dt",d0,d1) / ("num",lo,hi,unit) / 字面值。"""
    spec = _resolve(spec)
    if spec and spec[0] == "id":
        return "%s-%04d" % (spec[1], spec[2] + row)
    if spec and spec[0] == "dt":
        d0, d1 = spec[1], spec[2]
        d = d0 + (row + col) % (d1 - d0 + 1)
        hh, mm = (row * 7 + col * 3) % 24, (row * 13 + col * 5) % 60
        return "2026-11-%02d %02d:%02d" % (d, hh, mm)
    if spec and spec[0] == "num":
        lo, hi = spec[1], spec[2]
        return "%d%s" % (lo + (row * 37 + col * 11) % (hi - lo + 1), spec[3] if len(spec) > 3 else "")
    if _is_seq(spec):
        return spec[(row + col) % len(spec)]
    return str(spec)


def is_status_pool(spec):
    return isinstance(spec, str) and spec.startswith(("status_", "state_"))


def badge_class(spec, value):
    if not (is_status_pool(spec) or str(value) in BADGE_EXPLICIT):
        return None
    return "badge-" + BADGE_EXPLICIT.get(str(value), "info")


def cell_html(spec, row, col, align=None):
    v = sample(spec, row, col)
    bc = badge_class(spec, v)
    txt = '<span class="badge %s">%s</span>' % (bc, esc(v)) if bc else esc(v)
    cls = {None: "", "right": "ta-r", "center": "ta-c"}.get(align, "")
    return '<td class="%s">%s</td>' % (cls, txt) if cls else "<td>%s</td>" % txt


def _th(c):
    name, field, pool = c[0], c[1], c[2]
    w = c[3] if len(c) > 3 and c[3] else None
    al = c[4] if len(c) > 4 else None
    sty = ' style="width:%spx"' % w if w else ""
    cls = {"right": ' class="ta-r"', "center": ' class="ta-c"'}.get(al, "")
    return "<th%s%s>%s<em>%s</em></th>" % (sty, cls, esc(name), esc(field))


def table_html(cols, n, interactive=False, id_prefix=None):
    """通用表格；仅 list 模板启用行级抽屉/弹窗，其他版式保持原样。"""
    if interactive and not id_prefix:
        raise AssertionError("交互表格必须提供 id_prefix")
    h = ['<table class="tbl"><thead><tr>']
    h += [_th(c) for c in cols]
    h.append('<th class="ops">操作</th></tr></thead><tbody>')
    overlays = []
    for r in range(n):
        h.append("<tr>")
        for ci, c in enumerate(cols):
            h.append(cell_html(c[2], r, ci, c[4] if len(c) > 4 else None))
        if interactive:
            drawer_id = "%s-r%d-drawer" % (id_prefix, r + 1)
            modal_id = "%s-r%d-modal" % (id_prefix, r + 1)
            h.append('<td class="ops"><button class="btn btn-ghost btn-sm" data-drawer-open="%s" '
                     'aria-controls="%s" aria-haspopup="dialog">查看</button>'
                     '<button class="btn btn-ghost btn-sm" data-modal-open="%s" '
                     'aria-controls="%s" aria-haspopup="dialog">编辑</button></td></tr>'
                     % (drawer_id, drawer_id, modal_id, modal_id))
            fields = []
            for c in cols[:4]:
                fields.append('<div class="form-item"><label>%s<em>%s</em></label>'
                              '<input class="input" value="%s" readonly></div>'
                              % (esc(c[0]), esc(c[1]), esc(sample(c[2], r, len(fields)))))
            overlays.append('<div class="drawer" id="%s" hidden role="dialog" aria-modal="true">'
                            '<header><b>记录详情 · 第 %d 行</b>'
                            '<button class="btn btn-ghost btn-sm" data-close aria-label="关闭">✕</button></header>'
                            '<div class="drawer-body">%s</div>'
                            '<footer><button class="btn btn-sm" data-close>关闭</button></footer></div>'
                            % (drawer_id, r + 1, "".join(fields)))
            edit_fields = []
            for c in cols[:4]:
                edit_fields.append('<div class="form-item"><label>%s<em>%s</em></label>'
                                   '<input class="input" value="%s"></div>'
                                   % (esc(c[0]), esc(c[1]), esc(sample(c[2], r, len(edit_fields)))))
            overlays.append('<div class="modal" id="%s" hidden role="dialog" aria-modal="true">'
                            '<header>编辑记录 · 第 %d 行<button class="btn btn-ghost btn-sm modal-x" '
                            'data-close aria-label="关闭">✕</button></header>'
                            '<div class="modal-body">%s</div>'
                            '<footer><button class="btn btn-primary btn-sm" data-close>保存</button>'
                            '<button class="btn btn-sm" data-close>取消</button></footer></div>'
                            % (modal_id, r + 1, "".join(edit_fields)))
        else:
            h.append('<td class="ops"><button class="btn btn-ghost btn-sm">查看</button></td></tr>')
    h.append("</tbody></table>")
    return "".join(h) + "".join(overlays)


def filters_html(e):
    fl = e.get("filters") or []
    if not fl:
        return ""
    cols = e.get("cols") or []
    out = ['<div class="filters">']
    for f in fl:
        pool = next((c[2] for c in cols if c[0] == f), "user")
        try:
            vals = [sample(pool, i, 0) for i in range(4)]
        except Exception:
            vals = []
        out.append('<label class="fl"><span>%s</span><select><option>全部</option>%s</select></label>'
                   % (esc(f), "".join("<option>%s</option>" % esc(v) for v in vals)))
    out.append('<button class="btn btn-sm">查询</button><button class="btn btn-ghost btn-sm">重置</button></div>')
    return "".join(out)


def stats_html(e):
    st = e.get("stats") or []
    if not st:
        return ""
    out = ['<div class="stats">']
    for i, (label, pool) in enumerate(st):
        out.append('<div class="stat"><b>%s</b><span>%s</span></div>' % (esc(label), esc(sample(pool, i * 3 + 1, 2))))
    out.append("</div>")
    return "".join(out)


def actions_html(actions, with_primary=True):
    if not actions:
        return ""
    out = ['<div class="actions-bar">']
    for i, a in enumerate(actions):
        cls = "btn btn-primary btn-sm" if (with_primary and i == 0) else "btn btn-sm"
        out.append('<button class="%s">%s</button>' % (cls, esc(a)))
    out.append("</div>")
    return "".join(out)


def flow_html(flow):
    if not flow:
        return ""
    n = len(flow)
    active = 1 if n > 1 else 0
    out = ['<div class="flow" role="list">']
    for i, s in enumerate(flow):
        st = "done" if i < active else ("active" if i == active else "todo")
        out.append('<div class="flow-step %s">%s</div>' % (st, esc(s)))
        if i < n - 1:
            out.append('<div class="flow-arrow">›</div>')
    out.append("</div>")
    return "".join(out)


def form_html(e):
    h = ['<div class="form-panel">']
    for f in e["fields"]:
        name, field, pool = f[0], f[1], f[2]
        flag = f[3] if len(f) > 3 else ""
        v = sample(pool, 2, 1)
        req = '<i class="req">*</i>' if flag == "required" else ""
        ro = " readonly" if flag == "readonly" else ""
        h.append('<div class="form-item"><label>%s%s<em>%s</em></label>'
                 '<input class="input" value="%s"%s></div>' % (esc(name), req, esc(field), esc(v), ro))
    h.append('<div class="form-foot"><button class="btn btn-primary btn-sm">提交</button>'
             '<button class="btn btn-ghost btn-sm">取消</button></div></div>')
    return "".join(h)


def detail_html(e):
    tabs = e["tabs"]
    h = ['<div class="detail-shell"><div class="tabs">']
    for i, t in enumerate(tabs):
        h.append('<button class="tab%s" data-tab="%d">%s</button>' % (" active" if i == 0 else "", i, esc(t)))
    h.append('</div><div class="tab-pane" data-pane="0">%s</div>'
             % table_html(e["cols"], e.get("n", 6)))
    for i in range(1, len(tabs)):
        h.append('<div class="tab-pane" data-pane="%d" hidden><div class="pane-note">'
                 '「%s」为嵌入态 tab，内容随父级详情上下文展示（本页即该 tab 的可深链独立演示页）。'
                 "</div></div>" % (i, esc(tabs[i])))
    h.append("</div>")
    return "".join(h)


def monitor_html(e):
    return ('<div class="monitor-note">◉ 只读监控视图 · 原型为静态呈现（实态按 2s 轮询刷新）</div>'
            + stats_html(e) + table_html(e["cols"], e.get("n", 8)))


def timeline_html(e):
    cols = e["cols"]
    n = e.get("n", 6)
    h = ['<div class="timeline">']
    for r in range(n):
        h.append('<div class="tl-item"><div class="tl-axis"></div><div class="tl-card">'
                 "<b>%s</b><time>%s</time><p>%s</p></div></div>"
                 % (esc(sample(cols[0][2], r, 0)), esc(sample(cols[1][2], r, 1)),
                    esc(sample(cols[-1][2], r, 2))))
    h.append("</div>")
    return "".join(h)


def custom_body(file):
    p = os.path.join(BODIES, file + ".html")
    if not os.path.exists(p):
        raise AssertionError("缺自定义 body 片段: tools/bodies/%s.html" % file)
    with open(p, encoding="utf-8") as f:
        return f.read().strip()


def body_html(page, e):
    k = page["kind"]
    if k == "custom":
        return custom_body(page["file"])
    if k == "form":
        return flow_html(e.get("flow")) + form_html(e)
    if k == "detail":
        return detail_html(e)
    if k == "monitor":
        return monitor_html(e)
    if k == "timeline":
        return timeline_html(e)
    return flow_html(e.get("flow")) + stats_html(e) + filters_html(e) \
        + table_html(e["cols"], e.get("n", 8), interactive=True, id_prefix=page["file"]) \
        + '<div class="pager"><span class="pg on">1</span><span class="pg">2</span><span class="pg">3</span>' \
          '<span class="pg-dot">…</span><span class="pg-note">共 %s 条</span></div>' % esc(sample("num_cnt", 3, 1))


def demo_stack(page, e, body):
    empty_txt = e.get("empty") or "暂无数据"
    aaa = page.get("aaa") or ""
    note = '<p class="dim">域册 §五 A-A-A：%s</p>' % esc(aaa) if aaa else ""
    return ('<div class="demo-stack">'
            '<section class="demo-block db-normal">%s</section>'
            '<section class="demo-block db-403"><div class="state-403"><b>403</b>'
            "<p>无权限访问该页面（A-A-A 演示态：页面存在但对当前角色不可见，不泄露存在性以外的内容）。</p>%s"
            '<button class="btn btn-sm">申请权限</button></div></section>'
            '<section class="demo-block db-loading"><div class="skeleton">%s</div>'
            "<p class=\"dim\">链 mock：以骨架屏模拟接口在途（A-A-A 演示态）。</p></section>"
            '<section class="demo-block db-empty"><div class="empty"><div class="empty-ico">◌</div>'
            "<p>%s</p>"
            '<button class="btn btn-primary btn-sm">立即新建</button></div></section>'
            "</div>"
            % (body, note, '<div class="sk-row"></div>' * 6, esc(empty_txt)))


def _nav_link(p, cur, cls="nav-link"):
    act = " active" if p["file"] == cur else ""
    return '<a class="%s%s" href="%s.html" title="%s">%s</a>' % (cls, act, p["file"], esc(p["route"]), esc(p["title"]))


def _in_settings_group(p):
    """「平台设置」族＝平台域（M01/M02/M03）的 settings 路由页；域组导航不重复收录。"""
    return p["dom"] in SETTINGS_DOMS and p["route"].startswith("/settings")


def side_nav(pages, cur):
    h = ['<nav class="side-nav">']
    for key, name, doms in NAV_GROUPS:
        items = [p for p in pages if p["dom"] in doms and not _in_settings_group(p)]
        if not items:
            continue
        h.append('<div class="nav-group"><div class="nav-title">%s <span>%s</span></div>' % (key, name))
        h += [_nav_link(p, cur) for p in items]
        h.append("</div>")
    st = [p for p in pages if _in_settings_group(p)]
    if st:
        h.append('<div class="nav-group"><div class="nav-title">平台 <span>设置</span></div>')
        h += [_nav_link(p, cur) for p in st]
        h.append("</div>")
    h.append("</nav>")
    return "".join(h)


def side_space_nav(pages, cur):
    h = ['<nav class="side-nav side-space">']
    h.append('<div class="space-head"><b>项目空间</b>'
             '<span class="dim">项目切换见顶栏（演示）</span></div>')
    h.append('<div class="nav-group"><div class="nav-title">空间 <span>导航</span></div>'
             '<a class="nav-link" href="m01-05-projects.html">全部项目</a>'
             '<a class="nav-link" href="m01-19-dashboard.html">工作台</a></div>')
    for name, doms in SPACE_GROUPS:
        items = [p for p in pages if p["space"] and p["dom"] in doms]
        if not items:
            continue
        h.append('<div class="nav-group"><div class="nav-title">%s</div>' % name)
        h += [_nav_link(p, cur) for p in items]
        h.append("</div>")
    h.append("</nav>")
    return "".join(h)


SPACE_SWITCH_HTML = ('<select class="space-switch" title="项目切换（演示）">'
                     "<option>PRJ-2026-014 智慧园区一期</option>"
                     "<option>PRJ-2026-021 零售中台改造</option>"
                     "<option>PRJ-2026-033 金融风控平台</option></select>")


def topbar(prefix="", space=False):
    roles = "".join("<option>%s</option>" % r for r in ROLES)
    states = "".join('<option value="%s">%s</option>' % (v, t) for v, t in DEMO_STATES)
    space_sel = SPACE_SWITCH_HTML if space else ""
    return ('<header class="topbar"><a class="brand" href="%sindex.html">hermitix<i>orbit</i></a>'
            '<a class="plat-mgmt" href="%spages/m01-11-system-info.html" '
            'title="L0 平台管理面（设置域 m01-11~17／M02／M03）">平台管理</a>'
            '<input class="search-inp" id="g-search" placeholder="全局检索（Ctrl+K）：需求/用例/缺陷/计划…" readonly>'
            '<div class="top-right">%s<select class="role-switch" title="角色切换（演示）">%s</select>'
            '<select class="state-switch" id="state-sw" title="页面状态演示器（A-A-A）">%s</select>'
            '<span class="user-chip" title="演示账号">张启明 ▾</span></div></header>'
            % (prefix, prefix, space_sel, roles, states))


def page_html(page, e, pages, prefix="../"):
    extra = e or {}
    head_tags = []
    if page["rep"]:
        head_tags.append('<span class="tag tag-rep">代表页</span>')
    if page["share"]:
        head_tags.append('<span class="tag tag-share">共页挂注→%s</span>' % esc(page["share"]))
    if page["fp"] == "待挂 FP":
        head_tags.append('<span class="tag tag-gap">FP 待挂</span>')
    if "待建" in (page["note"] or ""):
        head_tags.append('<span class="tag tag-tbd">待建候选</span>')
    head_tags.append('<span class="tag tag-dom">%s</span>' % esc(page["dom"]))
    head_tags.append('<span class="tag tag-kind">%s</span>' % page["kind"])
    sub = extra.get("purpose") or page["note"] or ""
    aaa = page.get("aaa") or ""
    meta = "所属域 %s · 域内序号 %s ｜ 路由 %s ｜ FP %s%s ｜ 物理页 %s.html" % (
        esc(page["dom"]), page["seq"], esc(page["route"]), esc(page["fp"]),
        (" ｜ A-A-A %s" % esc(aaa)) if aaa else "", page["file"])
    body = body_html(page, extra)
    stack = demo_stack(page, extra, body)
    links = extra.get("links") or []
    links_html = ""
    if links:
        links_html = '<div class="page-links">相关页：%s</div>' % " ".join(
            '<a class="lk" href="%s.html">%s</a>' % (t, esc(l)) for l, t in links)
    banner = '<div class="banner">%s</div>' % esc(extra["banner"]) if extra.get("banner") else ""
    # 主操作 Primary 纪律（design-style §3「一页一个」）：form 页的页面级动作一律次级，
    # 唯一 Primary 归表单提交；list/detail/monitor/timeline 保持动作条首项 Primary。
    actions = actions_html(extra.get("actions"), with_primary=(page["kind"] != "form"))
    if page["file"] in NO_SHELL:
        return ("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n"
                '<meta name="viewport" content="width=device-width,initial-scale=1">\n'
                "<title>%s · hermitix orbit 原型</title>\n"
                '<link rel="stylesheet" href="%sassets/app.css">\n</head>\n'
                '<body class="no-shell" data-demo-state="normal">\n%s\n'
                '<script src="%sassets/app.js"></script>\n</body>\n</html>\n'
                % (esc(page["title"]), prefix, body, prefix))
    crumb = ('<div class="crumb"><a href="%sindex.html">原型门户</a><i>/</i>'
             '<a href="%sindex.html#%s">%s</a><i>/</i><b>%s</b></div>'
             % (prefix, prefix, page["dom"].split()[0], esc(page["dom"]), esc(page["title"])))
    if page["space"]:
        crumb = ('<div class="crumb"><b>项目空间</b><i>/</i><span>PRJ-2026-014 智慧园区一期</span><i>/</i>'
                 "<b>%s</b></div>" % esc(page["title"]))
    side = side_space_nav(pages, page["file"]) if page["space"] else side_nav(pages, page["file"])
    return ("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n"
            '<meta name="viewport" content="width=device-width,initial-scale=1">\n'
            "<title>%s · hermitix orbit 原型</title>\n"
            '<link rel="stylesheet" href="%sassets/app.css"></head>\n'
            '<body data-demo-state="normal" data-page="%s">\n%s\n'
            '<div class="shell"><button class="side-toggle" id="side-toggle" title="收叠侧边栏">‹</button>%s'
            '<main class="main">%s<header class="page-head"><div class="page-title"><h1>%s</h1>%s</div>'
            '<p class="page-sub">%s</p>%s</header>%s%s%s'
            '<div class="page-foot">%s</div></main></div>\n'
            '<script src="%sassets/app.js"></script>\n</body>\n</html>\n'
            % (esc(page["title"]), prefix, page["file"],
               topbar(prefix, space=page["space"]), side, crumb,
               esc(page["title"]), "".join(head_tags), esc(sub), actions,
               banner, stack, links_html, meta, prefix))


def portal_html(pages, extras):
    """门户首页：角色快捷入口 → 六族×域卡分层 → 全量清单折叠收权（design-style 禁平铺）。

    结构：
      ① portal-role：六人群主链入口（人群定制）；
      ② fam-layers：NAV_GROUPS 六族 × 域卡（代表页直达，全部页锚点跳折叠清单）；
      ③ portal-full：<details> 折叠的原逐行全量表（122 行全量信息不丢失，默认收权）。
    页数/代表页等一律自 pages 实算，无硬编码计数。
    """
    by_file = {p["file"]: p for p in pages}
    n_rows = len(pages)
    n_share = sum(1 for q in pages if q["share"])
    n_phys = n_rows - n_share
    n_rep = sum(1 for q in pages if q["rep"])
    # ① 角色快捷入口
    role_cards = []
    for role, files in ROLE_ENTRIES:
        links = "".join('<a class="lk lk-entry" href="pages/%s.html">%s</a>'
                        % (f, esc(by_file[f]["title"])) for f in files if f in by_file)
        role_cards.append('<div class="role-card"><b>%s</b><div class="role-links">%s</div></div>'
                          % (esc(role), links))
    # ② 分层入口：六族 × 域卡
    fam_secs = []
    for key, name, doms in NAV_GROUPS:
        dom_cards, fam_phys = [], 0
        for dom in doms:
            dphys = [p for p in pages if p["dom"] == dom and not p["share"]]
            if not dphys:
                continue
            fam_phys += len(dphys)
            reps = [p for p in dphys if p["rep"]][:3]
            links = "".join('<a class="lk lk-entry" href="pages/%s.html">%s</a>'
                            % (p["file"], esc(p["title"])) for p in reps)
            dom_cards.append('<div class="dom-card"><div class="dom-card-hd"><b>%s</b><span>%d 页</span></div>'
                             '<div class="dom-card-links">%s</div>'
                             '<a class="dom-card-all" href="#dom-%s">全部 %d 页 ↓</a></div>'
                             % (esc(dom), len(dphys), links, dom.split()[0], len(dphys)))
        if not dom_cards:
            continue
        fam_secs.append('<section class="fam" id="fam-%s"><h2><b>%s</b> %s<em>%d 页</em></h2>'
                        '<div class="fam-grid">%s</div></section>'
                        % (key, key, esc(name), fam_phys, "".join(dom_cards)))
    # ③ 全量清单（降权折叠）：逐行表照搬，域分组行加锚点供 ② 的「全部 N 页」跳转
    rows = []
    cur = None
    for p in pages:
        if p["dom"] != cur:
            cur = p["dom"]
            n = sum(1 for q in pages if q["dom"] == cur and not q["share"])
            rows.append('<tr class="dom-row" id="dom-%s"><td colspan="7"><b>%s</b>'
                        "<span>清单 %d 行 · 物理页 %d</span></td></tr>"
                        % (cur.split()[0], esc(cur), sum(1 for q in pages if q["dom"] == cur), n))
        e = extras.get(p["file"]) or {}
        if p["share"]:
            rows.append('<tr class="share-row"><td colspan="7">↳ 共页挂注行：%s（%s）——物理页归 %s 建图，双域持账不重复计数</td></tr>'
                        % (esc(p["title"]), esc(p["route"]), esc(p["share"])))
            continue
        tags = []
        if p["rep"]:
            tags.append('<span class="tag tag-rep">代表</span>')
        if p["fp"] == "待挂 FP":
            tags.append('<span class="tag tag-gap">FP待挂</span>')
        if "待建" in (p["note"] or ""):
            tags.append('<span class="tag tag-tbd">待建</span>')
        rows.append('<tr><td><a href="pages/%s.html">%s</a></td><td>%s</td><td>%s</td>'
                    "<td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>"
                    % (p["file"], esc(p["file"]), esc(p["title"]), esc(p["route"]),
                       esc(p["dom"]), p["kind"], esc(p["fp"]), "".join(tags) or "—"))
    return ("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n"
            '<meta name="viewport" content="width=device-width,initial-scale=1">\n'
            "<title>原型门户 · hermitix orbit</title>\n"
            '<link rel="stylesheet" href="assets/app.css">\n</head>\n'
            '<body data-demo-state="normal">\n%s\n'
            '<main class="portal"><header class="portal-head"><h1>hermitix orbit · 平台框架原型门户</h1>'
            "<p>全量口径：页面清单逐域实数相加 <b>%d</b> 行 − 跨域共页 <b>%d</b> 行（M14/M15 四页＋M02/M03 审计日志一页）"
            "＝ <b>%d</b> 个物理页；每个物理页一个 HTML 文件，共页行在域表中挂注不重复建图。"
            "首批 <b>%d</b> 代表页标「代表」。全部数据为虚构演示样例，离线可开。</p>"
            '<p class="dim">设计输入：product/design-docs/requirements-summary.md（v1）＋design-style.md（v1）；'
            "页面清单单一真源：tools/manifest.py；生成器：python tools/build.py。</p></header>"
            '<section class="portal-role"><h2>按角色快速进入<em>六人群主链入口</em></h2>'
            '<div class="role-grid">%s</div></section>'
            '<nav class="fam-layers" aria-label="分层入口">%s</nav>'
            '<details class="portal-full"><summary>全量页面清单 · %d 行（点开展开，Ctrl+F 可检索）</summary>'
            '<table class="tbl portal-tbl"><thead><tr><th>文件</th><th>页面</th><th>路由</th><th>所属域</th>'
            "<th>版式</th><th>FP 锚点</th><th>标记</th></tr></thead><tbody>%s</tbody></table></details>"
            '<footer class="portal-foot">页头「页面状态演示器」可切换 正常/加载中(链 mock)/403/空态，'
            "把各页 A-A-A 状态走查可视化。</footer></main>\n"
            "<script>\n"
            "document.querySelectorAll('.dom-card-all').forEach(function (a) {\n"
            "  a.addEventListener('click', function () {\n"
            "    var d = document.querySelector('.portal-full');\n"
            "    if (d && !d.open) { d.open = true; }\n"
            "  });\n"
            "});\n"
            "</script>\n"
            '<script src="assets/app.js"></script>\n</body>\n</html>\n'
            % (topbar(""), n_rows, n_share, n_phys, n_rep,
               "".join(role_cards), "".join(fam_secs), n_rows, "".join(rows)))


def pages_index_js(pages):
    items = []
    for p in pages:
        if p["share"]:
            continue
        items.append('{"f":"%s","t":"%s","r":"%s","d":"%s","fp":"%s","k":"%s"}'
                     % (p["file"], esc(p["title"]), esc(p["route"]), esc(p["dom"]),
                        esc(p["fp"]), p["kind"]))
    return ("// 自动生成（build.py）——全局检索索引；勿手改。\n"
            "window.PAGE_INDEX = [%s];\n" % ",".join(items))


def design_index_md(pages, extras):
    n_rows = len(pages)
    n_phys = sum(1 for p in pages if not p["share"])
    n_rep = sum(1 for p in pages if p["rep"] and not p["share"])
    n_gap = [p for p in pages if not p["share"] and p["fp"] == "待挂 FP"]
    L = []
    L.append("# 设计索引 · 全量页面清单（design-index）\n")
    L.append("> 版本：v1.1 ｜ 2026-12-01 ｜ 由 `python tools/build.py` 从 manifest.py＋spec_f1..f6.py 自动生成，勿手改\n")
    L.append("> 口径：页面清单逐域实数相加 **%d 行** − 跨域共页 **%d 行**（M02/M03 审计日志 1；M14/M15 共 4）"
             "＝ **%d 个物理页**。\n" % (n_rows, n_rows - n_phys, n_phys))
    if n_gap:
        L.append("> FP 勾稽：待挂 FP %d 页（%s；见 requirements-summary.md §6，待产品/甲方裁决）。\n"
                 % (len(n_gap), "、".join(p["title"] for p in n_gap)))
    else:
        L.append("> FP 勾稽：全部物理页均有 FP 锚点或归口登记，无待挂缺口。\n")
    L.append("\n## 逐页规格（%d 行照录）\n" % n_rows)
    L.append("| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |")
    L.append("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for i, p in enumerate(pages, 1):
        e = extras.get(p["file"]) or {}
        purpose = (e.get("purpose") or p["note"] or "").replace("|", "／")
        L.append("| %d | %s%s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s |"
                 % (i, p["file"] + ".html" if not p["share"] else "（共页）", "　↳" + p["share"] if p["share"] else "",
                    p["title"], p["route"].replace("|", "／"), p["dom"], p["seq"], p["kind"],
                    p["fp"], p.get("aaa") or "开/403/链 mock（默认）",
                    "★" if p["rep"] else "", "共页" if p["share"] else "", purpose))
    L.append("\n## 统计\n")
    L.append("- 页面清单行数：%d（含共页挂注 %d）｜物理页：%d｜代表页：%d"
             % (n_rows, n_rows - n_phys, n_phys, n_rep))
    L.append("- 版式分布：%s" % "、".join(
        "%s %d" % (k, sum(1 for p in pages if p["kind"] == k and not p["share"]))
        for k in ("custom", "form", "detail", "list", "monitor", "timeline")))
    L.append("- FP 状态：显式锚点 %d ｜ 聚合/衍生归口 %d ｜ 待挂 FP %d（待裁决）"
             % (sum(1 for p in pages if not p["share"] and p["fp"] not in ("待挂 FP",) and "—" not in p["fp"]),
                sum(1 for p in pages if not p["share"] and "—" in p["fp"]),
                sum(1 for p in pages if not p["share"] and p["fp"] == "待挂 FP")))
    L.append("- 待建候选页：%s" % ("、".join(p["file"] for p in pages if "待建" in (p["note"] or "")) or "无"))
    L.append("\n本索引随 build.py 重新生成；源事实 authority＝docs/需求文档-v1.md（FR-M01～M29）＋docs/解决方案-v1.md；页面/路由/序号转录自 19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）。\n")
    return "\n".join(L)