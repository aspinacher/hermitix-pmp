package com.bb_docs.hermitix.mock.server.extensions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「jar → gRPC/HTTP 服务化」的承重前提验证（对应《多语言重构/01-统一服务化层》§13）。
 *
 * <p>方案成立依赖三件事，这里逐条验：
 * <ol>
 *   <li>**ASM 读 jar 内 class 的元数据可行**——方法名、描述符、返回/入参类型都能拿到，
 *       这是 {@code /__api} 自描述的数据来源；</li>
 *   <li>**只读元数据不触发 {@code <clinit>}、不实例化**——这是"坏包就地失败、
 *       旧服务毫发无损"的前提（若扫一遍就把用户类的静态代码块跑了，恶意 jar 在上线前
 *       就已造成破坏）；</li>
 *   <li>**public/private 可区分**——只暴露 public 的契约基础。</li>
 * </ol>
 *
 * <p>第 2 条用"副作用证据"证明：被测 class 的静态块会置一个进程级标志，
 * 扫描前后该标志必须始终为 false。
 */
class AsmScanPremiseTest {

    @TempDir
    Path tempRoot;

    /** 静态块有副作用（置进程级标志）的类——ASM 扫描它绝不能触发这个块。 */
    public static final boolean[] CLINIT_RAN = {false};

    public static class SideEffect {
        static {
            CLINIT_RAN[0] = true;
        }

        public static String ping() {
            return "pong";
        }

        public double balance(String accountNo) {
            return 1520.40;
        }

        private String hidden() {
            return "不应暴露";
        }

        public byte[] rawEcho(byte[] in) {
            return in;
        }
    }

    /** 把源 class 打成 jar（等价于"用户上传的扩展 jar"）。 */
    private Path jarOf(Class<?> c) throws IOException {
        Path jar = tempRoot.resolve(c.getSimpleName() + ".jar");
        String entryName = c.getName().replace('.', '/') + ".class";
        try (JarOutputStream zf = new JarOutputStream(Files.newOutputStream(jar))) {
            zf.putNextEntry(new JarEntry(entryName));
            zf.write(c.getClassLoader().getResourceAsStream(entryName).readAllBytes());
            zf.closeEntry();
        }
        return jar;
    }

    /** ASM 只读元数据：返回 [方法名, 描述符, 是否 public]。 */
    private List<String[]> scanMetaData(Path jar) throws IOException {
        List<String[]> out = new ArrayList<>();
        try (var zf = new java.util.jar.JarFile(jar.toFile())) {
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                if (!e.getName().endsWith(".class")) {
                    continue;
                }
                ClassReader cr = new ClassReader(zf.getInputStream(e));
                cr.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int access, String name, String desc,
                                                     String sig, String[] ex) {
                        boolean isPublic = (access & Opcodes.ACC_PUBLIC) != 0;
                        out.add(new String[]{name, desc, String.valueOf(isPublic)});
                        return null;
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        }
        return out;
    }

    @Test
    @DisplayName("ASM 拿得到方法名+描述符+/__api 需要的类型信息")
    void asmExtractsMethodMetadata() throws IOException {
        List<String[]> meta = scanMetaData(jarOf(SideEffect.class));
        assertFalse(meta.isEmpty(), "应扫到方法");

        var byName = new java.util.HashMap<String, String>();
        for (String[] m : meta) {
            byName.put(m[0], m[1]);
        }
        assertEquals("()Ljava/lang/String;", byName.get("ping"), "无参方法描述符");
        assertEquals("(Ljava/lang/String;)D", byName.get("balance"), "入参类型+返回类型");
        assertEquals("([B)[B", byName.get("rawEcho"), "byte[] 描述符——/__api 据此映射 base64");
        assertTrue(byName.containsKey("hidden"), "private 方法也应扫到（供过滤用），漏了就没法排除");
    }

    @Test
    @DisplayName("只读元数据不触发 <clinit>——坏包不会在装载前就跑起来")
    void asmScanDoesNotRunClinit() throws IOException {
        CLINIT_RAN[0] = false;
        List<String[]> meta = scanMetaData(jarOf(SideEffect.class));
        assertFalse(meta.isEmpty(), "应扫到方法");
        assertFalse(CLINIT_RAN[0],
            "静态块竟被执行了——那用户 jar 的静态副作用会在「发现阶段」就发生，"
            + "坏包就地失败的前提不成立（这是服务化方案最要紧的一条）");
    }

    @Test
    @DisplayName("public/private 可区分：只暴露 public 是可行的")
    void asmDistinguishesPublicFromPrivate() throws IOException {
        List<String[]> meta = scanMetaData(jarOf(SideEffect.class));
        var visibility = new java.util.HashMap<String, Boolean>();
        for (String[] m : meta) {
            visibility.put(m[0], Boolean.parseBoolean(m[2]));
        }
        assertTrue(visibility.get("ping"), "public static 方法应标记 public");
        assertTrue(visibility.get("balance"), "public 实例方法应标记 public");
        assertFalse(visibility.get("hidden"), "private 方法必须能识别出来，否则会被误暴露");
    }
}
