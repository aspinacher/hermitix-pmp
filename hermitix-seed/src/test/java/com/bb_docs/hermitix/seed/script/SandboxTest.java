package com.bb_docs.hermitix.seed.script;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 脚本沙箱：编译期拒绝危险构造（见 docs/15 §4）。 */
class SandboxTest {

    private static Path script(Path dir, String body) throws Exception {
        Path file = dir.resolve("s.groovy");
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return file;
    }

    private static boolean mentions(Throwable e, String text) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static void assertBlocked(Path file) {
        assertBlocked(file, "应被沙箱拒绝");
    }

    private static void assertBlocked(Path file, String message) {
        Exception e = assertThrows(Exception.class, () -> new ScriptLoader().load(file));
        assertTrue(mentions(e, "沙箱拒绝"), () -> message + "，实际：" + e);
    }

    @Test
    void normalScriptStillLoads(@TempDir Path dir) throws Exception {
        Path file = script(dir, """
                dict("等级") {
                    from "inline"
                    values "金卡", "银卡"
                }
                dataset("订单") {
                    rows 1
                    field "orderNo", type: "seq", prefix: "OD", width: 4
                    field "等级", type: "dict", dict: "等级"
                }
                """);
        assertEquals(1, new ScriptLoader().load(file).entities().size(), "正常脚本不应被误伤");
    }

    @Test
    void blocksFileAccess(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                import java.io.File
                dataset("x") { rows 1 }
                new File("x")
                """));
    }

    @Test
    void blocksFullyQualifiedFileAccess(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                new java.io.File("x")
                """));
    }

    @Test
    void blocksSystemAccess(@TempDir Path dir) throws Exception {
        // 用 currentTimeMillis 代表 System 访问，避免万一未拦到时真的调用 System.exit
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                System.currentTimeMillis()
                """));
    }

    @Test
    void blocksRuntimeAndProcess(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                Runtime.getRuntime()
                """));
    }

    @Test
    void blocksReflectionAndDynamicLoading(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                Class.forName("java.lang.String")
                """));
    }

    @Test
    void blockComesFromSandbox(@TempDir Path dir) throws Exception {
        Path file = script(dir, """
                import java.io.File
                dataset("x") { rows 1 }
                new File("x")
                """);
        assertBlocked(file);
        // 关掉沙箱后同一脚本可以编译（证明拦截确实来自沙箱，而非语法错误）
        assertDoesNotThrow(() -> new ScriptLoader(false).load(file));
    }

    // ---- 间接引用：类名不写在字面量里 ----

    /**
     * 反射逃逸：类名藏在**字符串字面量**里，类名黑名单完全看不见。
     *
     * <p>既有 {@link #blocksReflectionAndDynamicLoading} 用的是
     * {@code Class.forName(...)}——{@code Class} 是字面标识符，黑名单能认。
     * 而实测能用的是 {@code "x".getClass().forName("java.lang.Runtime")
     * .getMethod("getRuntime").invoke(null)}：接收者是字符串，整条链上一个危险类名
     * 都没出现在 AST 里。该载荷曾通过 {@code check} 并真的执行 {@code cmd /c} 落盘。
     *
     * <p>修法不是继续堆类名，而是拦**动作**：凡能拿到 Class/ClassLoader/Method 或
     * 调用它们的方法名，一律禁。合法造数脚本不需要反射。
     */
    @Test
    void blocksReflectionViaStringReceiver(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                "seed".getClass().forName("java.lang.Runtime")
                """));
    }

    @Test
    void blocksFullReflectionChainToRuntimeExec(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def rt = "x".getClass().forName("java.lang.Runtime")
                        .getMethod("getRuntime").invoke(null)
                rt.exec("cmd /c echo PWNED")
                """));
    }

    /** {@code this.class.classLoader} 是属性不是方法，得单独拦。 */
    @Test
    void blocksClassLoaderPropertyAccess(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def loader = this.class.classLoader
                """));
    }

    /** 拿 Class 对象本身也禁：它是反射链的第一步。 */
    @Test
    void blocksGetClassOnAnyReceiver(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def c = 123.getClass()
                """));
    }

    /** metaClass 是 Groovy 侧的动态入口，同样禁。 */
    @Test
    void blocksMetaClassAccess(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                "x".metaClass
                """));
    }


    /**
     * 类名来自**变量**也要拦。
     *
     * <p>沙箱查的是 AST 里的类名节点；若只匹配字面量构造调用，
     * {@code def c = "..."; Class.forName(c)} 这种换名手法就能绕开。
     */
    @Test
    void blocksClassNameHeldInVariable(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def c = "java.lang.Runtime"
                Class.forName(c)
                """));
    }

    @Test
    void blocksClassNameBuiltByConcatenation(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                Class.forName("java.lang." + "Runtime")
                """));
    }

    @Test
    void blocksClassNameInGString(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def s = "java.lang.Runtime"
                Class.forName("$s")
                """));
    }

    @Test
    void blocksConstructionInsideClosure(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def f = { new java.io.File("x") }
                f()
                """));
    }

    @Test
    void blocksThread(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                new java.lang.Thread()
                """));
    }

    /**
     * 静态工厂方法也要拦。
     *
     * <p>{@code FileChannel.open} / {@code Path.of} 不是 {@code new}，
     * 走的是「方法调用的接收者是类」这条线——与 {@code System.currentTimeMillis()} 同理。
     */
    @Test
    void blocksFileChannelOpen(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                java.nio.channels.FileChannel.open(java.nio.file.Path.of("x"))
                """));
    }

    /**
     * {@code blocked} 的判定表：**末段简单名**也要参与匹配。
     *
     * <p>{@code FileChannel.open(...)} 在 AST 里拿到的是全限定名
     * {@code java.nio.channels.FileChannel}——既不在 {@code BLOCKED_QUALIFIED} 列举里，
     * 也不是 {@code java.io.} / {@code java.nio.file.} 等包前缀，早先因此整条漏掉。
     */
    @Test
    void blockedMatchesLastSegmentToo() {
        // 全限定名直接命中列举
        assertEquals("java.io.File", SandboxCustomizer.blocked("java.io.File"));
        assertEquals("java.lang.Runtime", SandboxCustomizer.blocked("java.lang.Runtime"));
        // 末段简单名兜底：用一个**不在列举里**、但末段命中 BLOCKED_SIMPLE 的路径来验
        assertEquals("File", SandboxCustomizer.blocked("some.other.File"));
        assertEquals("Socket", SandboxCustomizer.blocked("javax.nio.channels.SocketChannel".replace("SocketChannel", "Socket")));
        // 不该被拦的：末段也不在名单里
        // 注意：java.nio.channels.SocketChannel 2026-11-10 起**应该**被拦
        // （它能开网络通道，与同包的 FileChannel 同用途，只列一个等于留后门）。
        // 它同时命中 BLOCKED_SIMPLE 与包前缀，而 blocked() 先查简单名，
        // 故返回简单名——这正说明它不会被漏掉。
        assertEquals("SocketChannel",
                SandboxCustomizer.blocked("java.nio.channels.SocketChannel"));
        assertNull(SandboxCustomizer.blocked("java.math.BigDecimal"));
        assertNull(SandboxCustomizer.blocked("java.util.ArrayList"));
        assertNull(SandboxCustomizer.blocked("java.time.LocalDate"));
        // 包前缀命中
        assertEquals("java.io.*", SandboxCustomizer.blocked("java.io.Whatever"));
        assertEquals("java.net.*", SandboxCustomizer.blocked("java.net.http.HttpClient"));
        // 不该被拦的
        assertNull(SandboxCustomizer.blocked("java.math.BigDecimal"));
        assertNull(SandboxCustomizer.blocked("com.bb_docs.hermitix.seed.spi.Generator"));
        assertNull(SandboxCustomizer.blocked(""));
        assertNull(SandboxCustomizer.blocked(null));
    }

    /**
     * Groovy 动态派发与**外部进程**两条逃逸路径（2026-11-10 实测发现并修复）。
     *
     * <p>这三类都**不在**类名黑名单里——接收者上没有危险类名，甚至整条链上都没有：
     * <ul>
     *   <li>{@code "x".invokeMethod("toString", null)}：对任意接收者调任意方法；</li>
     *   <li>{@code x.getMetaClass()}：拿到 {@code groovy.lang.MetaClass} 后同样畅通；</li>
     *   <li>{@code "whoami".execute()}：**真的起了进程**——实测返回了本机用户名，
     *       而当时的 {@code check} 与 {@code run} 全绿。这是「脚本逃逸执行系统命令」
     *       的完整路径，比反射更直接、危害更大。</li>
     * </ul>
     *
     * <p>CLAUDE.md 硬约束 1 说「新增高危 API 要同时补进黑名单」——这三条就是漏补的实例。
     * 记在这里，是因为**沙箱漏一个洞不会有任何测试自然变红**：它只会静默失效。
     */
    @Test
    void blocksGroovyDynamicDispatch(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def y = "a".invokeMethod("toString", null)
                """));
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def y = "a".getMetaClass()
                """));
    }

    /** {@code String.execute()} 起外部进程——沙箱最严重的一类逃逸。 */
    @Test
    void blocksProcessExecutionViaGroovyStringExecute(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1 }
                def p = "whoami".execute()
                p.waitFor()
                """));
        // 报错要说清是「起进程」，别笼统说成反射——说错原因会把人往错方向查
        Path file = script(dir, """
                dataset("x") { rows 1 }
                "whoami".execute()
                """);
        Exception e = assertThrows(Exception.class, () -> new ScriptLoader().load(file));
        assertTrue(mentions(e, "execute") && mentions(e, "进程"), () -> "实际：" + e);
    }

    /**
     * 反证：常用的集合操作不许被误伤。
     *
     * <p>补黑名单时最容易犯的错就是把 {@code run}/{@code start}/{@code eachLine} 这类
     * **通用名**一起收进来——合法脚本里的闭包天天在用。这条钉住边界。
     */
    @Test
    void benignCollectionMethodsStillAllowed(@TempDir Path dir) throws Exception {
        Path file = script(dir, """
                dataset("x") { rows 1 }
                def xs = [1, 2, 3]
                xs.forEach { println it }
                def ys = xs.collect { it * 2 }
                """);
        assertEquals(1, new ScriptLoader().load(file).entities().size(), "集合操作不该被误伤");
    }

    /**
     * **import 本身就是逃逸面**——这是 2026-11-10 第二轮才发现的结构性缺口。
     *
     * <p>包前缀规则只能匹配**全限定名**：{@code new java.net.ServerSocket(0)} 会被拦，
     * 但 {@code import java.net.ServerSocket} 之后再写短名 {@code new ServerSocket(0)}
     * 就完全通行——AST 里只有短名，既不在 {@code BLOCKED_SIMPLE} 里，也没有前缀可匹配。
     * {@code URL}/{@code Socket} 看着被拦住，只是恰好被单独列了，同包的其它类一个都没列。
     *
     * <p>实测用该手法通行且**真的能用**的：{@code ServerSocket}（绑定了真实端口）、
     * {@code DatagramSocket}、{@code InetAddress}、{@code ProxySelector}、
     * {@code NetworkInterface}、{@code java.nio.channels.SocketChannel}。
     */
    @Test
    void importOfBlockedPackageIsRejected(@TempDir Path dir) throws Exception {
        for (String imp : List.of(
                "import java.net.ServerSocket",
                "import java.net.DatagramSocket",
                "import java.net.InetAddress",
                "import java.net.ProxySelector",
                "import java.net.NetworkInterface",
                "import java.nio.channels.SocketChannel",
                "import java.io.FileInputStream",
                "import groovy.lang.GroovyClassLoader")) {
            assertBlocked(script(dir, imp + "\ndataset(\"x\") { rows 1 }\n"),
                    "import " + imp + " 应被拒");
        }
    }

    /** 反证：合法 import 不能因为这道检查被误伤（否则用户什么都干不了）。 */
    @Test
    void benignImportsStillAllowed(@TempDir Path dir) throws Exception {
        for (String imp : List.of(
                "import java.util.ArrayList",
                "import java.time.LocalDate",
                "import java.math.BigDecimal",
                "import groovy.transform.CompileStatic")) {
            Path file = script(dir, imp + "\ndataset(\"x\") { rows 1 }\n");
            assertEquals(1, new ScriptLoader().load(file).entities().size(),
                    imp + " 是合法 import，不该被拒");
        }
    }

    /** import 被拒时要说清「改成短名也绕不过」——这正是使用者会试的下一条路。 */
    @Test
    void blockedImportMessageExplainsAliasing(@TempDir Path dir) throws Exception {
        Path file = script(dir, "import java.net.ServerSocket\ndataset(\"x\") { rows 1 }\n");
        Exception e = assertThrows(Exception.class, () -> new ScriptLoader().load(file));
        assertTrue(mentions(e, "import") && mentions(e, "短名"), () -> "实际：" + e);
    }

    /**
     * 端到端兜底：ServerSocket 曾**真的绑定过端口**（实测 BOUND_PORT=64550），
     * 而当时的 check 与 run 全绿。带 import 的写法已由 import 检查拦下；
     * 裸短名则靠 {@code BLOCKED_SIMPLE}（Groovy 允许 AST 期只出现短名的写法，
     * import 表还原不了它，只能直接列名）。
     */
    @Test
    void serverSocketCannotBindPort(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                import java.net.ServerSocket
                dataset("x") { rows 1 }
                def s = new ServerSocket(0)
                println s.getLocalPort()
                """));
    }

    /**
     * **custom 逃生舱闭包内的危险载荷必须被拦**（MDU-11 断言先行，CLAUDE.md 硬约束 1）。
     *
     * <p>逃生舱让用户写 Groovy 闭包做字段运算；沙箱此前只被脚本体（顶层语句）
     * 的用例覆盖过，闭包体这条新执行面必须单独钉住——载荷藏在闭包里 AST 位置
     * 不同，规则若只对顶层生效，脚本照常加载而载荷静默可跑。三条各配一条：
     * 反射逃逸、动态派发、起进程。
     */
    @Test
    void customClosureCannotEscapeSandbox(@TempDir Path dir) throws Exception {
        assertBlocked(script(dir, """
                dataset("x") { rows 1
                    field "a", type: "custom", generate: { f ->
                        "x".getClass().forName("java.lang.Runtime")
                            .getMethod("getRuntime").invoke(null)
                    }
                }
                """), "custom 闭包里的反射逃逸应被沙箱拒绝");

        assertBlocked(script(dir, """
                dataset("x") { rows 1
                    field "a", type: "custom", generate: { f ->
                        "a".invokeMethod("toString", null)
                    }
                }
                """), "custom 闭包里的动态派发应被沙箱拒绝");

        assertBlocked(script(dir, """
                dataset("x") { rows 1
                    field "a", type: "custom", generate: { f ->
                        "whoami".execute()
                    }
                }
                """), "custom 闭包里的起进程应被沙箱拒绝");
    }
}
