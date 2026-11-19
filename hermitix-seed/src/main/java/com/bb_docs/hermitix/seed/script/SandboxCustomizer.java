package com.bb_docs.hermitix.seed.script;

import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.CodeVisitorSupport;
import org.codehaus.groovy.ast.ImportNode;
import org.codehaus.groovy.ast.ModuleNode;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ConstructorCallExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.codehaus.groovy.syntax.SyntaxException;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 脚本沙箱：**编译期**拒绝危险构造（见 docs/15 §4）。
 *
 * <p>做法是 AST 遍历：<b>构造调用</b>（{@code new File(...)}）、<b>方法调用的接收者</b>
 * （{@code System.exit(...)} / {@code Runtime.getRuntime()}）以及<b>变量引用</b>中，
 * 只要命中禁用类/包，就报编译错误并给出中文提示。
 *
 * <p>⚠️ <b>边界说明</b>：这是**第一道防线**，不是绝对保证。Groovy 沙箱在 JDK 25 下没有
 * SecurityManager 可用（已被移除），因此凡是要访问文件/网络/进程的能力，都应通过内核提供的
 * 受控 API（如输出端、字典、样例读取），而不是靠脚本自己绕过。生产环境还应配合「脚本来源可信 /
 * 白名单」策略。
 */
public final class SandboxCustomizer extends CompilationCustomizer {

    /**
     * 直接禁用的简单类名（脚本里通常不会定义同名变量）。
     *
     * <p>**为什么还需要一份简单名清单**：{@link #importsOf} 只能还原显式 import 的短名，
     * 而 Groovy 允许 AST 里只出现短名的写法（编译期动态解析），那类名字
     * 既不在 import 表里、也不带包前缀可匹配。实测 {@code new ServerSocket(0)}
     * （不带 import）能真的绑定端口，check 与 run 全绿。
     *
     * <p>所以 {@code java.net.*} 下常用类**必须逐个列名**——这也是本清单的维护成本：
     * 每有一个新的危险类，就要同时加在 {@link #BLOCKED_SIMPLE} 与
     * {@link #BLOCKED_PACKAGES} 两处（前者挡裸短名，后者挡全限定名）。
     */
    private static final Set<String> BLOCKED_SIMPLE = Set.of(
            "File", "Files", "Paths", "URL", "URI", "Socket", "URLConnection",
            "Runtime", "ProcessBuilder", "System", "Thread", "Class", "ClassLoader",
            "GroovyShell", "GroovyClassLoader",
            // java.net.* 里除 URL/URI/Socket 之外的网络类（2026-11-10 实测可裸名直达）
            "ServerSocket", "DatagramSocket", "InetAddress", "ProxySelector",
            "NetworkInterface", "HttpURLConnection", "SocketImpl",
            // java.nio.channels：与 FileChannel 同用途，只列一个等于留后门
            "SocketChannel", "ServerSocketChannel", "DatagramChannel",
            "AsynchronousSocketChannel", "AsynchronousServerSocketChannel");

    /** 直接禁用的全限定名。 */
    private static final Set<String> BLOCKED_QUALIFIED = Set.of(
            "java.io.File", "java.io.RandomAccessFile",
            "java.nio.file.Files", "java.nio.file.Paths",
            "java.nio.channels.FileChannel",
            "java.net.URL", "java.net.URI", "java.net.Socket",
            "java.lang.Runtime", "java.lang.ProcessBuilder", "java.lang.System",
            "java.lang.Thread", "java.lang.Class", "java.lang.ClassLoader",
            "groovy.lang.GroovyShell", "groovy.lang.GroovyClassLoader");

    /**
     * 禁用的包前缀。
     *
     * <p>{@code java.nio.channels.} 是 2026-11-10 补的：{@code SocketChannel.open()}
     * 能开网络通道，而同包的 {@code FileChannel} 早在黑名单里——同一个用途的类
     * 只列了一个，另一个就成了后门。
     */
    private static final Set<String> BLOCKED_PACKAGES = Set.of(
            "java.io.", "java.nio.file.", "java.nio.channels.", "java.net.",
            "java.lang.reflect.",
            // Groovy 自己的动态派发入口：MetaClass/MetaMethod 可调任意方法。
            // 属性名黑名单里的 metaClass 拦不到这两处的**方法名**形式。
            "groovy.lang.", "groovy.util.");

    /**
     * 禁用的**方法名**（不论接收者是谁）。
     *
     * <p>这是类名黑名单堵不上的那类逃逸：{@code "x".getClass().forName("java.lang.Runtime")
     * .getMethod("getRuntime").invoke(null)} 整条链上**一个危险类名都不出现在 AST 里**——
     * 类名藏在字符串字面量中，任何「标识符黑名单」都拦不住。2026-11-09 实测该载荷
     * 能通过 {@code check} 并真的执行 {@code cmd /c} 落盘。
     *
     * <p>所以反过来拦**动作**：凡是能拿到 {@code Class}/{@code ClassLoader}/{@code Method}
     * 或调用它们的入口，一律禁。合法的造数脚本不需要反射——取类型用 {@code instanceof}，
     * 取自有参数用 {@code ctx.option()}（见 docs/23 §3.1）。
     */
    private static final Set<String> BLOCKED_METHODS = Set.of(
            "forName", "getClass", "getClassLoader", "getDeclaredMethod", "getMethod",
            "getDeclaredField", "getField", "getDeclaredConstructor", "getConstructor",
            "invoke", "newInstance", "getMethods", "getDeclaredMethods",
            "loadClass", "defineClass", "findClass", "setAccessible",
            // 2026-11-10 实测漏网的三类（对应 CLAUDE.md 硬约束 1「新增高危 API 要同时补进」）。
            // 只收**确实高危且造数脚本用不到**的名字：run/start/eachLine 这类太通用
            // （合法脚本里的闭包就会用），收进来只会误伤，故不收。
            //
            // 1. invokeMethod / getMetaClass：Groovy 动态派发入口，绕开上面全部静态名。
            //    `"a".invokeMethod("toString", null)` 可对任意接收者调任意方法；
            //    `x.getMetaClass()` 拿到 groovy.lang.MetaClass 后同样畅通无阻。
            // 2. execute：Groovy 的 `String.execute()`——**起外部进程**。
            //    实测 `"whoami".execute()` 真的返回了本机用户名，而 check 与 run 全绿。
            //    这是「脚本逃逸执行系统命令」的完整路径，比反射更直接、危害更大。
            "invokeMethod", "getMetaClass", "execute");

    /**
     * 禁用的**属性名**：{@code x.class.classLoader} / {@code y.metaClass} 一类。
     *
     * <p>与 {@link #BLOCKED_METHODS} 同理——这些入口Receivers 上没有任何危险类名，
     * 类名黑名单看不见它们。实测 {@code this.class.classLoader} 能直接拿到 ClassLoader。
     */
    private static final Set<String> BLOCKED_PROPERTIES = Set.of(
            "classLoader", "metaClass", "protectionDomain");

    /** 会**启动外部进程**的方法名：报错要说"起进程"，别笼统说成反射。 */
    private static final Set<String> PROCESS_METHODS = Set.of("execute");

    public SandboxCustomizer() {
        super(CompilePhase.CONVERSION);
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
        ModuleNode module = source.getAST();
        if (module == null) {
            return;
        }
        checkImports(module, source);
        if (module.getStatementBlock() != null) {
            module.getStatementBlock().visit(new Visitor(source, importsOf(module)));
        }
    }

    /**
     * 收集本脚本的显式 import：{@code 短名 → 全限定名}。
     *
     * <p>用来把**裸短名**还原成真实类名再查黑名单。没有它，包前缀规则只对
     * 全限定名生效，而 {@code import java.net.ServerSocket} 一加，短名就查不到了。
     */
    private static Map<String, String> importsOf(ModuleNode module) {
        Map<String, String> out = new HashMap<>();
        for (ImportNode node : module.getImports()) {
            if (node.getType() == null) {
                continue;
            }
            String fqn = node.getType().getName();
            int dot = fqn.lastIndexOf('.');
            if (dot >= 0) {
                out.put(fqn.substring(dot + 1), fqn);
            }
        }
        return out;
    }

    /**
     * 逐条查 **import**：包前缀规则对短名无效，这是整类逃逸的根。
     *
     * <p>实测（2026-11-10）：{@code new java.net.ServerSocket(0)} 会被
     * {@link #BLOCKED_PACKAGES} 拦下，但只要改成
     * <pre>import java.net.ServerSocket
     * def s = new ServerSocket(0)</pre>
     * 就**完全通行**——AST 里接收者拿到的是短名 {@code ServerSocket}，
     * 既不在 {@link #BLOCKED_SIMPLE} 列举里，也不带 {@code java.net.} 前缀可匹配。
     * {@code URL}/{@code Socket}/{@code URI} 看起来被拦住，只是因为它们恰好被
     * 单独列进了 {@link #BLOCKED_SIMPLE}，同包的其它类一个都没列。
     *
     * <p>实测可用该手法绕过的：{@code ServerSocket}（真的绑定了端口）、
     * {@code DatagramSocket}、{@code InetAddress}、{@code ProxySelector}、
     * {@code NetworkInterface}，以及 {@code java.nio.channels.SocketChannel}。
     *
     * <p>import 是**静态可知**的，故在这里一次性查完，比在每个使用点补短名可靠得多。
     */
    private static void checkImports(ModuleNode module, SourceUnit source) {
        for (ImportNode node : module.getImports()) {
            String name = node.getType() == null ? null : node.getType().getName();
            String hit = blocked(name);
            if (hit != null) {
                source.addError(new SyntaxException(
                        "沙箱拒绝：脚本不允许 import " + hit
                                + "（改用短名也绕不过：import 本身就在名单里，见 docs/15 §4）",
                        node.getLineNumber(), node.getColumnNumber()));
            }
        }
    }

    /**
     * 命中返回可读的禁用项，否则返回 {@code null}。
     *
     * <p>同时看**全限定名**与**末段简单名**：AST 里 {@code FileChannel.open(...)} 的接收者
     * 拿到的是 {@code java.nio.channels.FileChannel}。早先只拿它去比
     * {@link #BLOCKED_QUALIFIED}（一份列举）与 {@link #BLOCKED_PACKAGES}（包前缀），
     * 而 {@code FileChannel} 既不在列举里、包前缀也不匹配——于是整个漏掉。
     */
    static String blocked(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (BLOCKED_QUALIFIED.contains(name)) {
            return name;
        }
        // 末段简单名：java.nio.channels.FileChannel → FileChannel
        int dot = name.lastIndexOf('.');
        String simple = dot < 0 ? name : name.substring(dot + 1);
        if (BLOCKED_SIMPLE.contains(simple)) {
            return simple;
        }
        for (String prefix : BLOCKED_PACKAGES) {
            if (name.startsWith(prefix)) {
                return prefix + "*";
            }
        }
        return null;
    }

    private static final class Visitor extends CodeVisitorSupport {

        private final SourceUnit source;
        /** 本脚本的显式 import：短名 → 全限定名（用于把裸短名还原再查黑名单）。 */
        private final Map<String, String> imports;

        Visitor(SourceUnit source, Map<String, String> imports) {
            this.source = source;
            this.imports = imports;
        }

        @Override
        public void visitConstructorCallExpression(ConstructorCallExpression call) {
            check(resolve(call.getType().getName()), call);
            super.visitConstructorCallExpression(call);
        }

        @Override
        public void visitMethodCallExpression(MethodCallExpression call) {
            String owner = ownerName(call.getObjectExpression());
            if (owner != null) {
                check(resolve(owner), call);
            }
            // 方法名一并查：这是反射逃逸的唯一拦点。`"x".getClass().forName(...)`
            // 的接收者是字符串字面量，类名黑名单完全看不到它。
            checkMethod(call.getMethodAsString(), call);
            super.visitMethodCallExpression(call);
        }

        /** 命中禁用的**方法名**时报错（不论接收者）。 */
        private void checkMethod(String method, ASTNode node) {
            if (method == null || !BLOCKED_METHODS.contains(method)) {
                return;
            }
            // 按**为什么禁**给说法，而不是一律说"反射"：execute() 的问题是起进程，
            // invokeMethod/getMetaClass 才是反射与动态派发。说错原因会把人往错方向查。
            String why = PROCESS_METHODS.contains(method)
                    ? "会启动外部进程，等于把本机 shell 交给脚本"
                    : "反射与动态派发可绕过类名黑名单";
            source.addError(new SyntaxException(
                    "沙箱拒绝：脚本不允许调用 " + method + "()（" + why + "；"
                            + "造数脚本不需要它，取参数用 ctx.option()，见 docs/15 §4）",
                    node.getLineNumber(), node.getColumnNumber()));
        }

        /**
         * 取方法调用的「接收者」所指向的类名；取不到返回 {@code null}。
         *
         * <p>三种形态都要认：
         * <ul>
         *   <li>{@code ClassExpression} —— {@code System.exit()}；</li>
         *   <li>{@code PropertyExpression} —— 链式静态访问 {@code java.nio.channels.FileChannel.open()}。
         *       早先只认前两种，于是 {@code FileChannel.open} / {@code Paths.get} **整条漏掉**，
         *       实测能编译通过、属真实绕过。注意这里必须用 {@code getText()} 而不是
         *       {@code getPropertyAsString()}——后者对 {@code a.b.C} 这种点号路径返回 {@code null}
         *       （它只取「最后一段属性名」，而整个表达式在 AST 里是嵌套的 PropertyExpression）；</li>
         *   <li>{@code VariableExpression} —— 局部变量名。</li>
         * </ul>
         */
        private static String ownerName(Expression receiver) {
            if (receiver instanceof ClassExpression classExpression) {
                return classExpression.getType().getName();
            }
            if (receiver instanceof PropertyExpression property) {
                return property.getText();
            }
            if (receiver instanceof VariableExpression variable) {
                return variable.getName();
            }
            return null;
        }

        @Override
        public void visitVariableExpression(VariableExpression expression) {
            check(resolve(expression.getName()), expression);
            super.visitVariableExpression(expression);
        }

        @Override
        public void visitClassExpression(ClassExpression expression) {
            check(resolve(expression.getType().getName()), expression);
            super.visitClassExpression(expression);
        }

        /**
         * 把短名按本脚本的 import 还原成全限定名；没有对应 import 就原样返回。
         *
         * <p>AST 里 {@code new ServerSocket(0)} 的 {@code getType().getName()} 就是短名
         * {@code "ServerSocket"}——既不在 {@link #BLOCKED_SIMPLE} 里，也匹配不上
         * 任何包前缀。实测该写法（裸短名，不加 import 也能编译）能真的绑定端口，
         * 而当时的 check 与 run 全绿。
         *
         * <p>只有**点了号的**名字才需要查 import：{@code a.b.C} 已经是路径形式，
         * 而 {@code resolve} 会把 {@code foo.bar} 这种变量点号误判成短名 {@code bar}
         * ——那条路早已由 {@link #ownerName} 的 getText 分支处理，这里只管**裸标识符**。
         */
        private String resolve(String name) {
            if (name == null || name.indexOf('.') >= 0) {
                return name;
            }
            String fqn = imports.get(name);
            return fqn == null ? name : fqn;
        }

        /**
         * 拦属性形式的反射入口。
         *
         * <p>{@code this.class.classLoader} 不是方法调用（没有括号），
         * {@link #checkMethod} 拦不到；它是 PropertyExpression，走到这里。
         * 实测该形态能拿到 ClassLoader——虽不直接等于任意执行，但它是加载任意类的前置。
         */
        @Override
        public void visitPropertyExpression(PropertyExpression expression) {
            String property = expression.getProperty() instanceof
                    org.codehaus.groovy.ast.expr.ConstantExpression constant
                    ? String.valueOf(constant.getValue()) : null;
            if (property != null && BLOCKED_PROPERTIES.contains(property)) {
                source.addError(new SyntaxException(
                        "沙箱拒绝：脚本不允许访问 " + property + "（反射可绕过类名黑名单；"
                                + "造数脚本不需要它，见 docs/15 §4）",
                        expression.getLineNumber(), expression.getColumnNumber()));
            }
            super.visitPropertyExpression(expression);
        }

        private void check(String name, ASTNode node) {
            String hit = blocked(name);
            if (hit != null) {
                source.addError(new SyntaxException(
                        "沙箱拒绝：脚本不允许访问 " + hit + "（请改用内核提供的受控能力，见 docs/15 §4）",
                        node.getLineNumber(), node.getColumnNumber()));
            }
        }
    }
}
