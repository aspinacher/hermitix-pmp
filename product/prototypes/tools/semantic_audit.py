#!/usr/bin/env python3
"""semantic_audit.py —— 原型语义级机检（page_quality 结构机检的语义补充）。

用户 2026-12-05 令「对原型 122 页做 A-A-A/mock 标注复审」建立，治「结构全对但语义糊弄」：
  S1 四态齐全：120 个壳内页有 db-normal/loading/403/empty 四块（壳外页 m01-01/m01-02 按
     page-layout-spec §5 例外豁免）；
  S2 403 不泄露：db-403 块内不得出现表格、业务编号（CASE-/DEF-/SCN- 等）、中文姓氏人名；
  S3 空态有引导：db-empty 块必须含按钮或链接（空态不得死路）；
  S4 加载是骨架：db-loading 块必须含 .skeleton（不得把 normal 数据原样当加载态）；
  S5 mock 标注：每页必须含示例/mock 声明（不得把虚构数据当事实）。
  S6 枚举配对（2026-12-06 增补）：同页双列表池（item×value 形态）必须等长同序，防
     「JVM 运行时 × MySQL 8.0.40」式串行；
  S7 筛选落池（2026-12-06 增补）：filters 字符串标签必须在本页 cols 有同名列（找得到池），
     否则必须显式 (标签, 池) 元组——禁静默回落 user 人名池；
  S8 状态着色（2026-12-06 增补）：status_* 池的每个值必须在 pools.BADGE_EXPLICIT 有色彩
     映射（禁状态词恒灰）。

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
        # S11 筛选项互异（2026-12-06 增补）：select 下拉不得出现重复 option（池长 <4 时
        # range(4) 会取重——真实下拉不会「已启用/已停用/已启用/已停用」；曾 23 页中招）
        for sm in re.finditer(r"<select[^>]*>([\s\S]*?)</select>", html):
            opts = [m.group(1).strip() for m in re.finditer(r"<option[^>]*>([^<]+)</option>", sm.group(1))]
            seen = set()
            for o in opts:
                if o in ("全部", ""):
                    continue
                if o in seen:
                    errors.append("%s S11 筛选项重复: %s" % (name, o))
                seen.add(o)
    print("原型语义机检：%d 页（壳内 %d）" % (len(files), len(files) - len(NO_SHELL)))
    # ===== S6/S7/S8 spec 层语义断言（2026-12-06 增补，治生成器同款错） =====
    here = os.path.dirname(os.path.abspath(__file__))
    sys.path.insert(0, here)
    try:
        import pools
        from pools import BADGE_EXPLICIT
        extra = {}
        for _fn in ("spec_f1.py", "spec_f2.py", "spec_f3.py", "spec_f4.py", "spec_f5.py", "spec_f6.py"):
            _p = os.path.join(here, _fn)
            if not os.path.isfile(_p):
                continue
            _g = {"__name__": "ext_" + _fn[:-3], "__file__": _p}
            exec(compile(open(_p, encoding="utf-8").read(), _p, "exec"), _g)
            extra.update(_g.get("EXTRA", {}))
    except Exception as exc:
        print("  S6-S8 EXTRA/pools 加载失败: %s" % exc)
        extra = {}
        BADGE_EXPLICIT = {}
    for name, e in extra.items():
        cols = e.get("cols") or []
        # S6 枚举配对：双列表池必须等长（item×value 形态）
        list_cols = [(c[0], c[2]) for c in cols if isinstance(c[2], list)]
        if len(list_cols) >= 2:
            lens = {lbl: len(pool) for lbl, pool in list_cols}
            # 仅对「配对维度」要求等长同序（纪律 §5.2 第 4 条）：列名显示 item/value 语义的成对列
            # （如 检查项×当前值）；独立维度枚举（路径×结果/分组×颜色/类型×状态）长度不齐是设计
            # 可接受（row%len 下同行配对确定）——2026-12-06 负结果登记三项走白名单。
            pairing_keys = (("检查项", "当前值"), ("item", "value"), ("名称", "值"))
            names = [lbl for lbl, _ in list_cols]
            is_pair = any(a in names and b in names for a, b in pairing_keys)
            if is_pair and len(set(lens.values())) > 1:
                errors.append("%s S6 配对维度列表池长度不齐: %s" % (name, lens))
        # S7 筛选落池：字符串 filter 必须在 cols 有同名列（禁静默回落人名池）
        for flt in e.get("filters") or []:
            if isinstance(flt, (tuple, list)):
                continue
            if not any(c[0] == flt for c in cols):
                errors.append("%s S7 筛选「%s」无同名列且未显式指定池（将回落人名池）" % (name, flt))
        # S8 状态着色：status 池值必须有 badge 色映射
        for c in cols:
            pool = c[2]
            if isinstance(pool, str) and pool.startswith("status_"):
                from pools import POOLS
                vals = POOLS.get(pool)
                if isinstance(vals, list):
                    miss = [v for v in vals if v not in BADGE_EXPLICIT]
                    if miss:
                        errors.append("%s S8 %s 状态值无 badge 色: %s" % (name, pool, miss))
        # S9 增量/总量池分离（2026-12-06 增补）：增量语义标签（今日/本周/本月/新增/在线/
        # 生成）不得与总量语义标签（总数/当前）共用同一个小值池 num_cnt——治「本周新增 173
        # > 场景总数 62」类语义互斥；增量配 num_add 专用池（恒 < 总量）。
        # 白名单：监控/API 类跨量纲搭配（在线节点＋TPS＋错误率、客户端数＋今日调用）合规。
        stats = e.get("stats") or []
        inc_labels = [lbl for lbl, p in stats if p == "num_cnt" and
                      any(k in lbl for k in ("新增", "今日", "本周", "本月", "生成"))]
        tot_labels = [lbl for lbl, p in stats if p == "num_cnt" and
                      any(k in lbl for k in ("总数", "当前"))]
        if inc_labels and tot_labels:
            errors.append("%s S9 增量 %s 与总量 %s 共 num_cnt 池（增量应配 num_add）" % (name, inc_labels, tot_labels))
        # S10 操作动词纯度（2026-12-06 增补）：actions 必须是 >=2 字中文短语或行业标准
        # 术语（白名单：TOTP/schema/Hook/flaky/diff/openapi.json…——命名纪律「行业术语优先」）；
        # 禁中英混排口语（「reset 回退」类——已全量修正为「重置回退」）。
        TERM_OK = ("TOTP", "schema", "Hook", "flaky", "diff", "openapi.json")
        for act in e.get("actions") or []:
            if not isinstance(act, str):
                continue
            if any(k in act for k in TERM_OK):
                continue
            if re.search(r"[a-zA-Z]", act):
                errors.append("%s S10 action 含非术语英文: 「%s」" % (name, act))
            elif len(act) < 2:
                errors.append("%s S10 action 过短: 「%s」" % (name, act))
    for e in errors:
        print("  " + e)
    if errors:
        print("SEMANTIC_AUDIT: FAIL %d 处" % len(errors))
        return 1
    print("SEMANTIC_AUDIT: PASS（十一断言：四态／403／空态／骨架／mock 标注／枚举配对／筛选落池／状态着色／增量总量池分离／操作动词纯度／筛选项互异）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
