package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 逃生舱字段生成器（docs/26 §23 选项 A 落地、docs/32 MDU-11）：CLAUDE.md 核心决策
 * 「Groovy 脚本编程实现 = 声明 + 逃生舱」的**逃生舱**——声明式 DSL 覆盖不了的场景，
 * 用户在脚本里写闭包：
 *
 * <pre>
 * field "折后价", type: "custom", generate: { f ->
 *     def base = f.field("单价").asText() as java.math.BigDecimal
 *     base * 0.8
 * }
 * </pre>
 *
 * <p>闭包入参 {@code f} 是真实的 {@link GenContext}（rowIndex / field / param /
 * rng / ref / dict / option——全部确定性 API）；返回值按形态转成 {@link Value}
 * （Value 直接采信；数字/字符串/布尔/日期自动包装；{@code null} 出 STRING 空值——
 * custom 的逻辑类型默认 STRING，需要其它类型就在闭包里返回 Value）。
 *
 * <p>**纯函数契约**：闭包只允许用 {@code f} 的确定性 API——同种子同输入必须同结果
 * （docs/11 §4）。做 IO/取墙钟会破坏复现性，属「脚本来源可信」边界
 * （docs/15 §4.4）的违约，而非运行期可拦截的问题；危险 API（进程/反射/IO 类）
 * 由**编译期沙箱**拦截——闭包随脚本整体编译，沙箱覆盖闭包体，
 * 且 {@code SandboxTest} 有 custom 专用的三条载荷断言（断言先行的既定要求）。
 *
 * <p>**仅限本地执行**：闭包不可序列化，远程执行节点拿不到——
 * RunService 在派发前对「custom + 非本地执行」明确报错。
 */
public final class CustomGenerator implements Generator {

    @Override
    public String type() {
        return "custom";
    }

    @Override
    @SuppressWarnings("unchecked")
    public Value generate(GenContext ctx) {
        Object closure = ctx.options().get("generate");
        if (!(closure instanceof groovy.lang.Closure<?> c)) {
            throw new IllegalArgumentException(
                    "custom 字段缺少 generate 闭包（写法：type: \"custom\", generate: { f -> … }）");
        }
        return toValue(((groovy.lang.Closure<Object>) c).call(ctx));
    }

    /** 闭包返回值 → Value：Value 采信；常见形态自动包装；null 出 STRING 空值。 */
    private static Value toValue(Object result) {
        if (result == null) {
            return new Value(FieldType.STRING, null);
        }
        if (result instanceof Value v) {
            return v;
        }
        if (result instanceof CharSequence s) {
            return Value.of(s.toString());
        }
        if (result instanceof Boolean b) {
            return Value.ofBoolean(b);
        }
        if (result instanceof LocalDate d) {
            return Value.ofDate(d);
        }
        if (result instanceof LocalDateTime d) {
            return Value.ofDateTime(d);
        }
        if (result instanceof Long l) {
            return Value.ofInt(l);
        }
        if (result instanceof Integer i) {
            return Value.ofInt(i);
        }
        if (result instanceof BigDecimal d) {
            return Value.ofDecimal(d);
        }
        if (result instanceof Number n) {
            return Value.ofDecimal(new BigDecimal(n.toString()));
        }
        return Value.of(String.valueOf(result));
    }

    /**
     * **无固定参数**：闭包本身就是配置（每个 custom 字段各一份），
     * {@code params()} 返回空表是如实的——validateUnknownFieldParams 对空表
     * 生成器不判键（无从判断，宁可漏报），{@code generate} 键由
     * validateCustom 专项检查。描述里不得写「可配」（目录契约，见 GeneratorCatalog）。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of();
    }
}
