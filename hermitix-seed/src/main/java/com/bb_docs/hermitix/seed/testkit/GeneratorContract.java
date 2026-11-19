package com.bb_docs.hermitix.seed.testkit;

import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.Value;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成器契约（见 docs/13 §6、docs/11 §4）：内置生成器与第三方插件生成器都应满足。
 *
 * <p>断言三件事：
 * <ol>
 *   <li>{@code type()} 非空；</li>
 *   <li><b>纯函数</b>：同一上下文两次调用得到相同的值；</li>
 *   <li><b>无共享可变状态</b>：换上下文调用之后，原上下文的结果不变（否则分片并行会出错）。</li>
 * </ol>
 */
public final class GeneratorContract {

    private GeneratorContract() {
    }

    public static void verify(Generator generator, FakeGenContext context) {
        String type = generator.type();
        assertTrue(type != null && !type.isBlank(), "生成器必须声明非空 type()");

        Value first = generator.generate(context);
        Value second = generator.generate(context);
        assertEquals(sig(first), sig(second),
                type + " 必须是纯函数：同一上下文两次调用应得到相同的值");

        // 用「不同字段、同行号」的上下文作探针：既能检测共享可变状态，又不会改变关联取值的
        // 目标行（否则 ref 生成器需要上下文额外提供第 rowIndex+1 行的取值）。
        generator.generate(context.at("另一实体", "另一字段", context.rowIndex()));
        Value firstAgain = generator.generate(context);
        assertEquals(sig(first), sig(firstAgain),
                type + " 不应有共享可变状态：换上下文调用后本字段的结果应保持不变");
    }

    private static String sig(Value value) {
        return value == null ? "<null>" : value.type() + ":" + value.asText();
    }
}
