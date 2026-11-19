package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code POST /<类>/<方法>} 与 {@code GET /__api} 的**分发路径**（《02》§1 的 wire 契约）。
 *
 * <p>设计上分两层，本类是**不碰网络的那层**：
 * <ul>
 *   <li>{@link #dispatch} 只做「服务名 + 方法名 + 请求体 → 执行计划」，或抛一个
 *       携带原因的 RuntimeException（由上层翻译成 HTTP 状态码）。这样路由/参数绑定
 *       可用纯单测验完，不需要 Netty Channel；</li>
 *   <li>{@link ExtensionHttpHandler} 是 Netty 那一层：解码、翻译状态码、写回、埋点。</li>
 * </ul>
 *
 * <p>**契约要点**（与 {@link ExtensionApiDescriptor} 严格对齐）：
 * <ul>
 *   <li>方法名沿用 {@link ExtensionApiDescriptor} 的编号：单叫原名，重载第二个起 {@code _2}/{@code _3}；
 *       所以这里**不需要**再按 Java 重载消歧——wire 名已经唯一；</li>
 *   <li>位置绑定 {@code args} 按声明顺序；{@code kwargs} 暂不支持（参数名只在 class 带
 *       {@code LocalVariableTable} 时才有，为保证 {@code /__api} 稳定性不暴露）；</li>
 *   <li>错误结构 {@code {"error":{"type":...,"message":...}}}：{@code type} 保留 Java 异常
 *       全限定名（排障用），**不堆栈外泄**——堆栈只在服务端日志。</li>
 * </ul>
 */
public final class ExtensionDispatcher {

    private ExtensionDispatcher() {
    }

    /** 服务不在发现结果里（上层映射 404）。 */
    public static final class UnknownService extends RuntimeException {
        public UnknownService(String message) {
            super(message);
        }
    }

    /** 方法不在该服务清单里（上层映射 404）。 */
    public static final class UnknownMethod extends RuntimeException {
        public UnknownMethod(String message) {
            super(message);
        }
    }

    /** 一次分发的结果：给出待执行的方法与实参。 */
    public record Plan(String service, String method, List<Object> args) {
    }

    /**
     * 把一次调用请求解析成执行计划。
     *
     * @param discovery {@link ExtensionLoader} 持有的发现结果（wire 名 -> API）
     * @param service   路径里的服务名，如 {@code com.mybank.Tools}
     * @param method    路径里的方法名，如 {@code balance} / {@code balance_2}
     * @param jsonBody  请求体，形如 {@code {"args":[...]}；} 无参方法可传 null/空串
     * @return 执行计划
     * @throws UnknownService      服务不在发现结果里
     * @throws UnknownMethod       方法不在该服务的清单里
     * @throws IllegalArgumentException 请求体不是合法 JSON / args 不是数组 / 参数个数不符
     */
    public static Plan dispatch(Map<String, ExtensionScanner.ExtensionApi> discovery,
                                String service, String method, String jsonBody) {
        ExtensionScanner.ExtensionApi api = discovery.get(service);
        if (api == null) {
            throw new UnknownService("未知服务: " + service);
        }
        // 寻址必须用与 /__api 同一份编号映射（否则自描述写了 balance_2、POST 却打不中）
        ExtensionScanner.MethodInfo target =
            ExtensionApiDescriptor.wireNameToMethod(api).get(method);
        if (target == null) {
            throw new UnknownMethod("服务 " + service + " 上没有方法: " + method);
        }
        return new Plan(service, method, parseArgs(jsonBody, target));
    }

    /**
     * 解析请求体里的 {@code args}。
     *
     * <p>**参数个数在这一层只做粗校验**（不给就对、给了就按顺序取）：类型转换要到
     * 真正反射调用时才可能失败——JSON 的 {@code 1520.40} 该变成 {@code double} 还是
     * {@code BigDecimal} 由形参类型决定，而形参类型只有 {@code Method} 手上才有。
     * 所以本方法只保证「个数对得上」，类型不匹配留给调用方按契约回 400。
     */
    private static List<Object> parseArgs(String jsonBody, ExtensionScanner.MethodInfo target) {
        int expected = Type.getArgumentTypes(target.descriptor()).length;
        if (jsonBody == null || jsonBody.isBlank()) {
            if (expected != 0) {
                throw new IllegalArgumentException(
                    "缺少请求体：该方法需要 " + expected + " 个位置参数");
            }
            return List.of();
        }

        Map<String, Object> body;
        try {
            body = Json.MAPPER.readValue(jsonBody, MAP_OF_STRING_OBJECT);
        } catch (Exception e) {
            throw new IllegalArgumentException("请求体不是合法 JSON: " + e.getMessage());
        }

        Object raw = body.get("args");
        if (raw == null) {
            if (expected != 0) {
                throw new IllegalArgumentException(
                    "请求体缺少 args：该方法需要 " + expected + " 个位置参数");
            }
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new IllegalArgumentException("args 必须是数组");
        }
        if (list.size() != expected) {
            throw new IllegalArgumentException(
                "参数个数不符：期望 " + expected + " 个，实收 " + list.size());
        }
        return new ArrayList<>(list);
    }

    /**
     * 成功结构 {@code {"result":...}}。
     *
     * <p>走 Jackson 而不是字符串拼接：result 可能含引号/换行/中文，拼出来的 JSON 会坏。
     */
    public static String resultJson(Object result) {
        ObjectNode root = Json.MAPPER.createObjectNode();
        try {
            root.set("result", Json.MAPPER.valueToTree(result));
        } catch (Exception e) {
            // 结果不可 JSON 化（用户方法回了怪对象）：不拖垮整条响应，降级成字符串
            root.put("result", String.valueOf(result));
        }
        return root.toString();
    }

    /** 契约规定的错误结构：{@code {"error":{"type":...,"message":...}}}。 */
    public static String errorJson(String type, String message) {
        ObjectNode root = Json.MAPPER.createObjectNode();
        ObjectNode err = root.putObject("error");
        err.put("type", type);
        err.put("message", message == null ? "" : message);
        return root.toString();
    }

    /** {@code /__api} 自描述响应体（结构与字段见 {@link ExtensionApiDescriptor}）。 */
    public static String apiDocJson(Map<String, ExtensionScanner.ExtensionApi> discovery) {
        return ExtensionApiDescriptor.describeAsJson(discovery);
    }

    private static final TypeReference<Map<String, Object>> MAP_OF_STRING_OBJECT =
        new TypeReference<>() {
        };
}
