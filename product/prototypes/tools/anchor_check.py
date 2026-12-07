# -*- coding: utf-8 -*-
"""anchor_check.py —— 原型 FR 锚点完整性校验：需求文档登记表 ↔ 原型页面双向对齐。

守护 REP-24/REP-97 两批人工收口结论的机器等价物，堵四类漂移（判据全部由
docs/需求文档/需求文档-v1.md 与 tools/manifest.py 实算，零硬编码）：
  1) EXTRA 孤儿键 = 0：删页遗留死配置。build.py 只强制「物理页被 EXTRA 全覆盖」，
     反向孤儿键不拦（m17-08-diag-cases 即该类缺陷，靠人工盘点才发现）。
  2) 孤儿 custom body = 0：tools/bodies/*.html 全部归属物理页。
  3) FR 锚点双向：页面引用的 FR-Mxx 必须登记于需求文档 FR 表（文档重排后页面
     仍引旧号即失败）；FR 表每条 FR 至少一个页面锚点（新增需求漏建承载页即失败）；
     每个物理页至少一个 FR 引用或 FP 挂点（REP-97 收口线）。
  4) FP 挂点登记：manifest fp 的旧 FP 码必须能在 FR 表第二列括注中找到映射
     （如 B4→FR-M01、H2→FR-M13；文档改写使码失联即失败）。FR 形式锚点与
     「—（壳件/聚合/衍生）」归口跳过；反向按码覆盖不强制——manifest 一页一码
     粒度天然多对一承载，按码覆盖会误报。
用法：python tools/anchor_check.py（cwd 无关，按本文件位置锚定仓库根）。
"""
import io
import os
import re
import sys


# 仓库根：从本文件位置向上查找含 product/prototypes/tools/build.py 的目录
# （结构锚定，不数层级、不依赖调用方 cwd，与 zero_drift.py 同一手法）
def find_repo_root(start):
    path = os.path.dirname(os.path.abspath(start))
    while True:
        if os.path.isfile(os.path.join(path, "product", "prototypes", "tools", "build.py")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            raise SystemExit("FR 锚点校验：未找到仓库根（缺少 product/prototypes/tools/build.py）")
        path = parent


REPO_ROOT = find_repo_root(__file__)
DOC_REQ = os.path.join(REPO_ROOT, "docs", "需求文档", "需求文档-v1.md")
TOOLS = os.path.join(REPO_ROOT, "product", "prototypes", "tools")
BODIES = os.path.join(TOOLS, "bodies")
sys.path.insert(0, TOOLS)
from manifest import PAGES  # noqa: E402

PHYS = {p["file"]: p for p in PAGES if not p["share"]}
SHARE = [p for p in PAGES if p["share"]]
# FR 表登记行：`| FR-Mxx |`（需求文档 §10 FR 表；全文散见引用不作为登记）
FR_ROW = re.compile(r"^\|\s*\*{0,2}FR-M(\d+)\s*\|")
# FR 表第二列括注内的旧 FP 码：`（A1/A2/A4/B1/B2/B4-B7）`；区间与 ★ 后缀需展开/剥离
FP_PAREN = re.compile(r"（([^）]*)）")
FP_RANGE = re.compile(r"^([A-Z])(\d+)-([A-Z])(\d+)$")
FP_CODE = re.compile(r"^[A-Z]\d+$")
# manifest fp 括注注释（如「（共页挂注）」「（横切新增）」），剥噪后取码
FP_ANNOT = re.compile(r"（[^）]*）")
# 页面锚点写法：FR-Mxx／FR-Mxx/Myy/Mzz 链式／FR-Mxx（括注）；编号统一补零到两位
FR_MENTION = re.compile(r"FR-M(\d+)((?:/M\d+)+)?")
SPEC_FILE = re.compile(r"^spec_f\d+\.py$")


def fr_id(num):
    return "FR-M%02d" % int(num)


def load_extra():
    """合并 spec_f1..f6 EXTRA（与 build.py load_extras 同源同序，禁重复键）。"""
    extra = {}
    for name in sorted(os.listdir(TOOLS)):
        if not SPEC_FILE.match(name):
            continue
        path = os.path.join(TOOLS, name)
        ns = {}
        with open(path, encoding="utf-8") as f:
            exec(compile(f.read(), path, "exec"), ns)
        section = ns.get("EXTRA")
        assert isinstance(section, dict), "%s: 无 EXTRA dict" % name
        for key, value in section.items():
            assert key not in extra, "EXTRA 跨文件重复: %s" % key
            extra[key] = value
    return extra


def iter_strings(obj):
    if isinstance(obj, str):
        yield obj
    elif isinstance(obj, (list, tuple)):
        for item in obj:
            yield from iter_strings(item)
    elif isinstance(obj, dict):
        for item in obj.values():
            yield from iter_strings(item)


def fr_mentions(text):
    """抽取一段文本里的 FR 编号集合（链式写法 FR-M04/M17/M28 展开为三条）。"""
    found = set()
    for m in FR_MENTION.finditer(text):
        found.add(fr_id(m.group(1)))
        if m.group(2):
            for cont in re.finditer(r"/M(\d+)", m.group(2)):
                found.add(fr_id(cont.group(1)))
    return found


def read_registry():
    """解析 FR 表：返回 (FR 编号集合, 登记 FP 码集合)。

    FP 码自第二列括注展开：斜杠分隔、B4-B7 式区间展开、★ 后缀剥离；
    横切新增行（「横切新增」「无旧 FP 挂点」）不含旧码，跳过。
    """
    # AGENTS 硬规则 22 拆分后：FR 全表迁至 docs/需求文档/功能需求明细-v1.md（母文件仅留指针）
    req_files = [DOC_REQ]
    if not any(FR_ROW.match(ln) for ln in io.open(DOC_REQ, encoding="utf-8").read().splitlines()):
        req_files = [os.path.join(os.path.dirname(DOC_REQ), '功能需求明细-v1.md')]
    for _rf in req_files:
        if not os.path.exists(_rf):
            raise SystemExit("FR 锚点校验：缺需求文档 " + _rf)
    frs, codes = set(), set()
    for _rf in req_files:
      with open(_rf, encoding="utf-8") as f:
        for line in f.read().splitlines():
            m = FR_ROW.match(line)
            if not m:
                continue
            frs.add(fr_id(m.group(1)))
            cells = line.split("|")
            if len(cells) < 3:
                continue
            pm = FP_PAREN.search(cells[2])
            if not pm:
                continue
            body = pm.group(1)
            if "横切" in body or "无旧 FP" in body:
                continue
            for part in body.replace("，", "/").split("/"):
                part = part.strip().rstrip("★").strip()
                rm = FP_RANGE.match(part)
                if rm and rm.group(1) == rm.group(3):
                    codes |= {rm.group(1) + str(n)
                              for n in range(int(rm.group(2)), int(rm.group(4)) + 1)}
                elif FP_CODE.match(part):
                    codes.add(part)
    if not frs:
        raise SystemExit("FR 锚点校验：需求文档未解析到任何 FR 表登记行")
    return frs, codes


def fp_tokens(fp):
    """manifest fp 的旧 FP 码令牌；FR 形式锚点与「—」归口返回空。"""
    fp = (fp or "").strip()
    if not fp or fp.startswith("—") or fp.startswith("FR-M"):
        return []
    fp = FP_ANNOT.sub("", fp)
    return [t.strip().rstrip("★") for t in fp.split("/") if t.strip()]


def page_fr_ids(entry, page):
    """单页锚点来源：EXTRA 全部字符串值＋manifest note/fp＋custom body 文本。"""
    texts = list(iter_strings(entry)) + [page["note"], page["fp"]]
    body = os.path.join(BODIES, page["file"] + ".html")
    if os.path.exists(body):
        with open(body, encoding="utf-8") as f:
            texts.append(f.read())
    found = set()
    for text in texts:
        found |= fr_mentions(text)
    return found


def has_fp_anchor(page):
    return bool(page["fp"]) and not page["fp"].startswith("—")


def main():
    registry, fp_registry = read_registry()
    if not registry:  # 规则22⑨：FR 登记表解析为空＝拆分后母文件仅剩指针时未读分册
        raise SystemExit("规则22⑨：FR 登记表为空（需求文档母文件仅剩指针时未读分册）")
    extra = load_extra()
    errs = []

    # 1) EXTRA 孤儿键（删页遗留死配置）
    orphan_extra = sorted(set(extra) - set(PHYS))
    if orphan_extra:
        errs.append("EXTRA 孤儿键 %d（不在 manifest 物理页）: %s" % (len(orphan_extra), orphan_extra))

    # 2) 孤儿 custom body
    orphan_bodies = []
    if os.path.isdir(BODIES):
        for name in sorted(os.listdir(BODIES)):
            if name.endswith(".html") and name[:-5] not in PHYS:
                orphan_bodies.append(name)
    if orphan_bodies:
        errs.append("孤儿 custom body %d（不对应物理页）: %s" % (len(orphan_bodies), orphan_bodies))

    # 3)/4)/5) 页面侧锚点收集（共页挂注行纳入「登记」检查，不纳入覆盖/无锚点检查）
    all_frs = set()
    page_frs = {}
    unanchored = []
    for file_name, page in sorted(PHYS.items()):
        ids = page_fr_ids(extra.get(file_name), page)
        page_frs[file_name] = ids
        all_frs |= ids
        if not ids and not has_fp_anchor(page):
            unanchored.append(file_name)
    unknown = sorted(all_frs - registry)
    if unknown:
        detail = {f: sorted(page_frs[f] - registry) for f in page_frs if page_frs[f] - registry}
        errs.append("锚点引用未登记 FR %d 条: %s（分布: %s）" % (len(unknown), unknown, detail))

    for p in SHARE:
        stray = fr_mentions(p["note"] + " " + p["fp"]) - registry
        if stray:
            errs.append("共页挂注行 %s 引用未登记 FR: %s" % (p["file"], sorted(stray)))

    uncovered = sorted(registry - all_frs)
    if uncovered:
        errs.append("需求文档登记 FR 无任何页面锚点 %d 条: %s" % (len(uncovered), uncovered))

    if unanchored:
        errs.append("物理页无锚点（无 FR 引用且无 FP 挂点）%d 个: %s" % (len(unanchored), unanchored))

    # 4) FP 挂点登记：manifest fp 旧码必须能在 FR 表括注中找到映射
    fp_used = {}
    for file_name, page in sorted(PHYS.items()):
        for token in fp_tokens(page["fp"]):
            fp_used.setdefault(token, []).append(file_name)
    fp_unregistered = {t: pages for t, pages in fp_used.items() if t not in fp_registry}
    if fp_unregistered:
        errs.append("manifest fp 引用未登记 FP 码 %d 种: %s"
                    % (len(fp_unregistered), {t: p[:3] for t, p in sorted(fp_unregistered.items())}))

    if errs:
        print("FR 锚点校验失败 %d 项：" % len(errs))
        for e in errs[:40]:
            print("  - " + e)
        sys.exit(1)
    print("FR 锚点校验 PASS：登记 %d 条全部有页面锚点；页面引用 %d 条全部已登记；"
          "FP 挂点 %d 种全部登记于 FR 表括注（登记码 %d 种）；"
          "EXTRA 键 %d == 物理页 %d（孤儿键 0）；custom body 全部归属物理页；"
          "无锚点物理页 0。" % (len(registry), len(all_frs), len(fp_used),
                              len(fp_registry), len(extra), len(PHYS)))


if __name__ == "__main__":
    main()