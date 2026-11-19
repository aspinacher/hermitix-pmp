package com.bb_docs.hermitix.orbit.mock;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 挡板脚本的静态检查（{@link MockScriptCheck}）：纯函数，不起库。
 *
 * <p>钉住四件事：① 每条规则<b>命中 / 不命中</b>各自的行为；
 * ② <b>行号要对</b>（此前是整段 {@code contains} 嗅探，没有行号）；
 * ③ <b>注释不算</b>（注释里写 {@code def execute} 不算有定义——此前能蒙混过关）；
 * ④ 规则集<b>可外置覆盖</b>，且残缺的一条规则不该让整份规则集失效。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class MockScriptCheckTests {

    /** 一份合规脚本（当基准用）。 */
    private static final String GOOD =
            "void execute(request, response) {\n"
            + "  response.status(200).body('ok')\n"
            + "}\n";

    private static List<MockScriptCheck.Rule> rules() {
        return MockScriptCheck.parseRules(MockScriptCheck.DEFAULT_RULES);
    }

    /** 查第一条给定规则码的违规（没有则 null）。 */
    private static MockScriptCheck.Violation find(List<MockScriptCheck.Violation> violations, String code) {
        return violations.stream()
                .filter(v -> v.code.equals(code))
                .findFirst()
                .orElse(null);
    }

    /** 引号里的 JSON 花括号不计入配平（S-274 批修复：括号检查不跳过字符串字面量的功能 bug）。 */
    @Test
    void jsonBracesInsideStringDoNotBreakBalance() {
        String script = "void execute(request, response) {\n"
            + "  response.status(201).body('{\"from\":\"ide\"}')\n"
            + "}\n";
        List<MockScriptCheck.Violation> found = MockScriptCheck.check(script, "groovy", rules());
        assertNull(find(found, "MOCK.SYNTAX.BRACKET_UNBALANCED"),
                "字符串字面量里的 JSON 花括号不该被判失衡：" + found);
    }

    @Test
    void trulyUnbalancedBracketsStillReported() {
        String script = "void execute(request, response) {\n  response.status(200)" + "\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.SYNTAX.BRACKET_UNBALANCED");
        assertNotNull(hit, "真失衡要照报");
    }

    @Test
    void escapedQuoteInsideStringDoesNotBreakStrings() {
        String script = "void execute(request, response) {\n"
            + "  response.body('it\\'s ok')\n"
            + "}\n";
        assertNull(find(MockScriptCheck.check(script, "groovy", rules()), "MOCK.SYNTAX.STRING_UNTERMINATED"),
                "转义引号不该被判未闭合");
    }

    @Test
    void unterminatedStringStillReported() {
        String script = "void execute(request, response) {\n  response.body('未闭合\n}" + "\n";
        assertNotNull(find(MockScriptCheck.check(script, "groovy", rules()), "MOCK.SYNTAX.STRING_UNTERMINATED"),
                "字符串未闭合要照报");
    }

    @Test
    void goodScriptHasNoViolation() {
        List<MockScriptCheck.Violation> found = MockScriptCheck.check(GOOD, "groovy", rules());
        assertTrue(found.isEmpty(), "合规脚本不该有违规：" + found);
    }

    @Test
    void detectsMissingExecuteDefinition() {
        String script = "def helper() { 1 }\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.CONTRACT.EXECUTE_MISSING");
        assertNotNull(hit, "缺 execute 定义要报");
        assertTrue(hit.blocking(), "契约缺失是 ERROR");
    }

    @Test
    void commentMentioningExecuteDoesNotCount() {
        // 此前是 `contains("def execute")` 的子串嗅探——注释里写一句就能蒙混过关。
        String script = "// def execute(request, response) { }\nvoid other() { }\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.CONTRACT.EXECUTE_MISSING");
        assertNotNull(hit, "注释里的 execute 不算定义");
    }

    @Test
    void executeCallIsNotADefinition() {
        String script = "void other() {\n  execute(request, response)\n}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.CONTRACT.EXECUTE_MISSING");
        assertNotNull(hit, "调用 execute 不算定义");
    }

    @Test
    void detectsInfiniteLoopWithoutExit() {
        String script = "void execute(request, response) {\n"
                + "  while(true) {\n"
                + "    response.status(200).body('x')\n"
                + "  }\n"
                + "}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.RISK.INFINITE_LOOP");
        assertNotNull(hit, "无出口死循环要报");
        assertEquals(2, hit.line, "行号要指到 while 那一行");
    }

    @Test
    void infiniteLoopWithBreakIsAccepted() {
        String script = "void execute(request, response) {\n"
                + "  while(true) {\n"
                + "    if (request.path == '/x') { break }\n"
                + "  }\n"
                + "}\n";
        assertEquals(null, find(MockScriptCheck.check(script, "groovy", rules()),
                "MOCK.RISK.INFINITE_LOOP"), "有 break 就是有出口，不报");
    }

    @Test
    void detectsDangerousProcessCall() {
        String script = "void execute(request, response) {\n"
                + "  System.exit(0)\n"
                + "}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.RISK.PROCESS_CALL");
        assertNotNull(hit, "危险调用要报");
        assertEquals(2, hit.line, "行号要对");
        assertTrue(hit.reason.contains("System.exit"), "消息要点名是哪个调用：" + hit.reason);
    }

    @Test
    void detectsFileWriteCall() {
        String script = "void execute(request, response) {\n"
                + "  def f = new FileWriter('/tmp/x')\n"
                + "}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.RISK.FILE_WRITE");
        assertNotNull(hit, "文件写入要报");
        assertTrue(hit.reason.contains("FileWriter"), "消息要点名：" + hit.reason);
    }

    @Test
    void detectsUnbalancedBrackets() {
        String script = "void execute(request, response) {\n"
                + "  response.status(200)\n"
                + "}\n";
        // 上面的脚本其实是配平的——用一段真失衡的
        String broken = "void execute(request, response) {\n"
                + "  if (x) {\n"
                + "  }\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(broken, "groovy", rules()), "MOCK.SYNTAX.BRACKET_UNBALANCED");
        assertNotNull(hit, "括号不配平要报");
        assertTrue(hit.line > 0, "要给出失衡行号");
    }

    @Test
    void detectsUnterminatedString() {
        String script = "void execute(request, response) {\n"
                + "  response.body('unclosed\n"
                + "}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", rules()), "MOCK.SYNTAX.STRING_UNTERMINATED");
        assertNotNull(hit, "字符串未闭合要报");
        assertEquals(2, hit.line);
    }

    @Test
    void escapedQuoteDoesNotBreakStringCheck() {
        String script = "void execute(request, response) {\n"
                + "  response.body('it\\'s ok')\n"
                + "}\n";
        assertEquals(null, find(MockScriptCheck.check(script, "groovy", rules()),
                "MOCK.SYNTAX.STRING_UNTERMINATED"), "转义引号不该误报");
    }

    @Test
    void rulesCanBeOverriddenByConfig() {
        // 配置把「死循环」降级成 WARN → 不再阻断
        String custom = "MOCK.RISK.INFINITE_LOOP|WARN|groovy|自定义：死循环只提示";
        List<MockScriptCheck.Rule> overridden = MockScriptCheck.parseRules(custom);
        String script = "void execute(request, response) {\n"
                + "  while(true) {\n"
                + "  }\n"
                + "}\n";
        MockScriptCheck.Violation hit = find(
                MockScriptCheck.check(script, "groovy", overridden), "MOCK.RISK.INFINITE_LOOP");
        assertNotNull(hit);
        assertFalse(hit.blocking(), "配置降级成 WARN 后不阻断");
        assertTrue(hit.reason.contains("自定义"), "消息取配置里的：" + hit.reason);
    }

    @Test
    void brokenRuleLineDoesNotBreakWholeSet() {
        // 一条残缺的规则（少一段）不该让整份规则集失效
        List<MockScriptCheck.Rule> parsed = MockScriptCheck.parseRules(
                "MOCK.RISK.INFINITE_LOOP|ERROR|groovy|完整的一条;残缺的一条|MOCK.RISK.FILE_WRITE");
        assertEquals(1, parsed.size(), "残缺的那条要跳过，完整的要留下");
        assertEquals("MOCK.RISK.INFINITE_LOOP", parsed.get(0).code);
    }

    @Test
    void unknownLevelFallsBackToWarn() {
        // 级别写错 → 当 WARN（拦错了比漏拦了更招人烦）
        List<MockScriptCheck.Rule> parsed = MockScriptCheck.parseRules(
                "MOCK.RISK.INFINITE_LOOP|BLOCK|groovy|级别写错了");
        assertEquals(1, parsed.size());
        assertEquals(MockScriptCheck.LEVEL_WARN, parsed.get(0).level);
    }

    @Test
    void unknownRuleCodeIsReportedNotSilentlySkipped() {
        // 规则表是外置的——写错一个码就等于那条规则**永远不生效**，
        // 而用户以为配了。故不能静默跳过，要报一条 WARN。
        List<MockScriptCheck.Rule> parsed = MockScriptCheck.parseRules(
                "MOCK.RISK.TYPO_RULE|ERROR|groovy|拼错了的码");
        List<MockScriptCheck.Violation> found = MockScriptCheck.check(GOOD, "groovy", parsed);
        assertEquals(1, found.size(), "不认识的规则码要报出来");
        assertEquals(MockScriptCheck.LEVEL_WARN, found.get(0).level);
    }

    @Test
    void rulesFallBackToBuiltinsWhenConfigMissing() {
        List<MockScriptCheck.Rule> fallback = MockScriptCheck.rulesOf(key -> null);
        assertFalse(fallback.isEmpty(), "取不到配置要用内置兜底");
        assertEquals(MockScriptCheck.parseRules(MockScriptCheck.DEFAULT_RULES).size(), fallback.size());
    }

    @Test
    void rulesFallBackWhenConfigIsGarbage() {
        List<MockScriptCheck.Rule> fallback = MockScriptCheck.rulesOf(key -> "垃圾文本");
        assertFalse(fallback.isEmpty(), "配置解析不出规则要用内置兜底");
    }
}
