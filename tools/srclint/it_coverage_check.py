# -*- coding: utf-8 -*-
"""it_coverage_check.py —— 集成测试执行守恒门禁（禁「IT 全 PASS」假绿）。

背景（2026-12-08 治理批实测）：
本仓曾长期宣称「mvnw verify（含 IT）PASS」，但真实执行只跑了 2 个 *IT——
surefire 默认 includes 含 `Test*.java`，把类名以 Test 开头的两个 IT 误纳为单元测试，
其余 29 个 *IT 从未进入任何执行（无 failsafe 绑定）。IT 源码存在 ≠ IT 被执行，
断言口径必须落到「机器可核的执行证据」。

本门禁判定三条（任一不满足即 FAIL）：
  1. 守恒：*IT.java 源文件数 == failsafe 报告中的 IT 测试类数（一一对应，禁漏跑/禁多报）；
  2. 非空：IT 源文件数 > 0（无 IT 时判门禁失效而非通过——规则22⑨ 非空断言）；
  3. 正身：每个 IT 源文件在 failsafe 报告中恰有 1 份报告，且该报告 tests > 0
     （禁「0 用例报告」冒充已执行）。

用法：python tools/srclint/it_coverage_check.py [--report-root <目录>]
默认报告根＝hermitix-orbit/hermitix-app/target/failsafe-reports（cwd 无关，
仓库根由本文件位置推导）。退出码 0＝PASS，非 0＝FAIL。

用法说明：本门禁只在后端构建成功之后运行（报告由 failsafe 生成）；
它不替代构建本身，只核对「宣称执行的 IT」与「实际执行证据」是否一一对应。
"""

import argparse
import os
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))

DEFAULT_SOURCE_ROOT = os.path.join(REPO, "hermitix-orbit")
DEFAULT_REPORT_ROOT = os.path.join(
    REPO, "hermitix-orbit", "hermitix-app", "target", "failsafe-reports")

REPORT_NAME = re.compile(r"^TEST-(?P<fqcn>.+)\.xml$")


def collect_sources(source_root):
    """*IT.java 源文件 → {完全限定类名: 相对路径}（按 package 声明＋文件名推导）。"""
    found = {}
    for dirpath, dirnames, filenames in os.walk(source_root):
        dirnames[:] = [d for d in dirnames if d not in ("target", "node_modules", ".git")]
        for name in filenames:
            if not name.endswith("IT.java"):
                continue
            path = os.path.join(dirpath, name)
            package = ""
            try:
                with open(path, encoding="utf-8", errors="replace") as handle:
                    for line in handle:
                        match = re.match(r"^\s*package\s+([\w.]+)\s*;", line)
                        if match:
                            package = match.group(1)
                            break
            except OSError:
                continue
            simple = name[:-len(".java")]
            fqcn = package + "." + simple if package else simple
            found[fqcn] = os.path.relpath(path, REPO).replace(os.sep, "/")
    return found


def collect_reports(report_root):
    """failsafe 报告 → {完全限定类名: (报告路径, tests 数)}。"""
    found = {}
    if not os.path.isdir(report_root):
        return found
    for name in sorted(os.listdir(report_root)):
        match = REPORT_NAME.match(name)
        if not match:
            continue
        path = os.path.join(report_root, name)
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError):
            continue
        tests = 0
        for suite in root.iter("testsuite"):
            try:
                tests += int(suite.get("tests", "0"))
            except ValueError:
                pass
        found[match.group("fqcn")] = (path, tests)
    return found


def main():
    parser = argparse.ArgumentParser(description="集成测试执行守恒门禁")
    parser.add_argument("--source-root", default=DEFAULT_SOURCE_ROOT)
    parser.add_argument("--report-root", default=DEFAULT_REPORT_ROOT)
    args = parser.parse_args()

    sources = collect_sources(args.source_root)
    reports = collect_reports(args.report_root)

    violations = []

    # 判定 2：非空断言——没有 IT 源文件即门禁失效（禁静默 PASS）
    if not sources:
        violations.append("未发现任何 *IT.java 源文件（非空断言失败——门禁失效而非通过）")

    # 判定 1：守恒——源集合与报告集合必须一一对应
    missing = sorted(set(sources) - set(reports))
    extra = sorted(set(reports) - set(sources))
    if missing:
        violations.append("以下 IT 源文件无执行报告（疑似从未执行）：%s"
                          % "、".join(missing))
    if extra:
        violations.append("以下 failsafe 报告无对应 IT 源文件（疑似过期报告或误纳）：%s"
                          % "、".join(extra))

    # 判定 3：正身——每份报告必须真的跑了用例（tests > 0）
    empty = sorted(fqcn for fqcn, (_path, tests) in reports.items() if tests <= 0)
    if empty:
        violations.append("以下 IT 报告用例数为 0（禁空报告冒充已执行）：%s"
                          % "、".join(empty))

    print("IT_COVERAGE_CHECK: IT 源文件=%d，执行报告=%d，报告用例总数=%d"
          % (len(sources), len(reports),
             sum(tests for _path, tests in reports.values())))
    if violations:
        print("IT_COVERAGE_CHECK: FAIL（%d 项）" % len(violations))
        for item in violations:
            print("  - %s" % item)
        print("处置：确认后端构建已绑定 failsafe（*IT 单一执行归属），"
              "并在本轮构建产出报告后重跑本门禁")
        return 1
    print("IT_COVERAGE_CHECK: PASS（%d 个 *IT 全部执行且用例数>0，源与报告一一对应）"
          % len(sources))
    return 0


if __name__ == "__main__":
    sys.exit(main())
