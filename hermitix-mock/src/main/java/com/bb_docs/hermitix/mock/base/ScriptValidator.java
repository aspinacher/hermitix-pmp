package com.bb_docs.hermitix.mock.server.base;

import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.CodeVisitorSupport;
import org.codehaus.groovy.ast.ConstructorNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.ClosureListExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.BreakStatement;
import org.codehaus.groovy.ast.stmt.DoWhileStatement;
import org.codehaus.groovy.ast.stmt.ForStatement;
import org.codehaus.groovy.ast.stmt.ReturnStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.ast.stmt.SwitchStatement;
import org.codehaus.groovy.ast.stmt.ThrowStatement;
import org.codehaus.groovy.ast.stmt.WhileStatement;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.ErrorCollector;
import org.codehaus.groovy.control.MultipleCompilationErrorsException;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.messages.Message;
import org.codehaus.groovy.control.messages.SyntaxErrorMessage;
import org.codehaus.groovy.syntax.SyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Groovy 交易脚本**静态合规校验**（只解析、不执行）。
 *
 * <p>动机：脚本在业务线程池里异步执行，一个**死循环**脚本无法被 Java 强杀
 * （见《平台公共/00》L-4）——它会在超时后继续占死一个业务线程，高 TPS 下几个这样的脚本
 * 即可拖垮整个实例。与其等它运行到超时，不如在**解压加载前**把它拦下来。
 *
 * <p>校验阶段取 Groovy 编译的 **CONVERSION**（只生成 AST，不做类型解析、不生成字节码）：
 * 因此**不需要**脚本所依赖的 lib jar 在类路径上，也不会有任何副作用。
 *
 * <p>规则（可扩展）：
 * <ol>
 *   <li><b>语法</b>：脚本必须能解析成 AST（能解析即通过；不解析失败就不谈后续规则）。</li>
 *   <li><b>死循环</b>：常量真条件循环（{@code while(true)} / {@code while(1)} / {@code for(;;)} /
 *       {@code do{}while(true)}）且**循环体内不存在可达的退出**（break 属本级、return、throw）。
 *       判定偏保守——只要存在任何可能退出的语句就放行，避免误杀。</li>
 *   <li><b>危险调用</b>：{@code System.exit(...)} / {@code Runtime.getRuntime().halt(...)} /
 *       {@code Runtime.getRuntime().exit(...)}——都会**杀死整个挡板进程**（连带同进程其它交易）。</li>
 * </ol>
 *
 * <p>作用域口径：break 只算「最内层」的循环/switch（嵌套循环里的 break 属于内层，不算外层出口）；
 * 闭包内的 return 只退出闭包、**不**算外层循环出口，但 throw 会穿透闭包向外传播、算退出。
 */
public final class ScriptValidator {

    private static final Logger log = LoggerFactory.getLogger(ScriptValidator.class);

    /** 校验模式。 */
    public enum Mode {
        /** 不合规 → 拒绝加载（默认）。 */
        STRICT,
        /** 不合规 → 仅告警、放行加载。 */
        WARN,
        /** 不做校验。 */
        OFF;

        /** 从配置字符串解析（strict/warn/off，大小写无关、容忍空白）；无法识别时按默认 strict。 */
        public static Mode fromConfig(String s) {
            if (s == null) {
                return STRICT;
            }
            switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "warn":
                    return WARN;
                case "off":
                case "none":
                case "disabled":
                    return OFF;
                case "strict":
                    return STRICT;
                default:
                    log.warn("未知的 scriptValidation 取值 '{}'，按默认 strict 处理", s);
                    return STRICT;
            }
        }
    }

    /** 规则标识（用于日志与测试断言）。 */
    public static final String RULE_SYNTAX = "语法";
    public static final String RULE_INFINITE_LOOP = "死循环";
    public static final String RULE_DANGEROUS_CALL = "危险调用";

    /** 一处违规：文件（相对路径/显示名）+ 行号（-1 表示未知）+ 规则 + 说明。 */
    public record Violation(String file, int line, String rule, String message) {
        @Override
        public String toString() {
            return file + (line > 0 ? ":" + line : "") + " [" + rule + "] " + message;
        }
    }

    /** 校验未通过（STRICT 模式；带完整违规清单供上层记日志）。 */
    public static class ScriptValidationException extends RuntimeException {
        private final transient List<Violation> violations;

        public ScriptValidationException(String message, List<Violation> violations) {
            super(message);
            this.violations = List.copyOf(violations);
        }

        public List<Violation> violations() {
            return violations;
        }
    }

    private ScriptValidator() {
    }

    // ===== 目录 / 单文件入口 =====

    /**
     * 递归校验目录下所有脚本文件（{@code *.groovy} 与 M13 起的 {@code *.lua}）。
     * 文件按路径排序，返回结果确定。
     *
     * @param root 被校验的根目录（不存在或无脚本文件则返回空表）
     */
    public static List<Violation> validateDir(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return List.of();
        }
        List<Violation> all = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> scripts = walk
                .filter(Files::isRegularFile)
                .filter(p -> {
                    String fn = p.getFileName().toString();
                    return fn.endsWith(".groovy") || fn.endsWith(".lua");
                })
                .sorted()
                .toList();
            for (Path p : scripts) {
                String name = root.relativize(p).toString().replace('\\', '/');
                try {
                    String src = Files.readString(p);
                    if (p.getFileName().toString().endsWith(".lua")) {
                        // M13：Lua 静态校验=luaj 编译试运行（语法错即拒）；
                        // 死循环等运行期问题静态阶段同样拦不住（Lua 与 Groovy 同限，见 L-4）。
                        for (String msg : LuaScriptSupport.syntaxCheck(src, name)) {
                            all.add(new Violation(name, -1, RULE_SYNTAX, msg));
                        }
                    } else {
                        all.addAll(validateSource(name, src));
                    }
                } catch (IOException e) {
                    all.add(new Violation(name, -1, RULE_SYNTAX, "读取脚本失败: " + e.getMessage()));
                }
            }
        } catch (IOException e) {
            log.warn("扫描脚本目录失败: {}", root, e);
        }
        all.sort(Comparator.comparing(Violation::file)
            .thenComparingInt(Violation::line)
            .thenComparing(Violation::rule));
        return all;
    }

    /**
     * 校验单份脚本源码。
     *
     * @param displayName 用于报错的显示名（如相对路径）
     * @param source      Groovy 源码
     * @return 违规清单（空 = 通过）
     */
    public static List<Violation> validateSource(String displayName, String source) {
        List<Violation> out = new ArrayList<>();
        CompilationUnit cu = new CompilationUnit(new CompilerConfiguration());
        try {
            cu.addSource(displayName, source);
            cu.compile(Phases.CONVERSION);   // 只到「转换」：得到 AST，不做类型解析/字节码
        } catch (CompilationFailedException e) {
            collectSyntaxErrors(displayName, e, out);
            return out;
        } catch (Exception e) {
            // 任何非预期异常都当语法/解析问题处理，宁可拒绝也别放过坏脚本
            out.add(new Violation(displayName, -1, RULE_SYNTAX, "解析异常: " + e));
            return out;
        }

        LoopVisitor visitor = new LoopVisitor(displayName, out);
        for (ClassNode cn : cu.getAST().getClasses()) {
            for (MethodNode m : cn.getMethods()) {
                if (m.getCode() != null) {
                    m.getCode().visit(visitor);
                }
            }
            for (ConstructorNode c : cn.getDeclaredConstructors()) {
                if (c.getCode() != null) {
                    c.getCode().visit(visitor);
                }
            }
            for (Statement s : cn.getObjectInitializerStatements()) {
                if (s != null) {
                    s.visit(visitor);
                }
            }
        }
        return out;
    }

    /** 把 Groovy 编译错误收集为「语法」违规（带行号）。 */
    private static void collectSyntaxErrors(String displayName, CompilationFailedException e, List<Violation> out) {
        // 解析期错误可能挂在「异常自带的 ErrorCollector」（MultipleCompilationErrorsException）上，
        // 也可能挂在 unit 上——两处都试，取到有内容的那个。
        ErrorCollector ec = null;
        if (e.getUnit() != null && e.getUnit().getErrorCollector() != null
            && !e.getUnit().getErrorCollector().getErrors().isEmpty()) {
            ec = e.getUnit().getErrorCollector();
        } else if (e instanceof MultipleCompilationErrorsException m) {
            ec = m.getErrorCollector();
        }

        boolean any = false;
        if (ec != null) {
            for (Message m : ec.getErrors()) {
                any = true;
                int line = -1;
                String msg = m.toString();
                if (m instanceof SyntaxErrorMessage sem && sem.getCause() != null) {
                    SyntaxException se = sem.getCause();
                    line = se.getStartLine();
                    msg = se.getMessage();
                }
                out.add(new Violation(displayName, line, RULE_SYNTAX, msg));
            }
        }
        if (!any) {
            out.add(new Violation(displayName, -1, RULE_SYNTAX, "编译失败: " + e.getMessage()));
        }
    }

    /** 把违规清单拼成多行文本（供日志）。 */
    public static String format(List<Violation> violations) {
        StringBuilder sb = new StringBuilder();
        for (Violation v : violations) {
            sb.append("  - ").append(v).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    // ===== AST 遍历 =====

    /**
     * 循环/闭包感知的 AST 访问者：
     * <ul>
     *   <li>进入循环体压一帧，退出时若「常量真条件 + 无出口」则记一处死循环；</li>
     *   <li>switch 与闭包压「屏障帧」，用来说明 break / return 的作用域归属。</li>
     * </ul>
     */
    private static final class LoopVisitor extends CodeVisitorSupport {

        private final String file;
        private final List<Violation> out;

        /** 作用域栈：栈顶是最内层的循环或屏障（switch / 闭包）。 */
        private final Deque<Frame> stack = new ArrayDeque<>();

        LoopVisitor(String file, List<Violation> out) {
            this.file = file;
            this.out = out;
        }

        /** 一个栈帧：循环帧记「常量真条件 + 是否出现出口」；屏障帧只区分是否是闭包。 */
        private static final class Frame {
            final boolean loop;
            final boolean closure;
            final boolean constantTrue;
            final int line;
            final String kind;
            boolean sawExit;

            private Frame(boolean loop, boolean closure, boolean constantTrue, int line, String kind) {
                this.loop = loop;
                this.closure = closure;
                this.constantTrue = constantTrue;
                this.line = line;
                this.kind = kind;
            }

            static Frame loop(boolean constantTrue, int line, String kind) {
                return new Frame(true, false, constantTrue, line, kind);
            }

            static Frame barrier(boolean closure) {
                return new Frame(false, closure, false, -1, closure ? "闭包" : "switch");
            }
        }

        @Override
        public void visitWhileLoop(WhileStatement loop) {
            enterLoopBody(loop.getLoopBlock(),
                loop.getBooleanExpression() != null && isConstantTrue(loop.getBooleanExpression().getExpression()),
                loop.getLineNumber(), "while");
        }

        @Override
        public void visitDoWhileLoop(DoWhileStatement loop) {
            enterLoopBody(loop.getLoopBlock(),
                loop.getBooleanExpression() != null && isConstantTrue(loop.getBooleanExpression().getExpression()),
                loop.getLineNumber(), "do-while");
        }

        @Override
        public void visitForLoop(ForStatement loop) {
            // Groovy 把经典 for（`for(init; cond; update)`）的 collectionExpression 编码成
            // ClosureListExpression[init, cond, update]，条件缺省时为 EmptyExpression ⇒ 等价于 for(;;)；
            // for-in（`for (x in coll)`）的 collectionExpression 是普通表达式，**不是**常量真循环。
            Expression coll = loop.getCollectionExpression();
            boolean constantTrue = false;
            if (coll instanceof ClosureListExpression cle) {
                List<Expression> parts = cle.getExpressions();
                Expression cond = parts.size() >= 2 ? parts.get(1) : null;
                constantTrue = cond == null || cond instanceof EmptyExpression || isConstantTrue(cond);
            }
            enterLoopBody(loop.getLoopBlock(), constantTrue, loop.getLineNumber(), "for");
        }

        private void enterLoopBody(Statement body, boolean constantTrue, int line, String kind) {
            Frame f = Frame.loop(constantTrue, line, kind);
            stack.push(f);
            if (body != null) {
                body.visit(this);
            }
            stack.pop();
            if (constantTrue && !f.sawExit) {
                out.add(new Violation(file, line, RULE_INFINITE_LOOP,
                    "疑似死循环：" + kind + " 为常量真条件，循环体内无可达的 break/return/throw，"
                        + "脚本会在超时后继续占死一个业务线程（见《平台公共/00》L-4）"));
            }
        }

        /** switch：break 归它所有（`break` 在 switch 里不算退出外层循环）。 */
        @Override
        public void visitSwitch(SwitchStatement statement) {
            stack.push(Frame.barrier(false));
            super.visitSwitch(statement);
            stack.pop();
        }

        /** 闭包：其内的 return 只退出闭包、不算外层循环出口（throw 仍会穿透，见下）。 */
        @Override
        public void visitClosureExpression(ClosureExpression expression) {
            stack.push(Frame.barrier(true));
            super.visitClosureExpression(expression);
            stack.pop();
        }

        @Override
        public void visitBreakStatement(BreakStatement statement) {
            // break 属于**最内层**的循环或 switch：栈顶是循环帧才算本循环的出口
            Frame top = stack.peek();
            if (top != null && top.loop) {
                top.sawExit = true;
            }
            super.visitBreakStatement(statement);
        }

        @Override
        public void visitReturnStatement(ReturnStatement statement) {
            // return 退出所在方法 ⇒ 退出所有外层循环；但闭包内的 return 只退出闭包，遇闭包屏障即停
            for (Frame f : stack) {
                if (f.closure) {
                    break;
                }
                if (f.loop) {
                    f.sawExit = true;
                }
            }
            super.visitReturnStatement(statement);
        }

        @Override
        public void visitThrowStatement(ThrowStatement statement) {
            // throw 会穿透 switch 与闭包向外传播 ⇒ 对栈上所有循环帧都算「可能退出」
            for (Frame f : stack) {
                if (f.loop) {
                    f.sawExit = true;
                }
            }
            super.visitThrowStatement(statement);
        }

        // ===== 危险调用 =====

        @Override
        public void visitStaticMethodCallExpression(StaticMethodCallExpression call) {
            if (isSystemExit(call.getOwnerType(), call.getMethod())) {
                out.add(new Violation(file, call.getLineNumber(), RULE_DANGEROUS_CALL,
                    "禁止调用 System.exit(...)：会杀死整个挡板进程（连带同进程其它交易）"));
            }
            super.visitStaticMethodCallExpression(call);
        }

        @Override
        public void visitMethodCallExpression(MethodCallExpression call) {
            // 兼容 `def s = System; s.exit(0)` 这类非静态写法
            if ("exit".equals(call.getMethodAsString()) && isSystemReceiver(call.getObjectExpression())) {
                out.add(new Violation(file, call.getLineNumber(), RULE_DANGEROUS_CALL,
                    "禁止调用 System.exit(...)：会杀死整个挡板进程（连带同进程其它交易）"));
            }
            // Runtime.halt/exit 与 System.exit 同罪：halt 不跑 shutdown hook 直接杀进程。
            // AST 只到 CONVERSION 阶段、无类型解析，`Runtime.getRuntime().halt(1)` 的接收者是
            // 方法调用表达式而非类型节点——按**方法名 + 接收者链名字为 Runtime** 的形态识别
            //（含全限定名 java.lang.Runtime 与静态风格直呼）。
            String m = call.getMethodAsString();
            if (("halt".equals(m) || "exit".equals(m))
                && isRuntimeReceiverChain(call.getObjectExpression())) {
                out.add(new Violation(file, call.getLineNumber(), RULE_DANGEROUS_CALL,
                    "禁止调用 Runtime.halt(...)/exit(...)：与 System.exit 同罪，会杀死整个挡板进程（连带同进程其它交易）"));
            }
            super.visitMethodCallExpression(call);
        }

        /** 接收者链是否形如 {@code Runtime.getRuntime()} / {@code java.lang.Runtime.getRuntime()}
         *  / {@code Runtime}（静态风格直呼 {@code Runtime.halt(1)}）：
         *  无类型解析阶段拿不到真实类型，按**名字**识别（{@code Runtime} 简名或
         *  {@code java.lang.Runtime} 全限定名，owner 为变量或类节点均可）。
         *  识别的是**明确叫这个名字的接收者**——不匹配名字不同的自写类，故无误伤；
         *  反过来，**自写类恰好也叫 Runtime** 会被误拦，属「名字语义相同」的极罕见
         *  情形，可改名规避（判定口径：名字命中即拦）。 */
        private static boolean isRuntimeReceiverChain(Expression receiver) {
            if (receiver instanceof MethodCallExpression inner
                && "getRuntime".equals(inner.getMethodAsString())) {
                Expression owner = inner.getObjectExpression();
                return isRuntimeName(owner);
            }
            return isRuntimeName(receiver);
        }

        /** 表达式是否以 {@code Runtime}/{@code java.lang.Runtime} 之名出现：
         *  变量/类节点直接比对名字；**全限定名在 CONVERSION 阶段是 PropertyExpression**
         *  （{@code java.lang.Runtime} 的链式属性访问），比对其 text。 */
        private static boolean isRuntimeName(Expression e) {
            if (e instanceof VariableExpression v) {
                return "Runtime".equals(v.getName()) || "java.lang.Runtime".equals(v.getName());
            }
            if (e instanceof ClassExpression c) {
                return c.getType() != null && "java.lang.Runtime".equals(c.getType().getName());
            }
            // 全限定名（java.lang.Runtime）解析为属性链而非类节点——按原文比对
            return e instanceof PropertyExpression && "java.lang.Runtime".equals(e.getText());
        }

        private static boolean isSystemExit(ClassNode ownerType, String method) {
            return ownerType != null && "java.lang.System".equals(ownerType.getName()) && "exit".equals(method);
        }

        private static boolean isSystemReceiver(Expression receiver) {
            if (receiver instanceof VariableExpression v) {
                return "System".equals(v.getName()) || "java.lang.System".equals(v.getName());
            }
            if (receiver instanceof ClassExpression c) {
                return c.getType() != null && "java.lang.System".equals(c.getType().getName());
            }
            return false;
        }

        // ===== 常量真判定 =====

        /** 表达式是否恒真：{@code true} / 非零数字 字面量。 */
        private static boolean isConstantTrue(Expression e) {
            if (!(e instanceof ConstantExpression c)) {
                return false;
            }
            Object v = c.getValue();
            if (v instanceof Boolean b) {
                return b;
            }
            return v instanceof Number n && n.doubleValue() != 0.0;
        }
    }
}
