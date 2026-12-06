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
SETTINGS_DOMS = {"M01 平台壳与认证", "M02 权限与策略", "M03 审计"}

# ============ 呈现层平级能力模块模型（2026-12-03 用户连续修正；2026-12-05 二次修正） ============
# 门户首屏与侧边栏均为「平级能力模块」：七类测试类型（功能/自动化/前端/安全/精准/性能/混沌）
# 与 Mock 服务、监控拓扑、制品仓库、测试数据、知识库、测试报告及平台能力（平台管理/权限与策略/
# 审计日志/通知与投递/开放集成/检索与追溯）平级；
# 2026-12-05 用户修正两条：① 运维值班自门户首屏移除（域与页不动，经侧边栏与全量清单访问）；
# ② 任务调度（原执行机与调度）只是测试类型的功能点，不再作门户平级卡，同走侧边栏与全量清单；
# ③ 调研与问卷（M18）属需求 §2.2/条件包（L4 条件范围），不经单独定档不进门户首屏，同走侧边栏与全量清单。
# 「测试工程／支撑与联调／数据与知识／执行与运维／集成与横切」族名与 F1–F6 族层一律废弃；
# 交付生命周期（M06 需求与设计／M07 发布与验收／M08 计划与协作）与测试管理（M09 测试计划／
# M11 缺陷）不占门户首屏，经侧边栏与全量清单访问。
# 模块命名纪律（2026-12-05 用户令，当晚二次修正）：**行业通用术语优先，禁止自造词组合**——
# Mock 服务（挡板联调，WireMock/BlazeMeter 生态标准叫法）、测试数据（造数，TDM＝测试数据管理，
# Thoughtworks 术语）、知识库/测试报告（云效 Testhub/云效标准模块）、任务调度（XXL-JOB/腾讯云
# 调度平台术语）、制品仓库（云效术语）；四字/五字为优先项但让位于标准术语（知识库三字照用）。
# 呈现层模块名≠域/FR 名——manifest 域（M16 挡板联调/M12 数据与知识…）与需求 FR 名不动。
# manifest 域结构与页级归属不动——m10-06/07/08/11 仍属 M10 域、m13-06 仍属 M13、m14-02/06/07
# 仍属 M14、m17-06/07 仍属 M17；本重组只发生在门户/侧边栏/空间导航呈现层，追溯矩阵与验收口径
# 不变（test-domain-layering-persona §2 域级分层权威不动）。
# M10 域内 L3 专业纵深规格页 → 测试类型（m10 域内「同域规格 tab」模式不变，门户层显性化为类型卡）
SPEC_TYPE_PAGES = {
    "m10-06-spec-automation": "自动化测试",
    "m10-07-spec-frontend": "前端测试",
    "m10-08-spec-security": "安全测试",
    "m10-11-precision": "精准测试",
}
# 混沌工程两页自运维值班域析出为测试类型卡（域归 M17 不变）
CHAOS_TYPE_PAGES = {"m17-06-chaos", "m17-07-chaos-templates"}
# 监控拓扑自 M13 性能场景析出为平级模块「监控拓扑」（2026-12-05 改名；域归 M13 不变）
MONITOR_PAGES = {"m13-06-monitor"}
# 制品仓库＝制品库＋公开令牌＋节点装机（引擎安装包属制品的一种，2026-12-03 用户明示；2026-12-05 由「制品」改名；域归 M14 不变）
ARTIFACT_PAGES = {"m14-02-node-installs", "m14-06-artifacts", "m14-07-artifact-tokens"}
# 不占门户首屏的域（交付生命周期＋测试管理）：侧边栏与全量清单承载
OFF_PORTAL_DOMS = ["M06 需求与设计", "M07 发布与验收", "M08 计划与协作",
                   "M09 测试计划", "M11 缺陷"]
# 平台能力域（侧边栏序中置于交付/测试管理域模块之后、平台设置组之前）
PLATFORM_DOMS = {"M01 平台壳与认证", "M02 权限与策略", "M03 审计",
                 "M04 通知与投递", "M05 开放集成", "M19 检索与追溯"}
# ============ 阶段感知导航（2026-12-05 用户反馈「菜单堆叠、无阶段维度」） ============
# 空间二级菜单从「平铺模块组」改为「阶段聚焦」：每个 nav-group 带 data-phase 标记，
# 阶段切换器（见 app.js，与角色切换器同款演示模式）按阶段过滤显示；空间导航组与全程组恒显。
# 阶段＝管理轮主链工作阶段（需求 §4.1 推导），与交付分期（需求 §2.2）、测试域分层
# （test-domain-layering-persona §2）正交；页级阶段映射与覆盖性断言见 SPACE_PHASE_GROUPS，
# 规则与交互契约见 product/design-docs/phase-aware-navigation-spec.md。
SPACE_PHASES = [
    ("P1", "① 立项与启动"),
    ("P2", "② 需求与基线"),
    ("P3", "③ 设计评审"),
    ("P4", "④ 计划与协作"),
    ("P5", "⑤ 执行与测试"),
    ("P6", "⑥ 发布与验收"),
    ("P7", "⑦ 复盘与沉淀"),
]
# 阶段→页面组（阶段, 组名, [file...]）；P5 按测试类型拆组保留平级类型卡（2026-12-03 用户修正口径）；
# ALWAYS＝全程支撑组（跨阶段可见）。覆盖性：全部 space 物理页＝＝各组页并不重不漏（断言见 side_space_nav）。
SPACE_PHASE_GROUPS = [
    ("P1", "① 立项与启动", ["m01-06-space-shell", "m01-07-members", "m06-01-charter",
                          "m06-02-charter-milestones", "m06-03-charter-stakeholders"]),
    ("P2", "② 需求与基线", ["m06-04-requirements", "m06-05-requirements-review",
                          "m06-06-requirements-baseline"]),
    ("P3", "③ 设计评审", ["m06-07-design-reviews", "m06-08-design-baseline",
                        "m06-09-review-comments"]),
    ("P4", "④ 计划与协作", ["m08-01-board", "m08-02-board-card", "m08-03-schedule", "m08-04-notes",
                          "m08-05-canvas", "m08-06-meetings", "m08-07-daily",
                          "m08-08-iterations-progress", "m08-09-plan-phases", "m08-10-board-share",
                          "m07-04-risks", "m07-05-changes"]),
    ("P5", "⑤ 功能测试", ["m10-01-cases", "m10-02-case-steps", "m10-03-case-review",
                        "m10-04-case-versions", "m10-05-case-coverage", "m10-09-specs-overview",
                        "m10-10-cases-batch"]),
    ("P5", "⑤ 自动化测试", ["m10-06-spec-automation"]),
    ("P5", "⑤ 前端测试", ["m10-07-spec-frontend"]),
    ("P5", "⑤ 安全测试", ["m10-08-spec-security"]),
    ("P5", "⑤ 精准测试", ["m10-11-precision"]),
    ("P5", "⑤ 缺陷跟踪", ["m11-01-defects", "m11-02-defect-flow", "m11-03-defect-convert",
                        "m11-04-defect-links", "m11-05-defect-stats", "m11-06-defect-categories",
                        "m11-07-defect-legacy"]),
    ("P5", "⑤ 测试计划", ["m09-01-plans", "m09-02-plans-executions"]),
    ("P5", "⑤ 性能测试", ["m13-01-scenarios", "m13-02-thread-groups", "m13-03-exec-plan",
                        "m13-04-scenes", "m13-05-executions", "m13-07-settings",
                        "m13-08-report-templates", "m13-09-reports", "m13-10-purposes"]),
    ("P5", "⑤ 混沌工程", ["m17-06-chaos", "m17-07-chaos-templates"]),
    ("P5", "⑤ Mock 服务", ["m16-01-mock-instances", "m16-02-mock-rules", "m16-03-mock-package",
                         "m16-04-mock-runtimes"]),
    ("P5", "⑤ 监控拓扑", ["m13-06-monitor"]),
    ("P5", "⑤ 任务调度", ["m14-01-exec-nodes", "m14-03-exec-agents", "m14-04-exec-tasks"]),
    ("P5", "⑤ 运维值班", ["m17-01-resources", "m17-02-pipelines", "m17-03-pools",
                        "m17-04-interpreters", "m17-05-device-types", "m17-09-diag-rules",
                        "m17-10-duty"]),
    ("P5", "⑤ 测试数据", ["m12-01-datasets", "m12-02-dataset-claims"]),
    ("P6", "⑥ 发布与验收", ["m07-01-release-checks", "m07-02-release-orders", "m07-03-acceptance"]),
    ("P6", "⑥ 制品仓库", ["m14-02-node-installs", "m14-06-artifacts", "m14-07-artifact-tokens"]),
    ("P7", "⑦ 复盘与沉淀", ["m12-06-knowledge", "m17-12-retros"]),
    ("ALWAYS", "全程支撑", ["m01-08-iterations", "m12-03-docs", "m12-04-doc-versions",
                          "m12-05-doc-share", "m12-07-reports", "m12-08-report-templates",
                          "m17-11-events", "m19-01-trace"]),
]
# 侧边栏模块改名表（2026-12-05 用户令：能力模块名优先四字/五字中文）：域名后缀过短或过长的显式改名为四字
DOM_MODULE_NAMES = {"M11 缺陷": "缺陷跟踪"}


def _dom_pages(pages, dom):
    return [p for p in pages if p["dom"] == dom]


def _dom_phys(pages, dom):
    """域内物理页（共页挂注行不建图，不计模块页数）。"""
    return [p for p in pages if p["dom"] == dom and not p["share"]]


def _spec_type_pages(pages, tname):
    return [p for p in pages if SPEC_TYPE_PAGES.get(p["file"]) == tname]


def _off_portal_modules(pages):
    """不占门户首屏的析出模块（2026-12-05 用户修正）：运维值班自门户移除；任务调度
    （原执行机与调度）只是测试类型的功能点；调研与问卷（M18）属需求 §2.2/条件包口径
    （L4 条件范围、未经单独定档不进默认交付）——三者域与物理页不动，经侧边栏与全量
    清单访问。返回 [(模块名, [物理页], 锚定域)]。"""
    m17 = _dom_phys(pages, "M17 运维值班")
    m14 = _dom_phys(pages, "M14 制品与引擎")
    return [
        ("运维值班", [p for p in m17 if p["file"] not in CHAOS_TYPE_PAGES], "M17 运维值班"),
        ("任务调度", [p for p in m14 if p["file"] not in ARTIFACT_PAGES], "M14 制品与引擎"),
        ("调研与问卷", _dom_phys(pages, "M18 调研与问卷"), "M18 调研与问卷"),
    ]


def _module_defs(pages):
    """平级能力模块定义（门户首屏序＝侧边栏前缀序）。

    返回 [(模块名, [物理页], 锚定域, 是否测试类型)]。覆盖性断言：全部物理页＝模块收录
    ＋不占首屏域收录＋不占首屏析出模块收录，且无跨模块重复收录（防页漏收/重收）。
    """
    m13 = _dom_phys(pages, "M13 性能场景")
    m17 = _dom_phys(pages, "M17 运维值班")
    m14 = _dom_phys(pages, "M14 制品与引擎")
    mods = [
        ("功能测试", [p for p in _dom_phys(pages, "M10 用例与规格")
                     if p["file"] not in SPEC_TYPE_PAGES], "M10 用例与规格", True),
        ("自动化测试", _spec_type_pages(pages, "自动化测试"), "M10 用例与规格", True),
        ("前端测试", _spec_type_pages(pages, "前端测试"), "M10 用例与规格", True),
        ("安全测试", _spec_type_pages(pages, "安全测试"), "M10 用例与规格", True),
        ("精准测试", _spec_type_pages(pages, "精准测试"), "M10 用例与规格", True),
        ("性能测试", [p for p in m13 if p["file"] not in MONITOR_PAGES], "M13 性能场景", True),
        ("混沌工程", [p for p in m17 if p["file"] in CHAOS_TYPE_PAGES], "M17 运维值班", True),
        ("Mock 服务", _dom_phys(pages, "M16 挡板联调"), "M16 挡板联调", False),
        ("监控拓扑", [p for p in m13 if p["file"] in MONITOR_PAGES], "M13 性能场景", False),
        ("制品仓库", [p for p in m14 if p["file"] in ARTIFACT_PAGES], "M14 制品与引擎", False),
        ("测试数据", [p for p in _dom_phys(pages, "M12 数据与知识")
                    if p["file"] in ("m12-01-datasets", "m12-02-dataset-claims")],
         "M12 数据与知识", False),
        ("知识库", [p for p in _dom_phys(pages, "M12 数据与知识")
                  if p["file"] in ("m12-03-docs", "m12-04-doc-versions", "m12-05-doc-share",
                                   "m12-06-knowledge")], "M12 数据与知识", False),
        ("测试报告", [p for p in _dom_phys(pages, "M12 数据与知识")
                    if p["file"] in ("m12-07-reports", "m12-08-report-templates")],
         "M12 数据与知识", False),
        ("平台管理", _dom_phys(pages, "M01 平台壳与认证"), "M01 平台壳与认证", False),
        ("权限与策略", _dom_phys(pages, "M02 权限与策略"), "M02 权限与策略", False),
        ("审计日志", _dom_phys(pages, "M03 审计"), "M03 审计", False),
        ("通知与投递", _dom_phys(pages, "M04 通知与投递"), "M04 通知与投递", False),
        ("开放集成", _dom_phys(pages, "M05 开放集成"), "M05 开放集成", False),
        ("检索与追溯", _dom_phys(pages, "M19 检索与追溯"), "M19 检索与追溯", False),
    ]
    covered = sorted(p["file"] for _, ps, _, _ in mods for p in ps)
    off = sorted(p["file"] for p in pages if not p["share"] and p["dom"] in OFF_PORTAL_DOMS)
    offm = sorted(p["file"] for _, ps, _ in _off_portal_modules(pages) for p in ps)
    expect = sorted(p["file"] for p in pages if not p["share"])
    assert sorted(covered + off + offm) == expect, "平级模块覆盖性校验失败：有页漏收或重收"
    assert len(covered) == len(set(covered)), "平级模块重复收录校验失败"
    assert len(offm) == len(set(offm)), "不占首屏析出模块重复收录校验失败"
    assert not set(offm) & set(covered) and not set(offm) & set(off), "析出模块与在屏模块交叠"
    return [(n, ps, d, t) for n, ps, d, t in mods if ps]


def _sidebar_module_defs(pages):
    """侧边栏平级模块序＝门户模块序，交付/测试管理域模块（M06–M09/M11，域名即模块名，
    M11 显式改名「缺陷跟踪」与空间导航一致）与不占首屏析出模块（运维值班/任务调度/调研与问卷）
    插在平台能力域模块之前（测试工作优先于平台配置的导航取向）。"""
    mods = _module_defs(pages)
    extra = [(DOM_MODULE_NAMES.get(dom, dom.split(" ", 1)[1]), _dom_phys(pages, dom), dom, False)
             for dom in OFF_PORTAL_DOMS]
    extra += [(n, ps, d, False) for n, ps, d in _off_portal_modules(pages)]
    extra = [m for m in extra if m[1]]
    idx = next((i for i, m in enumerate(mods) if m[2] in PLATFORM_DOMS), len(mods))
    return mods[:idx] + extra + mods[idx:]


ROLES = ["平台管理员", "项目经理", "测试工程师", "开发工程师", "运维值班", "客户验收方"]
DEMO_STATES = [("normal", "正常"), ("loading", "加载中（链 mock）"), ("403", "403 无权限"), ("empty", "空态")]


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
        # 列表池按 row 单独取模（禁 row+col 偏移——会打破同行列间配对语义：
        # 2026-12-06 m01-11「JVM 运行时×MySQL 8.0.40」串行即此因：枚举池的列间
        # 配对约定是 spec[row]，col 偏移让 value 列取到别行的值）；
        # id/dt/num 池保持 (row+col) 多样性设计不变。
        return spec[row % len(spec)]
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
        # 支持 (标签, 池) 元组：标签当中文筛选项显示、池显式指定（禁回落 user 人名池——
        # 2026-12-06 m01-11「环境」筛选出现人名的根因）；纯字符串则按旧惯例从 cols 找同名列池。
        if isinstance(f, (tuple, list)) and len(f) == 2:
            label, pool = f[0], f[1]
        else:
            label = f
            pool = next((c[2] for c in cols if c[0] == f), "user")
        try:
            vals = [sample(pool, i, 0) for i in range(4)]
        except Exception:
            vals = []
        # 2026-12-06 修复：池长 <4 时 range(4) 必然取到重复值（真实下拉不会「已启用/已停用/
        # 已启用/已停用」）——按序去重，保持「全部＋N 个互异选项」
        seen = set()
        uniq = []
        for v in vals:
            if v not in seen:
                seen.add(v)
                uniq.append(v)
        out.append('<label class="fl"><span>%s</span><select><option>全部</option>%s</select></label>'
                   % (esc(label), "".join("<option>%s</option>" % esc(v) for v in uniq)))
    out.append('<button class="btn btn-sm">查询</button><button class="btn btn-ghost btn-sm">重置</button></div>')
    return "".join(out)


def stats_html(e):
    st = e.get("stats") or []
    if not st:
        return ""
    out = ['<div class="stats">']
    for i, (label, pool) in enumerate(st):
        # 2026-12-06 修复：stats DOM 语义颠倒了 46 页（规范＝<b>值</b><span>标签</span>，css .stat b
        # 为大字号数字、.stat span 为小标签；此前渲染成 <b>标签</b><span>值</span>——大字号显示中文标签、
        # 数字缩成小字，且各 stat 全同池同 seed 造成「在线 173 > 节点 62」式互斥矛盾）
        out.append('<div class="stat"><b>%s</b><span>%s</span></div>' % (esc(sample(pool, i * 3 + 1, 2)), esc(label)))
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
    """平台层侧边栏＝平台能力模块组＋平台设置组；渐进披露（2026-12-05 晚定稿）：
    默认只展开当前页所属模块，其余折叠为单行标题（点击展开）——治理对象已收敛为
    平台域（M01/M02/M03/M04/M05＋全局检索），业务页全部挂空间壳（manifest space=True）。"""
    h = ['<nav class="side-nav">']
    for name, ps, _dom, _kind in _sidebar_module_defs(pages):
        # 平台侧边栏只收「非 space 页」——业务页全部挂空间壳后，含 space 页的组在此为空被跳过
        # （业务内容经空间壳阶段导航可达，不在平台侧边栏留死链）
        items = [p for p in ps if not p["space"] and not _in_settings_group(p)]
        if not items:
            continue
        expanded = any(p["file"] == cur for p in items)
        h.append('<div class="nav-group"><div class="nav-title" title="点击展开/收起本模块">%s</div>'
                 '<div class="nav-links"%s>%s</div></div>'
                 % (esc(name), "" if expanded else " hidden",
                    "".join(_nav_link(p, cur) for p in items)))
    st = [p for p in pages if _in_settings_group(p)]
    if st:
        # 2026-12-06 信息架构整改（用户批「毫不相干的内容放到一起」；业界 Setproduct 层级
        # 选型表：8-30 项必须 grouped sections）——设置域按功能内聚分四组，组内平铺：
        # 系统属性／身份与权限／平台治理／可观测。只加分组层，页归属与命名不变。
        st_groups = [
            ("系统属性", ("m01-11", "m01-12", "m01-18", "m01-16", "m01-17", "m01-14")),
            ("身份与权限", ("m02-01", "m02-02", "m02-03", "m01-03")),
            ("平台治理", ("m02-04", "m02-05", "m01-15", "m01-13")),
            ("可观测", ("m03-01",)),
        ]
        h.append('<div class="nav-group"><div class="nav-title">平台 <span>设置</span></div>')
        for gname, prefixes in st_groups:
            items = [p for p in st if p["file"].startswith(prefixes)]
            if not items:
                continue
            h.append('<div class="nav-sub">%s</div>' % esc(gname))
            h += [_nav_link(p, cur) for p in items]
        h.append("</div>")
    h.append("</nav>")
    return "".join(h)


def _page_phase(file):
    """页→主阶段（SPACE_PHASE_GROUPS 反查；ALWAYS 返回 'ALWAYS'）。"""
    for pid, _name, files in SPACE_PHASE_GROUPS:
        if file in files:
            return pid
    return None


def side_space_nav(pages, cur):
    """空间二级菜单＝阶段聚焦＋渐进披露（2026-12-05 晚定稿）：默认只展开**当前页所属阶段**，
    其余阶段折叠为单行标题（点击标题/切换器展开）——不再一次堆叠全部组；空间导航组与全程组
    恒显；页级阶段映射＝SPACE_PHASE_GROUPS（覆盖性断言）；契约见 phase-aware-navigation-spec.md §4。"""
    by_file = {p["file"]: p for p in pages}
    covered = sorted(f for _, _, files in SPACE_PHASE_GROUPS for f in files)
    expect = sorted(p["file"] for p in pages if p["space"])
    assert covered == expect, "空间阶段映射覆盖性校验失败：有页漏收或重收（%s vs %s）" % (covered, expect)
    cur_phase = _page_phase(cur) or "P5"
    # 当前页属全程组时无对应阶段选项，切换器落「全部阶段」，仍只展开全程组
    sel_phase = cur_phase if cur_phase in dict(SPACE_PHASES) else "all"
    h = ['<nav class="side-nav side-space">']
    h.append('<div class="space-head"><b>项目空间</b>'
             '<span class="dim">项目切换见顶栏（演示）</span></div>')
    opts = "".join('<option value="%s">%s</option>' % (pid, esc(name)) for pid, name in SPACE_PHASES)
    h.append('<div class="nav-group nav-always"><div class="nav-title">空间 <span>导航</span></div>'
             '<select class="phase-switch" id="phase-sw" title="当前阶段（演示）：聚焦该阶段关注面；'
             '点击阶段标题也可展开；全部阶段视图与全局检索始终可达">'
             '<option value="all">全部阶段</option>%s</select>'
             '<a class="nav-link" href="m01-05-projects.html">全部项目</a>'
             '<a class="nav-link" href="m01-19-dashboard.html">工作台</a></div>' % opts)
    # 默认选中当前阶段（select 的 selected 属性按 sel_phase 打；全程页落 all）
    if sel_phase != "all":
        h[-1] = h[-1].replace(
            '<option value="%s">%s</option>' % (sel_phase, dict(SPACE_PHASES)[sel_phase]),
            '<option value="%s" selected>%s</option>' % (sel_phase, dict(SPACE_PHASES)[sel_phase]))
    for pid, name, files in SPACE_PHASE_GROUPS:
        items = [by_file[f] for f in files if f in by_file]
        if not items:
            continue
        attr = ' data-phase="%s"' % pid
        if pid == "ALWAYS":
            attr = ' data-phase="always"'
        expanded = (pid == cur_phase or pid == "ALWAYS")
        h.append('<div class="nav-group"%s><div class="nav-title" title="点击展开/收起本阶段">%s</div>'
                 '<div class="nav-links"%s>%s</div></div>'
                 % (attr, esc(name), "" if expanded else " hidden",
                    "".join(_nav_link(p, cur) for p in items)))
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
    # 视觉优先级 tag（P0 主链 / P1 查询 / P2 配置纵深 / P3 条件范围；page-layout-spec §4）
    if page.get("pri"):
        head_tags.append('<span class="tag tag-pri pri-%s">%s</span>' % (page["pri"], page["pri"]))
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
        # NO_SHELL 页无壳无页头，但「每物理页可见 P 级标注」不变式仍保——右上角固定角标
        pri_tag = ('<div class="no-shell-pri"><span class="tag tag-pri pri-%s">%s</span></div>'
                   % (page["pri"], page["pri"])) if page.get("pri") else ""
        return ("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n"
                '<meta name="viewport" content="width=device-width,initial-scale=1">\n'
                "<title>%s · hermitix orbit 原型</title>\n"
                '<link rel="stylesheet" href="%sassets/app.css">\n</head>\n'
                '<body class="no-shell" data-demo-state="normal">\n%s%s\n'
                '<script src="%sassets/app.js"></script>\n</body>\n</html>\n'
                % (esc(page["title"]), prefix, pri_tag, body, prefix))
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
    """门户首页：平级能力模块卡（无 F 族层）＋ 全量清单折叠收权（design-style 禁平铺）。

    结构：
      ① fam-layers：单一「能力模块」grid——七类测试类型卡（功能/自动化/前端/安全/精准/性能/混沌，
        卡头标记「测试类型」）与 Mock 服务、监控拓扑、制品仓库、测试数据、知识库、测试报告及
        平台能力（平台管理/权限与策略/审计日志/通知与投递/开放集成/检索与追溯）共 19 模块平级；
        运维值班、任务调度与调研与问卷不占首屏（2026-12-05 用户修正：运维值班移除、任务调度降为
        测试类型的功能点、调研与问卷属条件包未经定档），经侧边栏与全量清单直达；交付生命周期
        （M06/M07/M08）与测试管理（M09/M11）
        同样不占首屏；
      ② portal-full：<details> 折叠的原逐行全量表（127 行全量信息不丢失，默认收权）。
    模块/页数/代表页一律自 pages 实算（_module_defs 覆盖性断言），无硬编码计数。
    人员角色维度不进入门户：其归宿为产品首页 m01-22-home（persona §3 六人群矩阵＋
    FR-M29 访问策略，按账号动态渲染、fail-closed），详见 handoffs/门户角色卡去留-决策分析.md。
    """
    n_rows = len(pages)
    n_share = sum(1 for q in pages if q["share"])
    n_phys = n_rows - n_share
    n_rep = sum(1 for q in pages if q["rep"])
    n_off = sum(1 for q in pages if not q["share"] and q["dom"] in OFF_PORTAL_DOMS)
    n_off += sum(len(ps) for _, ps, _ in _off_portal_modules(pages))
    # ① 分层入口：平级能力模块卡（F1–F6 族层与「测试工程/支撑与联调/数据与知识/执行与运维/
    #    集成与横切」族名废弃；manifest 域不动，仅门户/侧边栏/空间导航呈现层重组）
    mods = _module_defs(pages)
    n_mod_pages = sum(len(ps) for _, ps, _, _ in mods)
    dom_cards = []
    # 裸卡断言（2026-12-06 整改后固化）：每个门户平级模块至少一个代表页进入卡片链接区，
    # 否则用户看到「有标题无入口」的空卡（REP-97 收口线的机器等价物）。
    for _n, _ps, _d, _k in mods:
        assert any(p.get("rep") for p in _ps), "裸卡：模块 %s 无代表页（rep）" % _n
    for name, ps, dom, is_type in mods:
        reps = [p for p in ps if p["rep"]][:3]
        links = "".join('<a class="lk lk-entry" href="pages/%s.html">%s</a>'
                        % (p["file"], esc(p["title"])) for p in reps)
        kind = '<em class="card-kind">测试类型</em>' if is_type else ""
        dom_cards.append(
            '<div class="dom-card"><div class="dom-card-hd">%s<b>%s</b><span>%d 页</span></div>'
            '<div class="dom-card-links">%s</div>'
            '<a class="dom-card-all" href="#dom-%s">全部 %d 页 ↓</a></div>'
            % (kind, esc(name), len(ps), links, dom.split()[0], len(ps)))
    fam_secs = ['<section class="fam" id="fam-modules"><h2>能力模块<em>%d 模块 · %d 物理页</em></h2>'
                '<div class="fam-grid">%s</div>'
                '<p class="dim">平级呈现：七类测试类型与 Mock 服务、监控拓扑、制品仓库、测试数据、'
                '知识库、测试报告及平台能力同级；运维值班、任务调度与调研与问卷不占首屏（任务调度是测试'
                '类型的功能点，调研与问卷属条件包未经定档）；连同交付生命周期与测试管理（M06～M09、M11）'
                '共 %d 页不占首屏，均经左侧导航或底部全量清单直达；平台设置（/settings 路由页）经顶栏'
                '「平台管理」进入。页面的域归属以 manifest 为单一真源，本首屏只重组呈现层。</p></section>'
                % (len(mods), n_mod_pages, "".join(dom_cards), n_off)]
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
            '<nav class="fam-layers" aria-label="能力模块">%s</nav>'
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
               "".join(fam_secs), n_rows, "".join(rows)))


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
    L.append("| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |")
    L.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for i, p in enumerate(pages, 1):
        e = extras.get(p["file"]) or {}
        purpose = (e.get("purpose") or p["note"] or "").replace("|", "／")
        L.append("| %d | %s%s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s |"
                 % (i, p["file"] + ".html" if not p["share"] else "（共页）", "　↳" + p["share"] if p["share"] else "",
                    p["title"], p["route"].replace("|", "／"), p["dom"], p["seq"], p["kind"],
                    p.get("pri") or ("（共页）" if p["share"] else ""),
                    p["fp"], p.get("aaa") or "开/403/链 mock（默认）",
                    "★" if p["rep"] else "", "共页" if p["share"] else "", purpose))
    L.append("\n## 统计\n")
    L.append("- 页面清单行数：%d（含共页挂注 %d）｜物理页：%d｜代表页：%d"
             % (n_rows, n_rows - n_phys, n_phys, n_rep))
    L.append("- 版式分布：%s" % "、".join(
        "%s %d" % (k, sum(1 for p in pages if p["kind"] == k and not p["share"]))
        for k in ("custom", "form", "detail", "list", "monitor", "timeline")))
    L.append("- 优先级分布：%s（判据＝page-layout-spec §4 机械化规则；域级分层权威＝test-domain-layering-persona.md §2）"
             % "、".join(
                 "%s %d" % (k, sum(1 for p in pages if p.get("pri") == k))
                 for k in ("P0", "P1", "P2", "P3")))
    L.append("- FP 状态：显式锚点 %d ｜ 聚合/衍生归口 %d ｜ 待挂 FP %d（待裁决）"
             % (sum(1 for p in pages if not p["share"] and p["fp"] not in ("待挂 FP",) and "—" not in p["fp"]),
                sum(1 for p in pages if not p["share"] and "—" in p["fp"]),
                sum(1 for p in pages if not p["share"] and p["fp"] == "待挂 FP")))
    L.append("- 待建候选页：%s" % ("、".join(p["file"] for p in pages if "待建" in (p["note"] or "")) or "无"))
    L.append("\n本索引随 build.py 重新生成；源事实 authority＝docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/序号转录自 19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）。\n")
    return "\n".join(L)