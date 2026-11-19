package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.base.ScriptValidator.Mode;
import com.bb_docs.hermitix.mock.server.base.ScriptValidator.Violation;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 静态脚本校验器：语法 / 死循环 / 危险调用。
 *
 * <p>死循环判定口径（偏保守，只拦「必然死循环」）：
 * <ul>
 *   <li>常量真条件（{@code while(true)} / {@code while(1)} / {@code for(;;)} / {@code do{}while(true)}）；</li>
 *   <li>且循环体内**不存在任何可达退出**：本级的 {@code break}、{@code return}、{@code throw}。</li>
 * </ul>
 * 嵌套循环的 break 属于内层、不算外层出口；闭包内的 return 只退出闭包、不算外层出口；throw 穿透一切。
 */
class ScriptValidatorTest {

    private static List<Violation> validate(String src) {
        return ScriptValidator.validateSource("t.groovy", src);
    }

    private static boolean hasRule(List<Violation> vs, String rule) {
        return vs.stream().anyMatch(v -> v.rule().equals(rule));
    }

    private static void assertInfinite(String src) {
        List<Violation> vs = validate(src);
        assertTrue(hasRule(vs, ScriptValidator.RULE_INFINITE_LOOP),
            "应判为死循环，实际: " + vs);
    }

    private static void assertNoInfinite(String src) {
        List<Violation> vs = validate(src);
        assertFalse(hasRule(vs, ScriptValidator.RULE_INFINITE_LOOP),
            "不应判为死循环，实际: " + vs);
    }

    private static final String VALID = """
        import com.bb_docs.hermitix.mock.server.http.HttpRequestContext
        import com.bb_docs.hermitix.mock.server.http.HttpResponseContext

        void execute(HttpRequestContext request, HttpResponseContext response) {
            String id = request.getPathParam("id")
            response.json([code: 0, id: id])
        }
        """;

    // ===== 通过 =====

    @Test
    @DisplayName("正常脚本：无任何违规")
    void validScript() {
        assertTrue(validate(VALID).isEmpty(), "正常脚本不应有违规: " + validate(VALID));
    }

    @Test
    @DisplayName("空脚本：通过（无内容可违规）")
    void emptyScript() {
        assertTrue(validate("").isEmpty());
        assertTrue(validate("// 只有注释\n").isEmpty());
    }

    @Test
    @DisplayName("非恒定条件的 while/for：不判死循环（可能退出）")
    void nonConstantConditionsPass() {
        assertNoInfinite("def flag = true\nwhile (flag) { flag = false }\n");
        assertNoInfinite("for (int i = 0; i < 10; i++) { println i }\n");
        assertNoInfinite("for (x in [1, 2, 3]) { println x }\n");
        assertNoInfinite("while (queueNotEmpty()) { drain() }\n");
    }

    // ===== 死循环：常量真条件 + 无出口 =====

    @Test
    @DisplayName("while(true) 无出口：判死循环")
    void whileTrueNoExit() {
        assertInfinite("void execute(a, b) { while (true) { a = 1 } }\n");
    }

    @Test
    @DisplayName("脚本顶层（run 体）的 while(true)：也判死循环")
    void whileTrueAtScriptTopLevel() {
        assertInfinite("int i = 0\nwhile (true) { i++ }\n");
    }

    @Test
    @DisplayName("while(1)（Groovy 真值）：判死循环")
    void whileOneIsConstantTrue() {
        assertInfinite("void execute(a, b) { while (1) { a = 1 } }\n");
    }

    @Test
    @DisplayName("for(;;) 无出口：判死循环")
    void forEverNoExit() {
        assertInfinite("void execute(a, b) { for (;;) { a = 1 } }\n");
    }

    @Test
    @DisplayName("for(;true;) 无出口：判死循环")
    void forTrueNoExit() {
        assertInfinite("void execute(a, b) { for (; true; ) { a = 1 } }\n");
    }

    @Test
    @DisplayName("do{}while(true) 无出口：判死循环")
    void doWhileTrueNoExit() {
        assertInfinite("void execute(a, b) { do { a = 1 } while (true) }\n");
    }

    @Test
    @DisplayName("常量真循环里只有 continue / 空转：仍判死循环")
    void continueIsNotAnExit() {
        assertInfinite("void execute(a, b) { while (true) { continue } }\n");
        assertInfinite("void execute(a, b) { while (true) { } }\n");
    }

    @Test
    @DisplayName("辅助方法（非交易入口）里的死循环：同样判出")
    void infiniteLoopInHelperMethod() {
        assertInfinite("void execute(a, b) { }\nvoid helper() { while (true) { spin() } }\n");
    }

    @Test
    @DisplayName("闭包里的死循环：同样判出")
    void infiniteLoopInsideClosure() {
        assertInfinite("def c = { while (true) { spin() } }\nc()\n");
    }

    // ===== 死循环：有出口则放行（避免误杀） =====

    @Test
    @DisplayName("while(true) 带 break（含嵌套在 if 里）：放行")
    void whileTrueWithBreakPasses() {
        assertNoInfinite("void execute(a, b) { while (true) { break } }\n");
        assertNoInfinite("void execute(a, b) { while (true) { if (a) break; b = 1 } }\n");
    }

    @Test
    @DisplayName("while(true) 带 return：放行")
    void whileTrueWithReturnPasses() {
        assertNoInfinite("def f() { while (true) { return 1 } }\nf()\n");
    }

    @Test
    @DisplayName("while(true) 带 throw：放行")
    void whileTrueWithThrowPasses() {
        assertNoInfinite("void execute(a, b) { while (true) { throw new RuntimeException('x') } }\n");
    }

    @Test
    @DisplayName("for(;;) / do-while(true) 带 break：放行")
    void forAndDoWhileWithBreakPass() {
        assertNoInfinite("void execute(a, b) { for (;;) { break } }\n");
        assertNoInfinite("void execute(a, b) { do { if (a) break } while (true) }\n");
    }

    // ===== 作用域细节：break / return / throw 的归属 =====

    @Test
    @DisplayName("switch 里的 break 属于 switch，不算外层循环出口：仍判死循环")
    void breakInsideSwitchDoesNotExitLoop() {
        assertInfinite("""
            void execute(a, b) {
                while (true) {
                    switch (a) {
                        case 1: break
                    }
                }
            }
            """);
    }

    @Test
    @DisplayName("闭包里的 return 只退出闭包，不算外层循环出口：仍判死循环")
    void returnInsideClosureDoesNotExitLoop() {
        assertInfinite("""
            void execute(a, b) {
                while (true) {
                    [1, 2, 3].each { x -> return x }
                }
            }
            """);
    }

    @Test
    @DisplayName("闭包里的 throw 会穿透向外传播：算出口，放行")
    void throwInsideClosureExitsLoop() {
        assertNoInfinite("""
            void execute(a, b) {
                while (true) {
                    [1, 2, 3].each { x -> throw new RuntimeException('boom') }
                }
            }
            """);
    }

    @Test
    @DisplayName("嵌套死循环：内外各记一处")
    void nestedInfiniteLoops() {
        List<Violation> vs = validate("void execute(a, b) { while (true) { while (true) { a = 1 } } }\n");
        long n = vs.stream().filter(v -> v.rule().equals(ScriptValidator.RULE_INFINITE_LOOP)).count();
        assertEquals(2, n, "内外两个死循环各记一处: " + vs);
    }

    // ===== 危险调用 =====

    @Test
    @DisplayName("System.exit(0)：判危险调用（会杀死整个进程）")
    void systemExitFlagged() {
        List<Violation> vs = validate("void execute(a, b) { System.exit(0) }\n");
        assertTrue(hasRule(vs, ScriptValidator.RULE_DANGEROUS_CALL), "应判危险调用: " + vs);
    }

    @Test
    @DisplayName("exit() 之外的同名方法：不误判")
    void otherExitNotFlagged() {
        assertFalse(hasRule(validate("void execute(a, b) { worker.exit() }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL));
    }

    @Test
    @DisplayName("Runtime.getRuntime().halt(1)：判危险调用（与 System.exit 同罪，杀整个进程）")
    void runtimeHaltFlagged() {
        List<Violation> vs = validate("void execute(a, b) { Runtime.getRuntime().halt(1) }\n");
        assertTrue(hasRule(vs, ScriptValidator.RULE_DANGEROUS_CALL), "应判危险调用: " + vs);
    }

    @Test
    @DisplayName("Runtime 全限定名 java.lang.Runtime.getRuntime().halt(1)：同样拦截")
    void runtimeFqnHaltFlagged() {
        assertTrue(hasRule(validate(
            "void execute(a, b) { java.lang.Runtime.getRuntime().halt(1) }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL), "全限定名写法不应绕过");
        // 静态风格直呼（Groovy 把类名当变量用）也要拦
        assertTrue(hasRule(validate("void execute(a, b) { Runtime.halt(1) }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL));
        assertTrue(hasRule(validate("void execute(a, b) { Runtime.exit(0) }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL));
    }

    @Test
    @DisplayName("Runtime.getRuntime().exit(0)：同样判危险调用")
    void runtimeExitFlagged() {
        assertTrue(hasRule(validate("void execute(a, b) { Runtime.getRuntime().exit(0) }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL));
    }

    @Test
    @DisplayName("自写类的 halt()/getRuntime()：不误判（方法名相同但接收者非 Runtime）")
    void ownClassHaltNotFlagged() {
        assertFalse(hasRule(validate("void execute(a, b) { manager.halt() }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL), "非 Runtime 接收者的 halt 不应拦");
        assertFalse(hasRule(validate("void execute(a, b) { factory.getRuntime().halt() }\n"),
            ScriptValidator.RULE_DANGEROUS_CALL), "getRuntime 不在 Runtime 类上时不应拦");
    }

    // ===== 语法 =====

    @Test
    @DisplayName("语法错误：判语法违规且带行号")
    void syntaxErrorFlaggedWithLine() {
        List<Violation> vs = validate("void execute(a, b) {\n    if (true { }\n}\n");
        assertTrue(hasRule(vs, ScriptValidator.RULE_SYNTAX), "应判语法违规: " + vs);
        assertTrue(vs.stream().anyMatch(v -> v.line() > 0), "应给出行号: " + vs);
    }

    // ===== 目录级 / 模式 / 格式化 =====

    @Test
    @DisplayName("validateDir：递归、按路径排序、只扫 .groovy")
    void validateDirRecursive() throws IOException {
        Path dir = Files.createTempDirectory("sv");
        try {
            Files.writeString(dir.resolve("ok.groovy"), VALID);
            Files.writeString(dir.resolve("bad.groovy"), "while (true) { }\n");
            Files.writeString(dir.resolve("note.txt"), "while (true) { }");   // 非 groovy，忽略
            Path sub = Files.createDirectories(dir.resolve("sub"));
            Files.writeString(sub.resolve("deep.groovy"), "for (;;) { }\n");

            List<Violation> vs = ScriptValidator.validateDir(dir);
            assertEquals(2, vs.size(), "只有两个 .groovy 违规: " + vs);
            assertEquals("bad.groovy", vs.get(0).file(), "按路径排序，bad 在前");
            assertEquals("sub/deep.groovy", vs.get(1).file());
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("format：多行文本含文件/行号/规则")
    void formatContainsDetails() {
        String text = ScriptValidator.format(validate("void execute(a, b) { while (true) { } }\n"));
        assertTrue(text.contains("t.groovy"), text);
        assertTrue(text.contains(ScriptValidator.RULE_INFINITE_LOOP), text);
    }

    @Test
    @DisplayName("Mode.fromConfig：strict/warn/off 解析，未知值回退 strict")
    void modeParsing() {
        assertEquals(Mode.STRICT, Mode.fromConfig(null));
        assertEquals(Mode.STRICT, Mode.fromConfig("strict"));
        assertEquals(Mode.STRICT, Mode.fromConfig("  STRICT "));
        assertEquals(Mode.WARN, Mode.fromConfig("warn"));
        assertEquals(Mode.OFF, Mode.fromConfig("off"));
        assertEquals(Mode.OFF, Mode.fromConfig("none"));
        assertEquals(Mode.STRICT, Mode.fromConfig("banana"));
    }

    @Test
    @DisplayName("ScriptValidationException：携带完整违规清单")
    void exceptionCarriesViolations() {
        List<Violation> vs = validate("void execute(a, b) { while (true) { } }\n");
        var ex = new ScriptValidator.ScriptValidationException("boom", vs);
        assertEquals(vs, ex.violations());
        assertThrows(UnsupportedOperationException.class, () -> ex.violations().add(vs.get(0)),
            "违规清单应不可变");
    }

    // ===== 回归护栏：仓库自带脚本零违规（防误判） =====

    @Test
    @DisplayName("仓库内置脚本（scripts/**/*.groovy）全部通过校验")
    void shippedScriptsPass() throws IOException {
        Path scripts = Path.of("scripts");
        Assumptions.assumeTrue(Files.isDirectory(scripts), "无 scripts 目录则跳过");

        List<Path> groovy;
        try (Stream<Path> walk = Files.walk(scripts)) {
            groovy = walk.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".groovy"))
                .filter(p -> !p.toString().contains(".unpacked"))
                .toList();
        }
        Assumptions.assumeFalse(groovy.isEmpty(), "无内置脚本则跳过");

        for (Path p : groovy) {
            List<Violation> vs = ScriptValidator.validateSource(p.toString(), Files.readString(p));
            assertTrue(vs.isEmpty(), "内置脚本不应有违规: " + p + " -> " + vs);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException ignored) {
                    // 清理失败不致命
                }
            });
        }
    }

    @Nested
    @DisplayName("边界")
    class Edge {
        @Test
        @DisplayName("动态条件（Boolean.TRUE 字面量之外）不判死循环：保守放行")
        void dynamicTrueNotFlagged() {
            assertNoInfinite("def f() { while (Boolean.TRUE) { return 1 } }\nf()\n");
        }

        @Test
        @DisplayName("for-in 遍历集合：非死循环")
        void forInPasses() {
            assertNoInfinite("for (x in 1..10) { println x }\n");
        }
    }

    /**
     * **已知可穿透的写法**（按名字识别 + 只到 CONVERSION 阶段这两条设计前提的必然结果）。
     *
     * <p>这些用例把「规则拦截不是沙箱」钉成**可执行事实**：改判据（如上类型解析）时，
     * 这里的行为变化会立刻被测试发现，而不是默默漂移。
     *
     * <p>不要因为此处"放行了危险写法"就去收紧——收紧到类型解析要把 AST 推到编译期，
     * 成本远超挡板场景收益。正确做法是维持边界声明：交易组是受信任交付物
     * （见《平台公共/02》§3.4 能力边界）。
     */
    @Nested
    @DisplayName("已知可穿透（边界声明，勿据此收紧）")
    class KnownBypass {

        @Test
        @DisplayName("经变量转手呼 System.exit：按名字只认直呼和 static 风格")
        void viaLocalVariable() {
            assertNoDangerousCall("def s = System\ns.exit(0)\n");
        }

        @Test
        @DisplayName("经变量转手呼 Runtime.halt：接收者是变量、非 getRuntime() 链")
        void viaRuntimeVariable() {
            assertNoDangerousCall("def r = Runtime.getRuntime()\nr.halt(0)\n");
        }

        @Test
        @DisplayName("GString 动态方法名：方法名非字面量，AST 上看不出")
        void viaGStringMethodName() {
            assertNoDangerousCall("def m = 'ex' + 'it'\nSystem.\"$m\"(0)\n");
        }

        @Test
        @DisplayName("闭包内呼 System.exit：调用在闭包体内，仍按名字可命中——此处确认为**拦得住**")
        void insideClosureIsStillCaught() {
            assertDangerousCall("def c = { System.exit(0) }\nc.call()\n");
        }

        @Test
        @DisplayName("反射 Class.forName：不属拦截清单（全能力运行，本就不该由本层管）")
        void reflectionOutOfScope() {
            assertNoDangerousCall("Class.forName('java.lang.System')\n");
        }

        private void assertNoDangerousCall(String src) {
            List<Violation> vs = validate(src);
            assertFalse(hasRule(vs, ScriptValidator.RULE_DANGEROUS_CALL),
                "已知穿透写法不应触发危险调用规则（若被拦，说明判据已变，需同步文档）: " + vs);
            // 同时不应误判成死循环（否则坏包路径与非预期拒绝会混淆视听）
            assertFalse(hasRule(vs, ScriptValidator.RULE_INFINITE_LOOP), vs.toString());
        }

        private void assertDangerousCall(String src) {
            List<Violation> vs = validate(src);
            assertTrue(hasRule(vs, ScriptValidator.RULE_DANGEROUS_CALL),
                "该写法应按名字命中危险调用规则: " + vs);
        }
    }
}
