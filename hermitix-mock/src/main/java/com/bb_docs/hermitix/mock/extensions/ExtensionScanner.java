package com.bb_docs.hermitix.mock.server.extensions;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 扩展 jar 的「发现」：只读 class 字节码元数据，**不加载类、不触发 {@code <clinit>}**。
 *
 * <p>这是《多语言重构/01》§3.1 的落地。为什么用 ASM 而不是反射：反射要先把类加载进来，
 * 而加载就会执行静态代码块——用户 jar 的静态副作用会在「发现阶段」发生，
 * 那「坏包就地失败、旧服务毫发无损」的前提就不成立了。ASM 只解字节码，
 * 已由 {@code AsmScanPremiseTest.asmScanDoesNotRunClinit} 用副作用证据证明。
 *
 * <p>暴露规则只有一条主线：**public 且不是 {@code Object} 自带方法**（本类只扫被加载 jar
 * 自身声明的类，天然不涉及 {@code Object} 的 11 个方法）。private / protected / 包私有不暴露。
 *
 * <p>调用方（{@code ExtensionLoader}）负责遍历 jar 条目；本类只管「一个 class 是什么」。
 * 任何非法字节码都只返回 {@code null}（由调用方走坏包路径），**不抛出**。
 */
public final class ExtensionScanner {

    private ExtensionScanner() {
    }

    /** 一个可暴露方法：JVM 原名 + 描述符 + 是否 static（static 方法调用时不需要实例）。 */
    public record MethodInfo(String name, String descriptor, boolean isStatic) {
    }

    /**
     * 一个可暴露类。
     *
     * @param wireName    点分全限定名（{@code com/mybank/Tools} → {@code com.mybank.Tools}），
     *                    HTTP 前缀与 {@code /__api} 的 service 名都用它。**内部类也按契约
     *                    用 {@code .} 分隔**（{@code Outer.Inner}）——JVM 的 {@code $}
     *                    不上 wire。
     * @param internalName JVM 内部名（{@code com/mybank/Outer$Inner}），{@link Class#forName}
     *                    要的就是它。与 {@code wireName} 的差别只在内部类的分隔符，
     *                    所以**两个都要留着**：一个对外、一个对内。
     * @param methodInfos 该类自身声明的 public 方法，按 (name, descriptor) 排序保证输出确定
     */
    public record ExtensionApi(String wireName, String internalName, List<MethodInfo> methodInfos) {
    }

    /**
     * 扫一个 class。
     *
     * @param classPath jar 内的条目路径（如 {@code com/mybank/Tools.class}），仅用于日志与定位
     * @return 可暴露的类；字节码非法、类名与路径不符、无 public 方法时返回 {@code null}
     */
    public static ExtensionApi scan(byte[] classBytes, String classPath) {
        String readerName;
        List<MethodInfo> found = new ArrayList<>();
        try {
            ClassReader reader = new ClassReader(classBytes);
            readerName = reader.getClassName();
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    // 构造器与静态块不是业务方法；synthetic / bridge 是编译器生成的，不暴露
                    if ("<init>".equals(name) || "<clinit>".equals(name)
                        || (access & Opcodes.ACC_SYNTHETIC) != 0
                        || (access & Opcodes.ACC_BRIDGE) != 0) {
                        return null;
                    }
                    if ((access & Opcodes.ACC_PUBLIC) == 0) {
                        return null;
                    }
                    // 方法名含 . ; [ / 在 JVM 规范里本就非法（ASM 解不出来），到这里必是坏字节码
                    if (name.indexOf('.') >= 0 || name.indexOf(';') >= 0
                        || name.indexOf('[') >= 0 || name.indexOf('/') >= 0) {
                        throw new IllegalArgumentException("非法方法名: " + name);
                    }
                    found.add(new MethodInfo(name, descriptor, (access & Opcodes.ACC_STATIC) != 0));
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException bad) {
            // 坏字节码（截断 / 常量池损坏 / 类名对不上）：调用方走坏包路径，旧服务继续服务。
            // ASM 对畸形输入抛的是 IllegalArgumentException / ArrayIndexOutOfBounds 等
            // RuntimeException 子类，一并收住；IOException 不会由 ClassReader(byte[]) 抛出。
            return null;
        }

        String expected = classPath.endsWith(".class")
            ? classPath.substring(0, classPath.length() - ".class".length()) : classPath;
        if (!readerName.equals(expected)) {
            return null;
        }
        if (found.isEmpty()) {
            return null;
        }
        // **(name, descriptor) 排序是整个 wire 契约稳定性的源头**：重载编号（_2/_3）
        // 由这个顺序决定，所以它必须在最早的环节定死。下游 ExtensionApiDescriptor
        // 只消费不再排；ExtensionScannerTest.orderingSurvivesSourceReordering 守这条。
        found.sort(Comparator.comparing(MethodInfo::name).thenComparing(MethodInfo::descriptor));
        // 两个名字都给：wireName 对外（内部类用 .），internalName 对内（Class.forName 要 /+$）
        return new ExtensionApi(readerName.replace('/', '.'), readerName, List.copyOf(found));
    }

    /** 便捷重载：从文件读字节码后扫描。 */
    public static ExtensionApi scan(Path classFile, String classPath) throws IOException {
        return scan(Files.readAllBytes(classFile), classPath);
    }
}
