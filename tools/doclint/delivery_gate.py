#!/usr/bin/env python3
"""Validate the three current review deliverables without legacy assumptions."""
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DOCS = REPO / "docs"
EXPECTED = {
    # GB/T 8567 补齐件（2026-12-05 用户令「按照规范来」后建立；结构要件与 standards_audit 同源）
    "文档索引/文档集符合性矩阵-v1.md": ["## 1. GB/T 8567-2006 文档集落位", "## 2. 治理规则"],
    "方案文档/测试计划-v1.md": ["## 1. 测试范围", "## 2. 测试策略", "## 5. 准入准出"],
    "方案文档/配置管理计划-v1.md": ["## 1. 配置标识", "## 2. 配置控制", "## 3. 配置记录与审计"],
    "方案文档/质量保证计划-v1.md": ["## 1. 质量活动与检查点", "## 2. 度量", "## 3. 纠正措施"],
    "方案文档/详细设计说明-v1.md": ["## 1. 软件结构细化", "## 3. 模块设计细化", "## 4. 界面设计说明"],
    "方案文档/数据库设计说明-v1.md": ["## 1. 概念设计", "## 2. 逻辑设计规则", "## 3. 物理设计"],
    "交付成果/用户手册-v1.md": ["## 1. 读者分册", "## 2. 通用操作约定", "## 3. 功能操作章"],
    "需求文档/需求文档-v1.md": ["## 1. 项目背景与目标", "## 5. 功能需求", "## 7. 非功能需求", "## 9. 验收标准", "## 10. 待确认问题"],
    "方案文档/解决方案-v1.md": ["## 1. 需求拆解与方案响应", "## 3. 总体设计", "## 4. 关键流程与边界", "## 5. 关键技术决策与取舍"],
    "方案文档/实施计划-v1.md": ["## 2. 阶段与里程碑", "## 3. 最小可交付任务拆解", "## 4. 时间安排与责任分工", "## 7. 风险应对"],
    # 2026-12-07 治理资产登记（AGENTS 阶段 6 第 6 条阶段总结＋规划治理件＋事实卡）：
    # 非 GB/T 8567 必须件，同受「存在且结构不断裂」门禁管辖——缺段即 FAIL。
    "数据资料/产品设计事实卡-门户导航信息架构-v1.md": ["## 1. 用户批评的可复现事实",
        "## 2. 业界参考", "## 3. 与本项目现状的对照"],
    "交付成果/阶段总结-2026-12-07.md": ["## 1. 本阶段做了什么", "## 2. 踩过的坑",
        "## 3. 可复用做法", "## 4. 环境与工具事实", "## 5. 待确认项与下一步第一动作"],
    "数据资料/文档尺寸待拆清单-v1.md": ["## 处置原则"],
    # ===== AGENTS 硬规则 22 拆分分册登记（2026-12-07；母文件保留标题行＋指针） =====
    "需求文档/功能需求明细-v1.md": ["## 5. 功能需求"],
    "需求文档/隐含需求与规则-v1.md": ["## 6. 隐含需求"],
    "需求文档/非功能需求-v1.md": ["## 7. 非功能需求"],
    "需求文档/约束与依赖-v1.md": ["## 8. 约束与依赖"],
    "需求文档/待确认问题登记-v1.md": ["## 10. 待确认问题"],
    "需求文档/追溯矩阵明细-v1.md": ["## 11. 追溯矩阵"],
    "需求文档/术语表-v1.md": ["## 12. 术语表"],
    "方案文档/需求响应明细-v1.md": ["## 1. 需求拆解与方案响应"],
    "方案文档/限界上下文映射-v1.md": ["### 3.3.1 限界上下文映射"],
    "方案文档/核心模块设计-v1.md": ["### 3.3 核心模块"],
    "方案文档/前端信息架构-v1.md": ["### 3.5 前端信息架构"],
    "方案文档/技术决策记录-v1.md": ["## 5. 关键技术决策与取舍"],
    "方案文档/数据与接口约束-v1.md": ["### 6.1 核心实体及不变量"],
    "方案文档/方案自查-v1.md": ["## 9. 方案自查"],
    "方案文档/变更事件记录-v1.md": ["## 10. 变更记录"],
    "方案文档/执行状态登记-v1.md": ["### 当前执行状态"],
    "方案文档/阶段一任务细项-v1.md": ["### 3.2 阶段 1"],
    "方案文档/阶段三任务细项-v1.md": ["### 3.4 阶段 3"],
    "方案文档/全量任务拆解-v1.md": ["### 3.6 P 级"],
    "方案文档/依赖与决策点-v1.md": ["## 6. 依赖与最迟决策点"],
    "方案文档/实施变更事件记录-v1.md": ["## 9. 变更记录"],
    "交付成果/阶段总结-研发切片分册-v1.md": ["## 7. AUTH-03", "## 11. 规则 22 补漏批"],
    "交付成果/阶段总结-持久化治理分册-v1.md": ["## 19. Q1-P1", "## 26. QA-04", "## 25. QA-03"],
    "交付成果/阶段总结-研发切片追加-v1.md": ["## 17. QA-01", "## 18. QA-02"],
    "交付成果/阶段总结-质检后段批-v1.md": ["## 27. QA-05", "## 37. QA-14"],
    "交付成果/阶段总结-缺陷横切批-v1.md": ["## 38. QA-15", "## 42. QA-19"],
    "交付成果/阶段总结-安全横切批-v1.md": [],  # 纯指针册（内容已迁至安全收口批/开放收口批）
    "交付成果/阶段总结-安全收口批-v1.md": ["## 46. QA-23", "## 49. QA-26"],
    "交付成果/阶段总结-开放收口批-v1.md": ["## 50. QA-27", "## 52. 研发阶段收口评估"],
    "交付成果/阶段总结-打磨收口批-v1.md": ["## 74. 打磨第二十三轮", "## 81. 打磨第三十轮"],
    "交付成果/阶段总结-持久化扩展批-v1.md": ["## 82. 打磨第三十一轮", "## 89. 打磨第三十八轮"],
    "交付成果/阶段总结-测试域扩展批-v1.md": ["## 90. 打磨第三十九轮", "## 98. 打磨第四十七轮"],
    "交付成果/阶段总结-集成测试治理批-v1.md": ["## 102. 治理批（集成测试真执行"],
    "交付成果/阶段总结-前端认证切片-v1.md": ["## 104. 治理批（前端 AUTH-01 首条垂直切片"],
    "交付成果/阶段总结-前端组合总览切片-v1.md": ["## 107. 功能切片（前端「项目组合总览」页"],
    "交付成果/阶段总结-前端项目管理切片-v1.md": ["## 110. 功能切片（前端「项目管理」页"],
    "交付成果/阶段总结-授权判定项目视图批-v1.md": ["## 113. 治理批（授权判定切项目视图"],
    "交付成果/阶段总结-权限点目录扩域批次-v1.md": ["## 116. 治理批（权限点目录扩域"],
    "交付成果/阶段总结-发布域接口侧接入批次-v1.md": ["## 119. 治理批（发布域接口侧接入"],
    "交付成果/阶段总结-协作域接口侧接入批次-v1.md": ["## 121. 治理批（协作域接口侧接入"],
    "交付成果/阶段总结-知识域接口侧接入批次-v1.md": ["## 124. 治理批（知识域接口侧接入"],
    "交付成果/阶段总结-评审域接口侧接入批次-v1.md": ["## 127. 治理批（评审域接口侧接入"],
    "交付成果/阶段总结-运维域接口侧接入批次-v1.md": ["## 130. 治理批（运维域接口侧接入"],
    "交付成果/阶段总结-用例评审自动化挡板域接口侧接入批次-v1.md": ["## 134. 治理批（用例评审/自动化/挡板域接口侧接入"],
    "交付成果/阶段总结-组合开放集成开放接口域接口侧接入批次-v1.md": ["## 137. 治理批（组合/开放集成/开放API域接口侧接入"],
    "交付成果/阶段总结-项目空间纵切与读裁剪批次-v1.md": ["## 138. 治理批（用例域挂项目空间一级纵切"],
    "交付成果/阶段总结-前端业务页接线批次-v1.md": ["## 146. 治理批（缺陷页前端垂直切片"],
    "交付成果/阶段总结-前端查询页接线批次-v1.md": ["## 155. 治理批（风险计数页前端垂直切片"],
    "交付成果/阶段总结-前端计数页接线批次-v1.md": ["## 163. 治理批（精准测试推荐页前端垂直切片"],
    "交付成果/阶段总结-前端追溯页接线批次-v1.md": ["## 171. 治理批（全局搜索页前端垂直切片"],
    "交付成果/阶段总结-前端详情查询页接线批次-v1.md": ["## 179. 治理批（测试计划进度页前端垂直切片"],
    "交付成果/阶段总结-明细投影扩展批次-v1.md": ["## 188. 治理批（风险明细投影扩展批"],
    "交付成果/阶段总结-增删改查写操作页批次-v1.md": ["## 196. 治理批（用例创建页前端垂直切片"],
    "交付成果/阶段总结-运行态与知识写操作批次-v1.md": ["## 200. 治理批（挡板规则热加载页前端垂直切片"],
    "交付成果/阶段总结-状态迁移与授权写操作批次-v1.md": ["## 208. 治理批（性能报告提交页前端垂直切片"],
    "交付成果/阶段总结-协作域写操作页批次-v1.md": ["## 215. 治理批（迭代工时登记页前端垂直切片"],
    "交付成果/阶段总结-测试域写操作页批次-v1.md": ["## 221. 治理批（自动化执行登记页前端垂直切片"],
    "交付成果/阶段总结-审批决定与用例域批次-v1.md": ["## 227. 治理批（审批决定页＋审批域功能权限判定补齐"],
    "交付成果/阶段总结-用例域写操作页批次-v1.md": ["## 232. 治理批（测试用例删除页前端垂直切片"],
    "交付成果/阶段总结-评审与缺陷域写操作页批次-v1.md": ["## 237. 治理批（评审决定页前端垂直切片"],
    "交付成果/阶段总结-缺陷与计划域写操作页批次-v1.md": ["## 242. 治理批（缺陷证据上传页前端垂直切片"],
    "交付成果/阶段总结-计划域与质量基建批次-v1.md": ["## 246. 治理批（计划关联用例页前端垂直切片"],
    "交付成果/阶段总结-质量基建与混沌域批次-v1.md": ["## 250. 治理批（端点契约审计工具落地"],
    "交付成果/阶段总结-数据工厂域写操作页批次-v1.md": ["## 254. 治理批（数据池条目登记页前端垂直切片"],
    "交付成果/阶段总结-调度域写操作页批次-v1.md": ["## 257. 治理批（调度节点注册页前端垂直切片"],
    "交付成果/阶段总结-调度域收官批次-v1.md": ["## 261. 治理批（调度偏移提交页前端垂直切片"],
    "交付成果/阶段总结-发布域写操作页批次-v1.md": ["拆分指针"],
    "交付成果/阶段总结-发布域写操作页批次二-v1.md": ["拆分指针"],
    "交付成果/阶段总结-发布域验收域批次-v1.md": ["拆分指针"],
    "交付成果/阶段总结-发布域收官与通知域批次-v1.md": ["## 270. 治理批（验收完成页前端垂直切片"],
    "交付成果/阶段总结-切片追加第五批-v1.md": ["## 12. MGMT-02", "## 16. REL-01"],
        # hardcode-exempt: 清单件超限登记表（AGENTS #22 复盘产物），登记只为结构不断裂门禁覆盖
    "方案文档/业务数据挂项目空间一级方案-v1.md": ["## 1. 问题陈述", "## 6. 验收标准"],
    "方案文档/研发阶段重构规划-v1.md": ["## 1. 用户令与边界", "## 3. 切片路线",
        "## 5. 反例设计纪律"],
}


def count(text, pattern):
    return len(set(re.findall(pattern, text, re.M)))


def main():
    errors = []
    actual = {path.relative_to(DOCS).as_posix() for path in DOCS.glob("**/*.md")}
    if actual != set(EXPECTED):
        errors.append(f"docs files mismatch: {sorted(actual)}")
    texts = {}
    for name, headings in EXPECTED.items():
        path = DOCS / name
        if not path.is_file():
            continue
        text = path.read_text(encoding="utf-8")
        texts[name] = text
        for heading in headings:
            if heading not in text:
                errors.append(f"{name}: missing heading {heading}")
        if "评审稿" not in text:
            errors.append(f"{name}: review status missing")
        if re.search(r"\b(?:TODO|TBD)\b", text):
            errors.append(f"{name}: unresolved placeholder found")
        for target in re.findall(r"\[[^]]+\]\(([^)]+\.md)\)", text):
            if "://" in target:
                continue
            if not (path.parent / target).resolve().is_file():
                errors.append(f"{name}: broken link {target}")

    # AGENTS 硬规则 22 拆分后：FR/IR/NFR/Q 全表迁至分册——统计口径改为母文件＋分册合并
    # 规则22⑨：结果集空即 FAIL——docs 扫描为空视为门禁失效而非通过
    if not texts:
        raise SystemExit("DELIVERY_GATE: docs 扫描结果为空（规则22⑨ 非空断言）")
    req = texts.get("需求文档/需求文档-v1.md", "")
    for _child in ("需求文档/功能需求明细-v1.md", "需求文档/待确认问题登记-v1.md",
                   "需求文档/隐含需求与规则-v1.md", "需求文档/非功能需求-v1.md"):
        req += texts.get(_child, "")
    counts = {
        "FR": count(req, r"^\| (FR-M\d{2}) \|"),
        "IR": count(req, r"^\| (IR-\d{2}) "),
        "NFR": count(req, r"^\| (NFR-\d{2}) "),
        "Q": count(req, r"^\| (Q-\d{2}) "),
    }
    expected_counts = {"FR": 30, "IR": 17, "NFR": 11, "Q": 15}
    if counts != expected_counts:
        errors.append(f"requirement counts mismatch: {counts}")

    # 登记表行完整性＋Q 状态词表：FR 行 4 格／IR 行 2 格／NFR 行 3 格／Q 行 4 格且格格非空
    # （半成品行、误并格即失败）；Q 行闭合态必须形如 `**（已确认|已取消|已收敛）（…）**：`
    # ——三种词表＋日期括注，无该前缀＝开放态；其余 `**…**` 起头写法判漂移。
    Q_CLOSED = re.compile(r"^\*\*(?:已确认|已取消|已收敛)（[^）]*）\*\*：\S")
    row_shapes = {"FR": 4, "IR": 2, "NFR": 3, "Q": 4}
    row_patterns = {
        "FR": re.compile(r"^\| FR-M\d{2} \|"),
        "IR": re.compile(r"^\| IR-\d{2} "),
        "NFR": re.compile(r"^\| NFR-\d{2} \|"),
        "Q": re.compile(r"^\| Q-\d{2} \|"),
    }
    for kind, shape in row_shapes.items():
        for line in req.splitlines():
            if not row_patterns[kind].match(line):
                continue
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if len(cells) != shape:
                errors.append(
                    f"需求文档 {kind} 登记行格数异常（{len(cells)}≠{shape}）: {line[:48]}")
            elif not all(cells):
                errors.append(f"需求文档 {kind} 登记行存在空格值: {line[:48]}")
            if kind == "Q" and cells[1].startswith("**") and not Q_CLOSED.match(cells[1]):
                errors.append(f"需求文档 Q 行闭合态写法漂移（词表外）: {line[:48]}")

    # AGENTS 硬规则 22 拆分后：全量任务表迁至分册——统计口径改为母文件＋分册合并
    plan = texts.get("方案文档/实施计划-v1.md", "")
    for _child in ("方案文档/全量任务拆解-v1.md", "方案文档/阶段一任务细项-v1.md",
                   "方案文档/阶段三任务细项-v1.md", "方案文档/执行状态登记-v1.md"):
        plan += texts.get(_child, "")
    task_pattern = r"^\| ((?:BASE|AUTH|CORE|MGMT|QA|PERF|EXEC|MOCK|SEED|DATA|REL|KNOW|OPS|OPT)-\d{2}) \|.*\| P[012] \| [^|]+ \|$"
    tasks = re.findall(task_pattern, plan, re.M)
    if len(tasks) != 43 or len(set(tasks)) != 43:
        errors.append(f"task count/uniqueness mismatch: total={len(tasks)} unique={len(set(tasks))}")
    for milestone in range(6):
        if f"M{milestone}" not in plan:
            errors.append(f"plan: milestone M{milestone} missing")

    # 交叉引用完整性：解决方案/实施计划引用的 FR/IR/NFR/Q/任务编号必须登记
    # （FR/IR/NFR/Q 登记于需求文档表，任务登记于计划任务表）。撤销/移除记录行
    # （含「撤销」「移除」）中出现的任务编号为自描述豁免项（如 BASE-05），
    # 不硬编码豁免名单。登记表与引用均动态解析，文档增删自动跟随。
    registries = {
        "FR": set(re.findall(r"^\| (FR-M\d{2}) \|", req, re.M)),
        "IR": set(re.findall(r"^\| (IR-\d{2}) ", req, re.M)),
        "NFR": set(re.findall(r"^\| (NFR-\d{2}) ", req, re.M)),
        "Q": set(re.findall(r"^\| (Q-\d{2}) ", req, re.M)),
        "TASK": set(tasks),
    }
    task_token = re.compile(
        r"\b(?:BASE|AUTH|CORE|MGMT|QA|PERF|EXEC|MOCK|SEED|DATA|REL|KNOW|OPS|OPT)-\d{2}\b")
    revoked = set()
    for name in ("解决方案-v1.md", "实施计划-v1.md"):
        for line in texts.get(name, "").splitlines():
            if "撤销" in line or "移除" in line:
                revoked |= set(task_token.findall(line))
    ref_patterns = {
        "FR": re.compile(r"\bFR-M\d{2}\b"),
        "IR": re.compile(r"\bIR-\d{2}\b"),
        "NFR": re.compile(r"\bNFR-\d{2}\b"),
        "Q": re.compile(r"\bQ-\d{2}\b"),
        "TASK": task_token,
    }
    dangling = []
    for name in ("解决方案-v1.md", "实施计划-v1.md"):
        text = texts.get(name, "")
        for kind, pattern in ref_patterns.items():
            for rid in sorted(set(pattern.findall(text))):
                if rid not in registries[kind] and not (kind == "TASK" and rid in revoked):
                    dangling.append(f"{name}: {kind} 悬空引用 {rid}")
    # 文档边界守卫（2026-12-05 文档体系重构 M8）：解法不得持页面级布局数值/模板细则——
    # 那些属设计层（page-layout-spec / design-style），出现即判混杂回潮。
    PAGE_MARKERS = ("220px", "64px", "T1 列表查询", "T2 详情＋页签", "T3 流程状态推进",
                    "T4 多来源聚合", "抽屉式导航", "图标栏", "统计卡", "筛选区")
    sol_text = texts.get("解决方案-v1.md", "")
    for mk in PAGE_MARKERS:
        if mk in sol_text:
            errors.append("解决方案-v1.md: 持页面级细则「%s」（应驻 page-layout-spec，解法只留指针）" % mk)
    errors.extend(dangling)

    if errors:
        print("DELIVERY_GATE: FAIL")
        for error in errors:
            print("- " + error)
        return 1
    print(
        "DELIVERY_GATE: PASS "
        f"docs={len(texts)} FR={counts['FR']} IR={counts['IR']} "
        f"NFR={counts['NFR']} Q={counts['Q']} tasks={len(tasks)} "
        f"milestones=6 xref={len(dangling)}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
