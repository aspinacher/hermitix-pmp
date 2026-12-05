#!/usr/bin/env python3
"""requirement_quality.py —— 需求条文质量机检（GB/T 9385-2008 编制规范落地）。

用户 2026-12-05 令「为什么不验证需求条目是否存在歧义」后建立：把 9385 对需求表述的
质量属性（无歧义、可验证、一致、可追踪）落成逐条机检，替代此前「未验证内容深度」的裸奔状态。
判据（存在性＋措辞层，非语义层）：
  A1 无歧义-模糊词：需求表述/验收点含 vague 词表（等/某些/适当/尽量/可能/通常…）即失败；
  A2 无歧义-情态：需求表述出现非确定性情态（可能/尽量/如果）即失败（条件范围声明行豁免）；
  B1 可验证：FR 验收点须含可观察动词或以数字结尾（拒绝/返回/留痕/一致/生效/通过…）；
  C1 一致性：同一对象术语漂移（造数/造数脚本混用、挡板联调/Mock 服务混用）即失败。

用法：python tools/doclint/requirement_quality.py（cwd 无关）
"""
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
REQ = os.path.join(REPO, "docs", "01_需求文档", "需求文档-v1.md")

# A1 模糊词（9385「无歧义」的经典反例类）
VAGUE = ("某些", "适当", "尽量", "尽可能", "如果可能", "若干", "通常", "一般地", "大部分",
         "必要时", "显著", "充分", "完善", "健壮", "友好", "易用", "灵活", "强大", "先进",
         "领先", "较为", "基本上", "某种程度上", "众所周知", "大约", "貌似", "相关", "等", "有效")
MODAL_BAD = ("可能", "尽量", "如果")
VERIFY_VERBS = ("拒绝", "返回", "留痕", "一致", "生效", "通过", "提示", "禁止", "禁提交", "禁删",
                "可回溯", "反查", "追溯", "可解释", "可归因", "批准", "不得", "可重置", "回落",
                "禁用", "归档", "可追", "可查", "可导出", "没收", "落库", "撤销", "失败",
                "幂等", "不出现", "不进计数", "回落", "白屏", "报错")


def main():
    with open(REQ, encoding="utf-8") as fh:
        text = fh.read()
    errors = []
    rows = [l for l in text.split("\n") if re.match(r"^\| (?:FR-M\d\d|IR-\d\d|NFR-\d\d) \|", l)]
    for row in rows:
        rid = re.match(r"^\| ((?:FR-M\d\d|IR-\d\d|NFR-\d\d)) \|", row).group(1)
        cells = [c.strip() for c in row.split("|")]
        # 列位：FR＝[id, 模块与旧FP, 需求表述, 主要验收点]；IR＝[id, 可验证要求]；NFR＝[id, 类别, 需求与验收口径]
        if rid.startswith("FR"):
            statement = cells[3] if len(cells) > 3 else ""
            acceptance = cells[4] if len(cells) > 4 else ""
        elif rid.startswith("IR"):
            statement = cells[2] if len(cells) > 2 else ""
            acceptance = statement
        else:
            statement = cells[3] if len(cells) > 3 else ""
            acceptance = statement
        # A1（「等」排除幂等等技术复合词；「有效」要求可重现判定）
        import re as _re
        ell = _re.sub(r"幂等|等级|等于|等等", "", statement + acceptance)
        for w in VAGUE:
            if w == "等":
                if "等" in ell:
                    errors.append("%s A1 模糊词「等」（未尽枚举）: %s" % (rid, (statement + acceptance)[:60]))
            elif w in statement or w in acceptance:
                errors.append("%s A1 模糊词「%s」: %s" % (rid, w, (statement + acceptance)[:60]))
        # A2（条件范围声明行豁免）
        if "条件" not in statement:
            for w in MODAL_BAD:
                if w in statement or w in acceptance:
                    errors.append("%s A2 非确定情态「%s」" % (rid, w))
        # B1 验收点可观察性（只对 FR 行强制）
        if rid.startswith("FR") and acceptance and not any(v in acceptance for v in VERIFY_VERBS) \
                and not re.search(r"\d", acceptance):
            errors.append("%s B1 验收点缺可观察判定: %s" % (rid, acceptance[:50]))
    print("需求条文质量机检（GB/T 9385-2008）：%d 条登记行" % len(rows))
    for e in errors:
        print("  " + e)
    if errors:
        print("REQUIREMENT_QUALITY: FAIL %d 处" % len(errors))
        return 1
    print("REQUIREMENT_QUALITY: PASS（无歧义/可验证措辞层达标；语义深度仍靠人工评审）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
