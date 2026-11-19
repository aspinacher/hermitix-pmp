package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.testing.TestFixtures;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ExtensionInvoker 的错误路径补测（2026-11-17，solo 实测 32 行未覆盖）：
 * NoSuchService / NoSuchMethod(plan 与描述符两个形态) / ClassNotFound /
 * InstantiationFailed / void 返回 null / 全基本类型描述符分支。
 * 夹具与 ExtensionInvokerTest 同口径（临时 jar + 真实扫描 + dispatch 构造 Plan）。
 */
class ExtensionInvokerErrorTest {

    /** 无默认构造器的类：非静态方法调用应回 InstantiationFailed。 */
    public static class NoDefault {
        public NoDefault(int mustPass) {
        }

        public String m() {
            return "never";
        }
    }

    /** 带 static void 方法（toWire(null) 路径）与全基本类型形参的类。 */
    public static class More {
        public static void sink() {
        }

        public String allPrimitives(byte b, char c, short s, long l, float f, double d, int[] arr) {
            return b + "" + c + "" + s + "" + l + "" + f + "" + d + "" + arr.length;
        }
    }

    @TempDir
    Path dir;

    private void makeJar(String name, Class<?>... types) throws IOException {
        Path jar = dir.resolve(name + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Class<?> type : types) {
                String entry = type.getName().replace('.', '/') + ".class";
                out.putNextEntry(new JarEntry(entry));
                out.write(TestFixtures.readClassBytes(type));
                out.closeEntry();
            }
        }
    }

    private ExtensionLoader newLoader(String jarName) throws IOException {
        var l = new ExtensionLoader(dir);
        l.scanAll();
        return l;
    }

    private ExtensionLoader.Extension extOf(ExtensionLoader l, String jarName) {
        var e = l.loaded().get(jarName);
        assertNotNull(e, "扩展应已加载: " + jarName);
        return e;
    }

    @Test
    @DisplayName("NoSuchService：plan 指向不存在的服务")
    void noSuchService() throws IOException {
        makeJar("tools", ExtensionInvokerTest.Tools.class);
        var l = newLoader("tools");
        var plan = new ExtensionDispatcher.Plan("no-such-service", "ping", List.of());
        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(extOf(l, "tools"), plan));
        assertTrue(e.getMessage().contains("NoSuchService"), e.getMessage());
        assertTrue(e.getMessage().contains("no-such-service"), e.getMessage());
    }

    @Test
    @DisplayName("NoSuchMethod：服务在但方法不在（api 层查不到）")
    void noSuchMethodInPlan() throws IOException {
        makeJar("tools", ExtensionInvokerTest.Tools.class);
        var l = newLoader("tools");
        var plan = new ExtensionDispatcher.Plan(
            ExtensionInvokerTest.Tools.class.getName(), "no-such-method", List.of());
        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(extOf(l, "tools"), plan));
        assertTrue(e.getMessage().contains("NoSuchMethod"), e.getMessage());
    }

    @Test
    @DisplayName("ClassNotFound：synthetic api 指向装载不到的内部名")
    void classNotFoundFromBogusInternalName() {
        String wire = "ghost";
        var api = new ExtensionScanner.ExtensionApi(wire, "com/ghost/Nope",
            List.of(new ExtensionScanner.MethodInfo("any", "()V", true)));
        var ext = new ExtensionLoader.Extension(wire,
            ExtensionInvokerTest.Tools.class.getClassLoader(),
            java.util.Map.of(wire, api));
        var plan = new ExtensionDispatcher.Plan(wire, "any", List.of());
        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(ext, plan));
        assertTrue(e.getMessage().contains("ClassNotFound"), e.getMessage());
    }

    @Test
    @DisplayName("NoSuchMethod：MethodInfo 在表里但类上没有该方法（描述符形态）")
    void noSuchMethodByDescriptor() {
        String wire = ExtensionInvokerTest.Tools.class.getName();
        var api = new ExtensionScanner.ExtensionApi(wire,
            wire.replace('.', '/'),
            List.of(new ExtensionScanner.MethodInfo("ghostMethod", "()V", true)));
        var ext = new ExtensionLoader.Extension(wire,
            ExtensionInvokerTest.Tools.class.getClassLoader(),
            java.util.Map.of(wire, api));
        var plan = new ExtensionDispatcher.Plan(wire, "ghostMethod", List.of());
        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(ext, plan));
        assertTrue(e.getMessage().contains("ghostMethod()V"), e.getMessage());
    }

    @Test
    @DisplayName("InstantiationFailed：非静态方法 + 无默认构造器")
    void instantiationFailed() throws IOException {
        makeJar("nodefault", NoDefault.class);
        var l = newLoader("nodefault");
        var plan = new ExtensionDispatcher.Plan(
            NoDefault.class.getName(), "m", List.of());
        var e = assertThrows(ExtensionInvoker.InvocationException.class,
            () -> ExtensionInvoker.invoke(extOf(l, "nodefault"), plan));
        assertTrue(e.getMessage().contains("InstantiationFailed"), e.getMessage());
    }

    @Test
    @DisplayName("void 方法：toWire(null) ⇒ invoke 返回 null")
    void voidMethodReturnsNull() throws IOException {
        makeJar("more", More.class);
        var l = newLoader("more");
        var plan = new ExtensionDispatcher.Plan(
            More.class.getName(), "sink", List.of());
        assertNull(ExtensionInvoker.invoke(extOf(l, "more"), plan),
            "void 方法应返回 null（可 JSON 化）");
    }

    @Test
    @DisplayName("全基本类型形参：descriptorOf 各分支 + Jackson 收窄")
    void allPrimitiveDescriptors() throws IOException {
        makeJar("more", More.class);
        var l = newLoader("more");
        var plan = new ExtensionDispatcher.Plan(
            More.class.getName(), "allPrimitives",
            List.of(1, "A", 2, 3, "1.5", "2.5", java.util.List.of(9)));
        Object r = ExtensionInvoker.invoke(extOf(l, "more"), plan);
        assertEquals("1A231.52.51", r, "全基本类型收窄到位");
    }
}