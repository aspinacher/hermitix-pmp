# -*- coding: utf-8 -*-
"""validate.py —— EXTRA 规格文件单文件校验器（worker 自检＋主理人验收用）。
用法：python tools/validate.py spec_f3.py [spec_f4.py ...]
校验：键集合/列定义/池可解析/跳转目标存在/kind 与 manifest 一致/物理页全覆盖不重；
      视觉优先级 pri 合法性＋§4.1 规则级联机检（pri_rules，判据＝page-layout-spec §4.1 文档原文）。
"""
import os
import re
import sys

TOOLS = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, TOOLS)
import pools  # noqa: E402
import pri_rules  # noqa: E402
from manifest import PAGES  # noqa: E402

ALLOWED = {"purpose", "cols", "actions", "filters", "links", "n", "flow", "fields",
           "tabs", "body", "stats", "banner", "empty"}
PHYS = {}          # file -> manifest entry（物理页）
SHARE = {}         # file -> share target
for p in PAGES:
    if p["share"]:
        SHARE[p["file"]] = p["share"]
    else:
        PHYS[p["file"]] = p
COL_KINDS = {"list", "monitor", "timeline"}


def pool_ok(spec):
    if isinstance(spec, str):
        return spec in pools.POOLS
    if isinstance(spec, tuple) and spec and spec[0] in ("id", "dt", "num"):
        return True
    if isinstance(spec, list):
        return True
    return False


def validate(path):
    name = os.path.basename(path)
    ns = {}
    with open(path, encoding="utf-8") as f:
        exec(compile(f.read(), path, "exec"), ns)
    extra = ns.get("EXTRA")
    assert isinstance(extra, dict), f"{name}: 无 EXTRA dict"
    seen = {}
    for file, e in extra.items():
        assert file in PHYS, f"{name}: 未登记物理页 {file}"
        assert file not in seen, f"{name}: {file} 重复"
        seen[file] = True
        m = PHYS[file]
        bad = set(e) - ALLOWED
        assert not bad, f"{name}/{file}: 非法键 {sorted(bad)}"
        assert e.get("purpose"), f"{name}/{file}: 缺 purpose"
        assert len(e["purpose"]) <= 120, f"{name}/{file}: purpose 超长"
        kind = m["kind"]
        if kind in COL_KINDS:
            cols = e.get("cols")
            assert cols and isinstance(cols, list), f"{name}/{file}: kind={kind} 缺 cols"
            for c in cols:
                assert isinstance(c, (list, tuple)) and 3 <= len(c) <= 5, f"{name}/{file}: 列定义 {c}"
                assert pool_ok(c[2]), f"{name}/{file}: 池不可解析 {c}"
            assert 3 <= len(cols) <= 9, f"{name}/{file}: 列数 {len(cols)} 越界(3-9)"
        if kind == "form":
            fields = e.get("fields")
            assert fields and isinstance(fields, list), f"{name}/{file}: form 缺 fields"
            for c in fields:
                assert isinstance(c, (list, tuple)) and 3 <= len(c) <= 5, f"{name}/{file}: 字段 {c}"
                assert pool_ok(c[2]), f"{name}/{file}: 字段池不可解析 {c}"
            assert 2 <= len(fields) <= 12, f"{name}/{file}: 字段数越界"
        if kind == "detail":
            tabs = e.get("tabs")
            assert tabs and isinstance(tabs, list) and all(isinstance(t, str) for t in tabs), \
                f"{name}/{file}: detail 缺 tabs（list[str]）"
            assert e.get("cols"), f"{name}/{file}: detail 缺 cols"
        if "actions" in e:
            assert isinstance(e["actions"], list) and all(isinstance(x, str) for x in e["actions"]), \
                f"{name}/{file}: actions 必须 list[str]"
        if "filters" in e:
            # filters 支持 list[str]（旧惯例：标签＝cols 列名）或 list[(标签, 池)]（2026-12-06 增补：
            # 显式指定数据池，禁「环境」类筛选项回落 user 人名池）
            def _flt_ok(x):
                return isinstance(x, str) or (isinstance(x, (list, tuple)) and len(x) == 2
                                             and all(isinstance(y, str) for y in x))
            assert isinstance(e["filters"], list) and all(_flt_ok(x) for x in e["filters"]), \
                f"{name}/{file}: filters 必须 list[str] 或 list[(标签, 池)]"
        for lk in e.get("links", []):
            assert isinstance(lk, (list, tuple)) and len(lk) == 2, f"{name}/{file}: links 项 {lk}"
            assert lk[1] in PHYS or lk[1] == "__portal__", f"{name}/{file}: 跳转目标不存在 {lk}"
        if "n" in e:
            assert isinstance(e["n"], int) and 3 <= e["n"] <= 24, f"{name}/{file}: n 越界"
    return sorted(seen)


def main():
    paths = sys.argv[1:]
    if not paths:
        # 无参＝全区文件（动态发现，新增 spec 文件无需改任何入口）
        paths = [os.path.join(TOOLS, n) for n in sorted(os.listdir(TOOLS))
                 if re.fullmatch(r"spec_f\d+\.py", n)]
    # 视觉优先级标注机检（P0..P3，物理页必填；判据＝page-layout-spec §4）
    bad_pri = [p["file"] for p in PHYS.values() if p.get("pri") not in ("P0", "P1", "P2", "P3")]
    assert not bad_pri, f"物理页 pri 缺失或非法: {bad_pri}"
    # §4.1 机械化规则机检（逐页 pri 必须可由规则级联解释；判据＝spec 文档原文，单一实现＝pri_rules）
    n, order, dist = pri_rules.check()
    print(f"视觉优先级规则机检 PASS：{n} 物理页全部有 §4.1 规则出处（级联 {order}）；分布 {dist} 与声明一致")
    total = []
    for path in paths:
        got = validate(os.path.abspath(path))
        total += got
        print(f"OK {os.path.basename(path)}: {len(got)} 页 -> {got[0]}..{got[-1]}")
    dup = {x for x in total if total.count(x) > 1}
    assert not dup, f"跨文件重复页: {sorted(dup)}"
    missing = sorted(set(PHYS) - set(total))
    print(f"合计 {len(total)}/{len(PHYS)} 物理页；缺 {len(missing)}: {missing}")
    assert not missing, "存在未覆盖物理页"


if __name__ == "__main__":
    main()