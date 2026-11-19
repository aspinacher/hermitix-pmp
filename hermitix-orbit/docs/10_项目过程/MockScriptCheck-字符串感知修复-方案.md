# 修复方案：MockScriptCheck 括号/字符串扫描须跳过字符串字面量

> 发现：verify-mock-ide e2e「保存未落库为脚本版」排查（2026-11-20 凌晨，capture 实证）。
> 流程：本方案落盘 → 用户评审 → 实施 → 验证 → 提交推送。

## 一、根因（capture 实证）

保存 mock 脚本时 `MockRuleHandler` 调 `MockScriptCheck.check(scriptBody)`，
其中 `checkBrackets` **逐字符计数括号，不跳过字符串字面量**——挡板脚本返回 JSON 时
`response.body('{"from":"..."}')` 的 `{}` 被计入配平 → 花括号计数变负 →
**1001 括号配平失败，拒保存**。

**影响面**：几乎所有返回 JSON 的挡板脚本（mock 服务的主场景）——这不是测试问题，是**功能性 bug**。
（PUT 实证：`[PUT] 200 {"code":1001,"message":"脚本不合规（MOCK.SYNTAX.BRACKET_UNBALANCED）：括号配平失败（首次失衡在第 4 行）"}`）

## 二、修复设计

`checkBrackets` 与 `checkStrings` **共享一个字符串感知的逐字符扫描器**：

- 遍历字符时维护状态：`inSingle`（'…'）/ `inDouble`（"…"）/ `escaped`（反斜杠转义）；
- 引号内的一切字符**不计入括号计数**、不参与引号配平判断；
- `//` 注释内同理不计（`stripComment` 已按行处理行注释，但行内 `//`（如 URL）也要防）；
- 扫描器产出两个结果：括号配平状态 + 引号未闭合位置——两条规则各取所需，避免两套逻辑漂移。

**边界**：Groovy 三引号字符串（`'''`/`"""`）暂不处理（挡板脚本现状未用；登记为已知限制）。

## 三、验证

1. `MockScriptCheckTest`（如无则建）补四例：引号内 JSON 花括号（应过）/ 引号未闭合（应报）/ 转义引号（应过）/ 真失衡（应报）；
2. verify-mock-ide e2e 全绿（保存落库为脚本版 scriptMode=1）；
3. mock 域相关 Java 测试不倒退；全量 Java 测试不倒退。

## 四、风险与回滚

- 改动仅 `MockScriptCheck` 两个私有方法（＋可能的共享扫描器）；单 commit revert 即回滚。
- 检查放宽方向（跳过字符串）不会误放真失衡脚本——引号外的括号计数语义不变。
