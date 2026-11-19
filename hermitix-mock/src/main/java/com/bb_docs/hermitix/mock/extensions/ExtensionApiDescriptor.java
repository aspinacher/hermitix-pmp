package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Json;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 把 {@link ExtensionScanner} 的元数据翻成 {@code /__api} 自描述 JSON（《02》§1 的 wire 契约）。
 *
 * <p>三侧（Go / Rust / OpenResty）就靠这一份 JSON 知道有哪些方法、入参什么形状，
 * 所以它**必须稳定**：同一个 jar 两次拉取要字节级一致（否则前端的本地快照比对会
 * 一直误报变更）。稳定来自三处——类名与方法名排序、重载编号规则固定、类型 schema 由
 * 描述符纯函数推导（不依赖任何运行时状态）。
 *
 * <p>**kwargs 为什么不在这一步给**：参数名只在 class 带 {@code LocalVariableTable}
 * （开了 {@code -g:vars}）时才有，且 JDK 版本之间位置不一。为保证上面那条稳定性，
 * 这里只暴露位置绑定 {@code args}（契约本就以它为主，「kwargs 按参数名绑定」是有条件的增强）。
 */
public final class ExtensionApiDescriptor {

    private ExtensionApiDescriptor() {
    }

    /** 一种调用形式：位置参数类型序列 + 返回类型 schema。 */
    public record Form(List<String> argSchemas, String returnSchema) {
    }

    /** 一个方法（按重载编号后的 wire 名）。 */
    public record Method(String name, List<Form> forms) {
    }

    /** 一个服务（= 一个可暴露类）。 */
    public record Service(String name, List<Method> methods) {
    }

    /** 整个 {@code /__api} 的响应体。类名排序保证输出确定。 */
    public record ApiDoc(String version, List<Service> services) {
    }

    /** 自描述文档版本。改结构就升它——客户端可据此判断要不要重新拉 schema。 */
    public static final String DOC_VERSION = "1";

    /**
     * 生成自描述文档。
     *
     * @param discovery 类 wire 名 -> 该类扫描结果（{@link ExtensionLoader} 持有）
     */
    public static ApiDoc describe(Map<String, ExtensionScanner.ExtensionApi> discovery) {
        // TreeMap：类名排序，输出确定
        Map<String, List<Method>> byService = new TreeMap<>();
        discovery.forEach((wireName, api) -> byService.put(wireName, methodsOf(api)));

        List<Service> services = new ArrayList<>(byService.size());
        byService.forEach((name, methods) -> services.add(new Service(name, methods)));
        return new ApiDoc(DOC_VERSION, services);
    }

    /** 序列化成 JSON 字符串（客户端拿到的就是它）。 */
    public static String describeAsJson(Map<String, ExtensionScanner.ExtensionApi> discovery) {
        return Json.MAPPER.valueToTree(describe(discovery)).toString();
    }

    // ---- 内部 ----

    /**
     * wire 名 -> 该方法（按 {@link ExtensionApiDescriptor} 的编号规则）。
     *
     * <p>**分发与自描述必须共用这一个映射**：{@code /__api} 告诉客户端有 {@code balance_2}，
     * 客户端就会 POST {@code /.../balance_2}——两边若各算一遍编号，迟早对不上。
     * 这正是本方法存在的理由（早版只在 {@link #describe} 里算，分发侧拿不到，
     * 于是 {@code ping_2} 永远解析不出来）。
     *
     * <p>编号规则：单叫原名，第二个起加 {@code _2}/{@code _3}（原名单字符优先保留）。
     * 顺序取自 {@link ExtensionScanner} 的 (name, descriptor) 排序——**不在此重排**。
     */
    public static Map<String, ExtensionScanner.MethodInfo> wireNameToMethod(
            ExtensionScanner.ExtensionApi api) {
        Map<String, List<ExtensionScanner.MethodInfo>> grouped = new TreeMap<>();
        for (ExtensionScanner.MethodInfo m : api.methodInfos()) {
            grouped.computeIfAbsent(m.name(), k -> new ArrayList<>()).add(m);
        }
        Map<String, ExtensionScanner.MethodInfo> out = new java.util.LinkedHashMap<>();
        grouped.forEach((name, overloads) -> {
            for (int i = 0; i < overloads.size(); i++) {
                out.put(i == 0 ? name : name + "_" + (i + 1), overloads.get(i));
            }
        });
        return out;
    }

    private static List<Method> methodsOf(ExtensionScanner.ExtensionApi api) {
        List<Method> out = new ArrayList<>(api.methodInfos().size());
        // 与分发侧共用同一份编号映射——/__api 写什么，POST 就得能中什么
        wireNameToMethod(api).forEach((wireName, m) ->
            out.add(new Method(wireName, List.of(formOf(m)))));
        return out;
    }

    private static Form formOf(ExtensionScanner.MethodInfo m) {
        Type[] args = Type.getArgumentTypes(m.descriptor());
        List<String> argSchemas = new ArrayList<>(args.length);
        for (Type a : args) {
            argSchemas.add(schemaOf(a));
        }
        return new Form(argSchemas, schemaOf(Type.getReturnType(m.descriptor())));
    }

    /**
     * JVM 类型 -> JSON schema 字符串。
     *
     * <p>三条规则的来历：
     * <ul>
     *   <li>**{@code [B}（byte[]）原样写成 {@code "[B"}**——base64 的依据。上层看到
     *       {@code "[B"} 就知道入参/出参要走 base64（与 {@code RequestRecorder} 的体处理
     *       同口径），免得二进制踩 UTF-8；</li>
     *   <li>**常用 JDK 类型给短名**（{@code String}→{@code string}）——{@code /__api} 是给
     *       Go / Rust / Lua 看的，写 {@code java.lang.String} 对非 Java 客户端毫无意义，
     *       而「可预期性」正是这套契约的立身之本（《01》§4）；</li>
     *   <li>**其余对象类型给点分类名**——业务自定义类型（{@code com.mybank.Order}）
     *       客户端要学会自己构造，全限定名是唯一不会撞的标识。内部类按契约统一用 {@code .}
     *       分隔（{@code com.mybank.Outer.Inner}），JVM 里的 {@code $} 不上 wire。</li>
     * </ul>
     */
    private static String schemaOf(Type t) {
        switch (t.getSort()) {
            case Type.BOOLEAN:
                return "boolean";
            case Type.CHAR:
                return "char";
            case Type.BYTE:
            case Type.SHORT:
            case Type.INT:
                return "integer";
            case Type.LONG:
                return "long";
            case Type.FLOAT:
                return "float";
            case Type.DOUBLE:
                return "double";
            case Type.ARRAY:
                return t.getDescriptor();          // 例："[B" ⇒ base64；"[[I" JSON 多维数组
            case Type.OBJECT:
                return objectSchema(t);
            case Type.VOID:
                return "void";
            default:
                return t.getDescriptor();
        }
    }

    /** 常用 JDK 类型给短名，其余给点分类名（见 {@link #schemaOf} 的规则说明）。 */
    private static String objectSchema(Type t) {
        String dotted = t.getClassName().replace('$', '.');
        return switch (dotted) {
            case "java.lang.String" -> "string";
            case "java.lang.Object" -> "object";
            case "java.lang.Boolean" -> "boolean";
            case "java.lang.Integer" -> "integer";
            case "java.lang.Long" -> "long";
            case "java.lang.Double" -> "double";
            case "java.lang.Float" -> "float";
            case "java.lang.Short" -> "integer";
            case "java.lang.Byte" -> "integer";
            case "java.lang.Character" -> "char";
            case "java.math.BigDecimal", "java.math.BigInteger" -> "decimal";
            case "java.time.Instant", "java.time.LocalDateTime", "java.time.ZonedDateTime",
                 "java.time.OffsetDateTime", "java.time.LocalDate", "java.time.LocalTime" -> "datetime";
            default -> dotted;
        };
    }
}
