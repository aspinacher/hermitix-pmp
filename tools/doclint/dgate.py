#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""R17 D-gate: D1 断链 / D2 目录分级命名 / D3 中文文件名 / D4 版本后缀 / D5 卫星规制重现 / D6 旧路径禁引 / D8 旧编号裸前缀未登记

Usage: python tools/doclint/dgate.py
（路径无关：仓库根由本文件位置推导，`Path(__file__).resolve().parents[2]`，可从任意 cwd 执行）
"""
import os, re, sys
from pathlib import Path

# 仓库根 = tools/doclint/dgate.py -> tools/doclint -> tools -> <repo>
REPO_ROOT = Path(__file__).resolve().parents[2]
DOCS = REPO_ROOT / 'docs'
EXTRA = ['README.md', 'WORKSPACE.md']
HANDOFFS = 'handoffs'
# product/design-docs 现行设计文档（design-index／layering-persona 等 6 份）：同为现行规格载体，
# 纳入 D1/D1b 引用存在性检查（此前盲区：docs/handoffs 外的既有引用指向方无断链机检）。
PRODUCT = REPO_ROOT / 'product/design-docs'
# 归档入口说明件：纳入 D1/D1b 检查范围（其 .md 引用一律按出处型叙述豁免存在性——
# 入口的指针职责是「说明归档原因与恢复方式」，不承担现行规格指针，且归档区禁改禁增，
# 引用的已删旧档（如 docs/重构过程档案-v2.md，随 e1390e4 基线重建移除）不可通过改文件消除）
ARCHIVE_ENTRIES = ('_doc-archive-2026-11-25/README.md', '_doc-archive-2026-11-27/README.md')
# 非仓库内引用的目录前缀：文档把它当「过程档案出处」引用（文件名指称），不做存在性校验。
# .task-memory 是 git 忽略的机器本地目录，CI 上根本不存在；若纳入校验，CI 必然全量误报断链。
NON_REPO_REF_PREFIXES = ('.task-memory/',)
# handoffs 层纳入 D1 后的示意/命令文本豁免（docs 层本无这些形态，行为不变）：
#   空格＝命令文本（`git checkout -- docs/x.md`）、省略号＝路径示意（`docs/03_领域设计/…x.md`）、
#   xxx＝占位段（`xxx/design-index.md`）。
#   PROV_CTX_WORDS＝上下文示例词，防「反例文件名」误报（反向测试实录中造的不存在文件）。
PROV_CTX_WORDS = ('示例', '示意', '占位', '反例', '反向测试', '假想', '虚构', '假设', '假阳性', '样例', 'demo')
FIVE = ['技术栈版本串', 'JDK25', '五连', 'Flyway 单史', 'Maven']
# 旧编号裸前缀：mNN（m01~m09/m1~m9/m10~m15）单独指称才判；后随数字/字母/连字符/下划线/反引号
# 均不放行误判——现行原型页码形态为 mNN-KK-slug（如 m01-19），其中的 mNN 是页码不是旧裸前缀。
BARE_PAT = re.compile(r'(?<![A-Za-z0-9_`])m(?:[01][0-9]|[1-9]|1[0-5])(?![0-9A-Za-z_`-])')


def repo_rel(p):
    """绝对路径 -> 仓库根相对、POSIX 分隔符的字符串（判定式与打印口径统一）。"""
    return Path(p).relative_to(REPO_ROOT).as_posix()


def exists_in_repo(rel_path):
    """按仓库根解析相对路径并判断是否存在；绝对路径按原样判断。"""
    p = Path(rel_path)
    return (p if p.is_absolute() else REPO_ROOT / p).exists()


def resolve_ref(base_dir, tok):
    """引用解析：base-relative 优先，失败回退仓库根解析（docs/ 内引用 handoffs/、product/ 等
    仓库其他目录时的正确基准；两段都失败才判断链）。"""
    cand = os.path.normpath(os.path.join(base_dir, tok))
    if exists_in_repo(cand):
        return cand
    return os.path.normpath(os.path.join(REPO_ROOT, tok))


def is_prov(tok):
    """出处型引用（非仓库内路径 / 同目录文件名指称 / glob 片段 / 示意与命令文本）：不校验存在性。"""
    if any(tok.startswith(pre) for pre in NON_REPO_REF_PREFIXES):
        return True
    if '/' not in tok or '{' in tok or '*' in tok:
        return True
    # 示意与命令文本：含空格（命令）、省略号（路径缩写）、xxx 占位段——均非真实可解析路径
    if ' ' in tok or '…' in tok or '...' in tok or 'xxx' in tok:
        return True
    return False


def iter_md():
    for dp, dn, fn in os.walk(DOCS):
        if '_doc-archive' in dp: continue
        for f in fn:
            if f.endswith('.md'): yield repo_rel(os.path.join(dp, f))
    for e in EXTRA:
        if (REPO_ROOT / e).exists(): yield e
    # 归档入口说明件（见 ARCHIVE_ENTRIES 注释：D1 覆盖、引用按出处型豁免）
    for e in ARCHIVE_ENTRIES:
        if (REPO_ROOT / e).exists(): yield e
    # product/design-docs 设计文档（D1/D1b 覆盖；D2-D8 为 docs/handoffs 专属规则不适用本层）
    if PRODUCT.is_dir():
        for f in sorted(PRODUCT.glob('*.md')):
            yield repo_rel(f)
    # handoffs 层：D1 引用存在性机检（编号机检由 handoff_numbering.py 负责，D2-D8 为 docs 专属不适用）
    for f in sorted((REPO_ROOT / HANDOFFS).glob('*.md')):
        yield repo_rel(f)


def main():
    files = list(iter_md())
    broken, prov, linkrefs = [], 0, 0
    d2, d3, d4, d5, d6, d8, d9 = [], [], [], [], [], [], []
    # 2026-12-05 按 AGENTS.md 横切硬规则 #10：文档目录名一律中文四字
    # （docs/需求文档/、docs/方案文档/、docs/文档索引/、docs/交付成果/），用户宪法优先于仓库旧命名约定
    book_re = re.compile(r'^[\u4e00-\u9fa5]{4}$')
    grp_re = re.compile(r'^\d{2}_(F\d_)?[\u4e00-\u9fa5]{2,8}$')
    dom_re = re.compile(r'^M\d{2}_[\u4e00-\u9fa5]{2,8}$')
    for f in files:
        # D1: backtick .md tokens
        try: t = (REPO_ROOT / f).read_text(encoding='utf-8')
        except Exception: broken.append((f, 'UNREADABLE')); continue
        for m in re.finditer(r'`([^`\n]+\.md)`', t):
            tok = m.group(1).strip()
            linkrefs += 1
            # PROV whitelist: 非仓库内目录前缀、裸文件名（同名或件名指称）、glob 片段、示意/命令文本
            if is_prov(tok):
                prov += 1; continue
            # 归档入口说明件：.md 引用为归档内溯源叙述（含已删旧档指针），按出处型豁免
            if f in ARCHIVE_ENTRIES:
                prov += 1; continue
            # 上下文示例词豁免（行级）：反向测试实录/手法备忘中引用的不存在文件（反例文件名）。
            # 行级而非前后 80 字符窗口：窗口会把后行示例词提前用于本 token（误豁免），
            # 也会被远处标题里的宽词命中；行级=只判 token 所在句。
            ls = t.rfind('\n', 0, m.start()) + 1
            le = t.find('\n', m.end())
            line = t[ls:(len(t) if le == -1 else le)]
            if any(w in line for w in PROV_CTX_WORDS):
                prov += 1; continue
            base = os.path.dirname(f)
            cand = resolve_ref(base, tok)
            if not exists_in_repo(cand):
                broken.append((f, tok))
        # D1b: markdown links [text](target.md)（fix-links 转换产物；与反引号指称并存期双形态计数）
        base = os.path.dirname(f)
        for m in re.finditer(r'\[([^\]\n]*)\]\(([^)\s]+\.md)\)', t):
            tok = m.group(2).strip()
            linkrefs += 1
            if is_prov(tok):
                prov += 1; continue
            # 归档入口说明件：.md 链接为归档内溯源叙述（含已删旧档指针），按出处型豁免
            if f in ARCHIVE_ENTRIES:
                prov += 1; continue
            ls = t.rfind('\n', 0, m.start()) + 1
            le = t.find('\n', m.end())
            line = t[ls:(len(t) if le == -1 else le)]
            if any(w in line for w in PROV_CTX_WORDS):
                prov += 1; continue
            cand = resolve_ref(base, tok)
            if not exists_in_repo(cand):
                broken.append((f, tok))
        # D9: 设计文档头职责声明（product/design-docs 现行规格件；README＝矩阵本身、
        # design-index＝生成物、requirements-summary＝史料，三者豁免）
        if f.startswith('product/design-docs/') and os.path.basename(f) not in (
                'README.md', 'design-index.md', 'requirements-summary.md'):
            if '职责矩阵见' not in t:
                d9.append((f, '缺头职责声明（应指 product/design-docs/README.md 职责矩阵）'))
        # D5 satellite regulation re-statement (keywords present AND no citation marker)
        if re.match(r'^docs/(?!02_)', f) and re.search(r'压测-|挡板-|造数-', os.path.basename(f)):
            hits = [k for k in FIVE if k in t]
            cited = re.search(r'只引用不照抄|照引|引用纪律|归 orbit|引 0[245] 册|引用段|不复制|对应物|挂点', t)
            if hits and not cited:
                d5.append((f, hits))
        # D6 old path as spec（docs 专属：handoffs 引用旧路径属合法「存档/禁引」叙述）
        if f.startswith('docs/'):
            for m in re.finditer(r'_doc-archive-2026-11-25/', t):
                seg = t[max(0, m.start()-80):m.start()+120]
                if not re.search(r'只读|归档|迁入|不作规格|不引为规格|禁止|禁引|不作依据|旧路径|已推翻|存档', seg):
                    d6.append((f, '_doc-archive as spec?'))
        # D8 old-numbering bare prefix (no-underscore prose type) without registration
        rel = f
        # README/WORKSPACE/handoffs/product 层不受 docs 专属 D8 规则约束
        # （product 层 mNN 为 manifest 页码代号，小写无下划线，与 docs 旧编号命名不同构，属误报源）
        if rel in EXTRA or rel in ARCHIVE_ENTRIES or rel.startswith(('handoffs/', 'product/design-docs/')): continue
        registered = ('编号映射' in t
                       or ('80_施工溯源' in rel) or ('00_索引导读' in rel and '命名' in os.path.basename(f)))
        r3ctx = re.search(r'R3\s*(快照|期|期两位|历史)|施工期口径|旧前缀|旧两位', t)
        if not registered and not r3ctx:
            for m in BARE_PAT.finditer(t):
                seg = t[max(0, m.start()-12):m.end()+12].replace('\n', ' ')
                d8.append((f, m.group(0), seg.strip()))
    for dp, dn, fn in os.walk(DOCS):
        if '_doc-archive' in dp: continue
        rel = os.path.relpath(dp, DOCS)
        parts = rel.split(os.sep)
        if len(parts) == 1 and parts[0] != '.':
            if not book_re.match(parts[0]): d2.append((dp, 'BOOK'))
        elif len(parts) == 2:
            if not grp_re.match(parts[1]): d2.append((dp, 'GROUP'))
        elif len(parts) == 3:
            if not (dom_re.match(parts[2]) or grp_re.match(parts[2])):
                d2.append((dp, 'DOMAIN'))
    for f in files:
        b = os.path.basename(f)
        if not f.startswith('docs/'): continue  # D3/D4 为 docs 专属；handoffs 命名由 numbering 机检管辖
        if b == 'README.md': continue
        stem = re.sub(r'-v\d+$', '', b[:-3])
        # 2026-12-07 AGENTS阀阶段 6 第 6 条：阶段总结用日期型命名，用户宪法优先于旧 -vN 后缀纪律
        is_dated = re.fullmatch(r'[\u4e00-\u9fa5]+-\d{4}-\d{2}-\d{2}', b[:-3]) is not None
        if not is_dated and re.search(r'[A-Za-z0-9_]', stem): d3.append((f, 'non-chinese stem'))
        if (not re.search(r'-v\d+$', b[:-3]) and b[:-3] not in ('域册总览', '横切域挂点清单', '横切命名裁诀') and not is_dated):
            d4.append((f, 'no version suffix'))
    n_docs = sum(1 for f in files if f.startswith('docs/'))
    n_hand = sum(1 for f in files if f.startswith('handoffs/'))
    print('D1 files=%d (docs=%d handoffs=%d extra=%d) linkrefs=%d broken=%d prov=%d'
          % (len(files), n_docs, n_hand, len(files) - n_docs - n_hand, linkrefs, len(broken), prov))
    for f, tok in broken: print('  BROKEN', f, '->', tok)
    print('D2 violations=%d' % len(d2)); [print('  D2', x) for x in d2]
    print('D3 violations=%d' % len(d3)); [print('  D3', x) for x in d3]
    print('D4 no-suffix=%d %s' % (len(d4), [os.path.basename(x[0]) for x in d4]))
    print('D5 violations=%d' % len(d5)); [print('  D5', x) for x in d5]
    print('D6 suspects=%d' % len(d6)); [print('  D6', x) for x in d6]
    print('D8 bare-prefix=%d' % len(d8)); [print('  D8', x) for x in d8[:40]]
    print('D9 design-head=%d' % len(d9)); [print('  D9', x) for x in d9]
    ok = not broken and not d2 and not d3 and not d5 and not d6 and not d8 and not d9
    print('GATE:', 'PASS' if ok else 'FAIL')
    sys.exit(0 if ok else 1)

if __name__ == '__main__':
    main()
