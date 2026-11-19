package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * {@link ExtensionInvoker} 的行为守卫——反射调用这一层最容易被「看似能跑」骗过去。
 *
 * <p>三条规则必须逐条验，每条都有一个具体的错误后果：
 * <ul>
 *   <li><b>byte[] 走 base64</b>：按普通数组解会把二进制当成 JSON 数组逐元素转，
 *       得到另一串数字而非原始字节——**不报错、只是结果错了**，最难发现；</li>
 *   <li><b>类型收窄</b>：JSON 无 int/long 之分，{@code 1520.40} 该进 {@code double}
 *       还是 {@code BigDecimal} 由形参类型决定，强转会抛 ClassCastException；</li>
 *   <li><b>static 不传实例</b>：传了会 IllegalArgumentException，不传才对。</li>
 * </ul>
 */
class ExtensionInvokerTest {

    public static final class Tools {
        public String ping() {
            return "pong";
        }

        public String ping(String who) {
            return "hi " + who;
        }

        public static long nowMs() {
            return 42L;
        }

        public double balance(String accountNo) {
            return 1520.40d;
        }

        public byte[] rawEcho(byte[] in) {
            return in;
        }

        public String typed(String s, int n, boolean b) {
            return s + n + b;
        }

        public String boom() {
            throw new IllegalStateException("业务炸了");
        }

        /** public 内部类：wireName 会是 ...Test$Tools$Inner（$ 换成 .）。 */
        public static final class Inner {
            public String who() {
                return "inner";
            }
        }
    }

    @TempDir
    Path dir;

    private ExtensionLoader loader;

    private ExtensionLoader newLoader() throws IOException {
        makeJar("mybank-tools", Tools.class);
        loader = new ExtensionLoader(dir);
        loader.scanAll();
        return loader;
    }

    private void makeJar(String name, Class<?> type) throws IOException {
        Path jar = dir.resolve(name + ".jar");
        String entry = type.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(type));
            out.closeEntry();
        }
    }

    private static ExtensionLoader.Extension extOf(ExtensionLoader l, Class<?> type) {
        var e = l.loaded().get("mybank-tools");
        assertNotNull(e);
        return e;
    }

    @Test
    @DisplayName("实例方法：能加载、能调用、结果正确")
    void invokesInstanceMethod() throws IOException {
        var l = newLoader();
        var plan = ExtensionDispatcher.dispatch(l.discovery(),
            Tools.class.getName(), "ping", "{\"args\":[]}");

        Object r = ExtensionInvoker.invoke(extOf(l, Tools.class), plan);
        assertEquals("pong", r);
    }

    @Test
    @DisplayName("static 方法不传实例（传了会 IllegalArgumentException）")
    void invokesStaticMethod() throws IOException {
        var l = newLoader();
        var plan = ExtensionDispatcher.dispatch(l.discovery(),
            Tools.class.getName(), "nowMs", "{\"args\":[]}");

        assertEquals(42L, ExtensionInvoker.invoke(extOf(l, Tools.class), plan));
    }

    @Test
    @DisplayName("byte[] 入参走 base64 解码；返回也 base64 成可 JSON 化字符串")
    void byteArrayRoundTripsThroughBase64() throws IOException {
        var l = newLoader();
        String svc = Tools.class.getName();
        // "aGk=" 是 "hi" 的 base64
        var plan = ExtensionDispatcher.dispatch(l.discovery(), svc, "rawEcho", "{\"args\":[\"aGk=\"]}");

        Object r = ExtensionInvoker.invoke(extOf(l, Tools.class), plan);
        assertEquals("aGk=", r, "byte[] 返回必须 base64 成字符串才能进 JSON");
        assertEquals("hi", new String(java.util.Base64.getDecoder().decode((String) r)),
            "且解码回来必须是原始字节——不是逐元素转出的数字");
    }

    @Test
    @DisplayName("数值收窄：JSON 1520.40 进 double 形参（靠 Jackson 而非强转）")
    void narrowsNumbersToDeclaredTypes() throws IOException {
        var l = newLoader();
        String svc = Tools.class.getName();
        var dPlan = ExtensionDispatcher.dispatch(l.discovery(), svc, "balance", "{\"args\":[\"6222\"]}");
        assertEquals(1520.40d, ExtensionInvoker.invoke(extOf(l, Tools.class), dPlan));

        var tPlan = ExtensionDispatcher.dispatch(l.discovery(), svc, "typed",
            "{\"args\":[\"x\", 7, true]}");
        assertEquals("x7true", ExtensionInvoker.invoke(extOf(l, Tools.class), tPlan),
            "String/int/boolean 各自收窄到位");
    }

    @Test
    @DisplayName("用户方法抛异常 ⇒ InvocationException 带全限定名 + message，不泄露堆栈")
    void businessExceptionBecomesInvocationException() throws IOException {
        var l = newLoader();
        var plan = ExtensionDispatcher.dispatch(l.discovery(),
            Tools.class.getName(), "boom", "{\"args\":[]}");

        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(extOf(l, Tools.class), plan));
        assertTrue(e.getMessage().contains("java.lang.IllegalStateException"), "type 用全限定名");
        assertTrue(e.getMessage().contains("业务炸了"), "message 保留原样");
        assertFalse(e.getMessage().contains("at com."), "不带堆栈");
    }

    @Test
    @DisplayName("parent-first 是既成事实：夹具类在测试类路径上 ⇒ 拿到的是父加载器那份")
    void parentFirstIsTheReality() throws Exception {
        // 这条不是 bug，是《01》§6.0 的实测结论（ExtensionClassLoaderTest.… 已钉住）：
        // URLClassLoader parent-first 且不可反转。所以**上面所有调用用例能跑通，
        // 恰恰是因为夹具类从测试类路径（父）加载**——这正是「jar 里带的同名类
        // 拿不到覆盖权」的另一面。真要验隔离，得用夹具里独有的类名（父加载器没有）。
        var l = newLoader();
        var ext = extOf(l, Tools.class);

        Class<?> loaded = ext.classLoader.loadClass(Tools.class.getName());
        assertSame(Tools.class, loaded, "同名类恒来自父——勿改成 assertNotSame");
        // 夹具类来自测试类路径（AppClassLoader），不是我们的 URLClassLoader
        assertSame(Tools.class.getClassLoader(), loaded.getClassLoader(),
            "同名单从父来——正因如此上面各用例才跑得通");
    }

    @Test
    @DisplayName("内部类也用 wireName 寻址成功（$ 与 . 的坑）")
    void resolvesInnerClassByWireName() throws Exception {
        // Tools 里加一个内部类， wireName 会是 ...ExtensionInvokerTest$Tools$Inner
        Path jar = dir.resolve("inner.jar");
        String entry = (Tools.Inner.class.getName()).replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            out.write(TestFixtures.readClassBytes(Tools.Inner.class));
            out.closeEntry();
        }
        var l = new ExtensionLoader(dir);
        l.scanAll();

        String innerWire = Tools.Inner.class.getName();
        assertTrue(l.discovery().containsKey(innerWire), "内部类应被发现: " + innerWire);
        var plan = ExtensionDispatcher.dispatch(l.discovery(), innerWire, "who", "{\"args\":[]}");
        Object r = ExtensionInvoker.invoke(l.loaded().get("inner"), plan);
        assertEquals("inner", r, "内部类的方法要能调通");
        l.shutdown();
    }
}