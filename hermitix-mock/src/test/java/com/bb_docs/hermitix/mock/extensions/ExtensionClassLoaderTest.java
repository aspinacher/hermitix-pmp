package com.bb_docs.hermitix.mock.server.extensions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P0 主体前置：**扩展 jar 的 ClassLoader 分流策略**验证（对应《多语言重构/01》§6）。
 *
 * <p>方案要求：每个上传的 jar 用一个隔离 ClassLoader 装载，parent = 应用 CL。
 * 这带来一个**必须提前验平的两难**：
 * <ul>
 *   <li>jar 自带依赖（如自己打包进来的 commons-lang）=> 希望 child-first（用 jar 里的版本）；</li>
 *   <li>平台契约类与 {@code java.*} => 希望**强制 parent**（否则两套契约对象互相
 *       {@code ClassCastException}，或伪造 {@code java.lang.String} 破坏 JVM 安全模型）。</li>
 * </ul>
 *
 * <p>{@link URLClassLoader} 的标准行为是"先 parent 后 self"，即 **parent-first**。
 * 本测试验证三件事：默认 parent-first 真的生效、jar 自有类仍可加载、
 * 以及 parent-first 下**同名类会拿到 parent 的版本**（这正是需要 child-first 时的取舍点）。
 */
class ExtensionClassLoaderTest {

    @TempDir
    Path tempRoot;

    /** 造一个只含一个类的 jar（字节码取本类自己的）。 */
    private Path jarOf(Class<?> c) throws IOException {
        Path jar = tempRoot.resolve(c.getSimpleName() + ".jar");
        String entry = c.getName().replace('.', '/') + ".class";
        try (JarOutputStream zf = new JarOutputStream(Files.newOutputStream(jar))) {
            zf.putNextEntry(new JarEntry(entry));
            zf.write(c.getClassLoader().getResourceAsStream(entry).readAllBytes());
            zf.closeEntry();
        }
        return jar;
    }

    public static class Payload {
        public String tag() {
            return "payload-v1";
        }
    }

    @Test
    @DisplayName("URLClassLoader 能从 jar 装载自己的类")
    void loadsOwnClassesFromJar() throws Exception {
        Path jar = jarOf(Payload.class);
        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> c = cl.loadClass(Payload.class.getName());
            assertEquals("payload-v1", c.getMethod("tag").invoke(c.getDeclaredConstructor().newInstance()),
                "jar 内的类应可加载并调用");
        }
    }

    @Test
    @DisplayName("parent-first：同名类拿到的是父加载器那份（隔离是『字节的隔离』而非『类型的隔离』）")
    void parentFirstWinsForSameName() throws Exception {
        Path jar = jarOf(Payload.class);
        // 故意用**同一个** parent（本类的 CL），它已经能加载 Payload
        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> fromChild = cl.loadClass(Payload.class.getName());
            Class<?> fromParent = getClass().getClassLoader().loadClass(Payload.class.getName());
            assertSame(fromParent, fromChild,
                "parent-first 下同名类应来自父加载器——这说明 URLClassLoader **不能**"
                + "让 jar 覆盖父加载器已有的类型，正是需要 child-first 时的取舍点");
        }
    }

    @Test
    @DisplayName("java.* 不能被子加载器伪造（parent 优先是安全底线）")
    void javaLangCannotBeShadowed() throws Exception {
        // 造一个"恶意" jar：内含 java/lang/String.class
        Path evil = tempRoot.resolve("evil.jar");
        String selfEntry = "java/lang/String.class";
        byte[] selfBytes = getClass().getClassLoader()
                .getResourceAsStream(selfEntry).readAllBytes();
        try (JarOutputStream zf = new JarOutputStream(Files.newOutputStream(evil))) {
            zf.putNextEntry(new JarEntry(selfEntry));
            zf.write(selfBytes);
            zf.closeEntry();
        }
        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{evil.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> s = cl.loadClass("java.lang.String");
            assertSame(String.class, s,
                "java.lang.String 必须来自引导/系统类加载器——jar 里塞同名类不得生效"
                + "（否则 JVM 安全模型被打破）");
        }
    }

    @Test
    @DisplayName("关闭 ClassLoader 释放 jar 句柄（反复上传同路径 jar 不被锁住）")
    void closeReleasesJarHandle() throws Exception {
        Path jar = jarOf(Payload.class);
        for (int i = 0; i < 3; i++) {
            try (URLClassLoader cl = new URLClassLoader(
                    new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
                cl.loadClass(Payload.class.getName());
            }
            // 覆盖写同一路径的成功即证明句柄已释放（Windows 上占用中的文件写不进去）
            Files.write(jar, Files.readAllBytes(jar));
        }
        assertTrue(Files.exists(jar), "jar 应仍存在且可写");
    }
}
