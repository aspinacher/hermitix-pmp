package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.objectweb.asm.Type;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * 反射调用扩展 jar 的方法（{@link ExtensionDispatcher} 的下一步）。
 *
 * <p>职责就两件事：**把 JSON 实参转成 Java 形参类型**、**调用**。
 * 前者是纯技术活但有几点必须交代清楚，否则会静默产出错误结果：
 *
 * <ul>
 *   <li>**{@code byte[]} 走 base64**——契约规定 {@code "[B"} 表示 base64（《01》§4、
 *       《02》§1.1）。若按普通数组解，二进制会被当成 JSON 数组逐元素转，得到的是
 *       另一串数字而非原始字节；反过来 Java 侧返回的 {@code byte[]} 也必须 base64 后
 *       才能进 JSON。见 {@link #toWire}。</li>
 *   <li>**数值收窄靠 Jackson 的类型树**：JSON 没有 int/long 之分，{@code 1520.40} 该进
 *       {@code double} 还是 {@code BigDecimal} 由形参类型决定——所以先转成 {@link JsonNode}
 *       再按形参 {@link Class} 收窄，而不是直接强转（强转在 {@code Integer<-Double} 时抛
 *       {@link ClassCastException}，而 Jackson 能正确截断/装箱）。</li>
 *   <li>**{@code static} 方法传 {@code null} 实例**——{@link ExtensionScanner.MethodInfo}
 *       里的 {@code isStatic()} 就是给这一步用的。</li>
 * </ul>
 *
 * <p>调用失败一律转成 {@link InvocationException}（带 Java 异常全限定名 + message），
 * 由上层按契约回 {@code {"error":{...}}}；**不把堆栈带给客户端**。
 */
public final class ExtensionInvoker {

    private ExtensionInvoker() {
    }

    /** 调用失败（用户方法抛的 / 参数转不了 / 方法找不到）。type 供契约的 error.type 用。 */
    public static final class InvocationException extends RuntimeException {
        public InvocationException(String type, String message) {
            super(type + ": " + message);
        }
    }

    /**
     * 执行一次分发计划。
     *
     * @param extension 目标扩展（由 {@link ExtensionLoader#loaded()} 按 plan.service() 取）
     * @param plan      服务/方法/位置实参
     * @return **已转成可 JSON 化的对象**（{@code byte[]} 已 base64 成字符串），
     *         上层直接 {@code Map.of("result", ...)} 即可
     */
    public static Object invoke(ExtensionLoader.Extension extension,
                                ExtensionDispatcher.Plan plan) {
        ExtensionScanner.ExtensionApi api = extension.apis.get(plan.service());
        if (api == null) {
            throw new InvocationException("NoSuchService", plan.service());
        }
        ExtensionScanner.MethodInfo info =
            ExtensionApiDescriptor.wireNameToMethod(api).get(plan.method());
        if (info == null) {
            throw new InvocationException("NoSuchMethod", plan.method());
        }

        // internalName 是 JVM 内部名（com/mybank/Outer$Inner）——Class.forName 要斜杠形态，
        // 不能拿 wireName 反推（后者的内部类分隔符是 '.'，猜不回去）。
        Class<?> clazz;
        try {
            clazz = Class.forName(api.internalName().replace('/', '.'),
                false, extension.classLoader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new InvocationException("ClassNotFound", api.wireName());
        }

        // 按 (名字, 描述符) 认方法——描述符与 ASM 扫出来的一致，重载也能精确定位
        Method target = null;
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(info.name()) && descriptorOf(m).equals(info.descriptor())) {
                target = m;
                break;
            }
        }
        if (target == null) {
            throw new InvocationException("NoSuchMethod", info.name() + info.descriptor());
        }
        target.setAccessible(true);

        Type[] argTypes = Type.getArgumentTypes(info.descriptor());
        Object[] javaArgs = new Object[argTypes.length];
        List<Object> raw = plan.args();
        for (int i = 0; i < argTypes.length; i++) {
            javaArgs[i] = toJava(raw.get(i), argTypes[i]);
        }

        Object instance = null;
        if (!info.isStatic()) {
            try {
                instance = clazz.getDeclaredConstructor().newInstance();
            } catch (Exception e) {
                throw new InvocationException("InstantiationFailed",
                    "无法实例化 " + api.wireName() + ": " + e.getMessage());
            }
        }

        try {
            Object result = target.invoke(instance, javaArgs);
            return toWire(result, Type.getReturnType(info.descriptor()));
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            throw new InvocationException(
                cause == null ? "null" : cause.getClass().getName(),
                cause == null ? "null" : String.valueOf(cause.getMessage()));
        } catch (IllegalAccessException e) {
            throw new InvocationException("IllegalAccess", e.getMessage());
        }
    }

    /** JSON 实参 -> Java 形参。 */
    private static Object toJava(Object raw, Type type) {
        if (raw == null) {
            return null;
        }
        JsonNode node = Json.MAPPER.valueToTree(raw);
        int sort = type.getSort();
        // 基本类型：交给 Jackson 按形参类型收窄（JSON 无 int/long 之分，强转会 ClassCastException）
        if (sort == Type.BYTE || sort == Type.BOOLEAN || sort == Type.CHAR
            || sort == Type.SHORT || sort == Type.INT || sort == Type.LONG
            || sort == Type.FLOAT || sort == Type.DOUBLE) {
            return Json.MAPPER.convertValue(node, boxed(type));
        }
        if (sort == Type.ARRAY) {
            // **入参侧其实不必显式 base64**：Jackson 的 String→byte[] 默认就是 base64 解码，
            // 走通用 convertValue 结果一致（实测：删掉这个分支测试仍全绿）。留着只为醒目，
            // 以及防止将来换 JSON 库时不声不响改语义。
            if ("[B".equals(type.getDescriptor())) {
                return java.util.Base64.getDecoder().decode(node.asText());
            }
            return Json.MAPPER.convertValue(node,
                com.fasterxml.jackson.databind.type.TypeFactory.defaultInstance()
                    .constructType(arrayClassOf(type)));
        }
        if (sort == Type.OBJECT) {
            return Json.MAPPER.convertValue(node, classOf(type));
        }
        throw new InvocationException("UnsupportedArgType", type.getDescriptor());
    }

    /**
     * Java 返回 -> 可 JSON 化。
     *
     * <p>**这一侧的 base64 是必须显式写的**（与入参侧不同）：不编码的话 Jackson 会把
     * {@code byte[]} 序列化成 JSON 数字数组（{@code [104,105]}），客户端拿到的不是原始字节。
     * 已验证有牙：删掉这行 → {@code expected:<aGk=> but was:<[104, 105]>}。
     */
    private static Object toWire(Object result, Type type) {
        if (result == null) {
            return null;
        }
        if (type.getSort() == Type.ARRAY && "[B".equals(type.getDescriptor())) {
            return java.util.Base64.getEncoder().encodeToString((byte[]) result);
        }
        return result;
    }

    private static Class<?> boxed(Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> Boolean.class;
            case Type.CHAR -> Character.class;
            case Type.BYTE -> Byte.class;
            case Type.SHORT -> Short.class;
            case Type.INT -> Integer.class;
            case Type.LONG -> Long.class;
            case Type.FLOAT -> Float.class;
            case Type.DOUBLE -> Double.class;
            default -> Object.class;
        };
    }

    private static Class<?> classOf(Type type) {
        try {
            return Class.forName(type.getClassName().replace('$', '.'));
        } catch (ClassNotFoundException e) {
            throw new InvocationException("ClassNotFound", type.getClassName());
        }
    }

    private static Class<?> arrayClassOf(Type type) {
        try {
            return Class.forName(type.getDescriptor());
        } catch (ClassNotFoundException e) {
            throw new InvocationException("ArrayTypeNotFound", type.getDescriptor());
        }
    }

    /** 反射 Method -> JVM 描述符（与 ASM 扫出来的一致，可直接比）。 */
    private static String descriptorOf(Method m) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : m.getParameterTypes()) {
            sb.append(descriptorOf(p));
        }
        return sb.append(')').append(descriptorOf(m.getReturnType())).toString();
    }

    private static String descriptorOf(Class<?> c) {
        if (c == void.class) {
            return "V";
        }
        if (c == boolean.class) {
            return "Z";
        }
        if (c == byte.class) {
            return "B";
        }
        if (c == char.class) {
            return "C";
        }
        if (c == short.class) {
            return "S";
        }
        if (c == int.class) {
            return "I";
        }
        if (c == long.class) {
            return "J";
        }
        if (c == float.class) {
            return "F";
        }
        if (c == double.class) {
            return "D";
        }
        if (c.isArray()) {
            return "[" + descriptorOf(c.getComponentType());
        }
        return "L" + c.getName().replace('.', '/') + ";";
    }

}
