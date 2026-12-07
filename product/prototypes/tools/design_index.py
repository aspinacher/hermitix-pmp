# -*- coding: utf-8 -*-
"""design_index.py —— design-index.md 母索引＋分册生成（AGENTS 硬规则 22 自 render.py 拆出）。

输入：pages（manifest.PAGES）＋extras（EXTRA dict）。
输出：{相对路径: 内容} —— 母索引（勾稽/统计/分册指针）＋按域簇分册。
由 build.py 调用；render.design_index_md 转发到本模块（兼容旧调用方）。
"""
import io
import os

def _design_index_md(pages, extras):
    """设计索引拆分版（AGENTS 硬规则 22）：母索引＋按域分册（母文件保留勾稽/统计/指针）。

    返回 {相对路径: 内容}。母索引含：版本口径/FP 勾稽/逐域分区指针表/全局统计；
    分册按域簇拆（平台与权限/管理轮/测试领域/支撑与横切），每册含该簇逐页规格表。
    """
    n_rows = len(pages)
    n_phys = sum(1 for p in pages if not p["share"])
    n_rep = sum(1 for p in pages if p["rep"] and not p["share"])
    n_gap = [p for p in pages if not p["share"] and p["fp"] == "待挂 FP"]
    clusters = [
        ("平台与权限域", ("M01", "M02", "M03", "M04", "M05", "M19"), "design-index-平台与权限域-v1.md"),
        ("管理轮域", ("M06", "M07", "M08", "M26", "M27", "M28"), "design-index-管理轮域-v1.md"),
        ("测试领域域", ("M10", "M13", "M20", "M21", "M22", "M23", "M24", "M25"), "design-index-测试领域域-v1.md"),
        ("支撑与横切域", ("M09", "M11", "M12", "M14", "M15", "M16", "M17", "M18", "M29", "M30"), "design-index-支撑与横切域-v1.md"),
    ]

    def row(p, i):
        e = extras.get(p["file"]) or {}
        purpose = (e.get("purpose") or p["note"] or "").replace("|", "／")
        return ("| %d | %s%s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %s |"
                % (i, p["file"] + ".html" if not p["share"] else "（共页）",
                   "　↳" + p["share"] if p["share"] else "",
                   p["title"], p["route"].replace("|", "／"), p["dom"], p["seq"], p["kind"],
                   p.get("pri") or ("（共页）" if p["share"] else ""),
                   p["fp"], p.get("aaa") or "开/403/链 mock（默认）",
                   "★" if p["rep"] else "", "共页" if p["share"] else "", purpose))

    head_common = [
        "| # | 文件 | 页面 | 路由 | 所属域 | 域内序 | 版式 | 优先级 | FP | A-A-A | 代表 | 共页 | 目的（EXTRA） |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    out = {}
    # ===== 分册 =====
    covered = set()
    for cname, prefixes, fname in clusters:
        sel = [(i, p) for i, p in enumerate(pages, 1) if p["dom"].split()[0] in prefixes]
        covered.update(i for i, _ in sel)
        if not sel:
            continue
        cl = []
        cl.append("# 设计索引分册 · " + cname + "（design-index）")
        cl.append("")
        cl.append("| 文档版本 | v1.0（2026-12-07 自母索引拆分） | 文档状态 | 评审稿 | 母文件 | product/design-docs/design-index.md |")
        cl.append("")
        cl.append("> 本文件为 `product/design-docs/design-index.md` 的分册（AGENTS 硬规则 22 按域簇拆分）；随 build.py 重新生成。")
        # D9 指针口径：design-docs 族文件须含「职责矩阵见→README」指针段（dgate D9 机检）
        cl.append("> 指针：本文件为分册，职责矩阵见 `product/design-docs/README.md`（见该索引的分册登记；母文件指针同）。")
        cl.append("")
        cl.append("## 逐页规格（%d 行）" % len(sel))
        cl += head_common
        cl += [row(p, i) for i, p in sel]
        out["product/design-docs/" + fname] = "\n".join(cl).rstrip() + "\n"
    # 覆盖性断言：全部行必须入某簇（防漏收）
    assert covered == set(range(1, len(pages) + 1)), "design-index 分册覆盖性失败"
    # ===== 母索引 =====
    ml = []
    ml.append("# 设计索引 · 全量页面清单（design-index）\n")
    ml.append("> 版本：v1.2 ｜ 2026-12-07 ｜ 由 `python tools/build.py` 从 manifest.py＋spec_f1..f6.py 自动生成，勿手改\n")
    ml.append("> 口径：页面清单逐域实数相加 **%d 行** − 跨域共页 **%d 行**（M02/M03 审计日志 1；M14/M15 共 4）＝ **%d 个物理页**。\n"
             % (n_rows, n_rows - n_phys, n_phys))
    if n_gap:
        ml.append("> FP 勾稽：待挂 FP %d 页（%s；见 requirements-summary.md §6，待产品/甲方裁决）。\n"
                 % (len(n_gap), "、".join(p["title"] for p in n_gap)))
    else:
        ml.append("> FP 勾稽：全部物理页均有 FP 锚点或归口登记，无待挂缺口。\n")
    ml.append("\n## 分册指针（AGENTS 硬规则 22 按域簇拆分）\n")
    ml.append("| 分册 | 覆盖域 | 行数 |")
    ml.append("|---|---|---|")
    for cname, prefixes, fname in clusters:
        cnt = sum(1 for p in pages if p["dom"].split()[0] in prefixes)
        if cnt:
            ml.append("| [%s](%s) | %s | %d |" % (cname, fname, "/".join(prefixes), cnt))
    ml.append("\n## 统计\n")
    ml.append("- 页面清单行数：%d（含共页挂注 %d）｜物理页：%d｜代表页：%d"
             % (n_rows, n_rows - n_phys, n_phys, n_rep))
    ml.append("- 版式分布：%s" % "、".join(
        "%s %d" % (k, sum(1 for p in pages if p["kind"] == k and not p["share"]))
        for k in ("custom", "form", "detail", "list", "monitor", "timeline")))
    ml.append("- 优先级分布：%s（判据＝page-layout-spec §4 机械化规则；域级分层权威＝test-domain-layering-persona.md §2）"
             % "、".join("%s %d" % (k, sum(1 for p in pages if p.get("pri") == k))
                        for k in ("P0", "P1", "P2", "P3")))
    ml.append("- FP 状态：显式锚点 %d ｜ 聚合/衍生归口 %d ｜ 待挂 FP %d（待裁决）"
             % (sum(1 for p in pages if not p["share"] and p["fp"] not in ("待挂 FP",) and "—" not in p["fp"]),
                sum(1 for p in pages if not p["share"] and "—" in p["fp"]),
                sum(1 for p in pages if not p["share"] and p["fp"] == "待挂 FP")))
    ml.append("- 待建候选页：%s" % ("、".join(p["file"] for p in pages if "待建" in (p["note"] or "")) or "无"))
    ml.append("\n本索引随 build.py 重新生成；源事实 authority＝docs/需求文档/需求文档-v1.md（FR-M01～M29）＋docs/方案文档/解决方案-v1.md；页面/路由/序号转录自 19 域册 §五 页面清单（旧基线存档 backup/docs-legacy-20261130/，仅作来源提炼）。\n")
    out["product/design-docs/design-index.md"] = "\n".join(ml)
    return out



def design_index_md(pages, extras):
    """兼容 render.py 旧调用名：直接转发本模块主函数。"""
    return _design_index_md(pages, extras)
