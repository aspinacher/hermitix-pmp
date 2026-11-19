package com.bb_docs.hermitix.seed.kernel;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命名模板渲染：占位符求值与**文件名安全**。
 *
 * <p>{@code NamingTemplate} 的输出直接进文件路径，所以「渲染出一个怪名字」比
 * 「渲染失败」更危险。此前只有规整用例覆盖，这里补边界：空值、点号、斜杠、
 * 未定义参数/字段、seq 宽度。
 */
class NamingTemplateEdgeTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 9, 10, 30, 5);

    private static NamingVars vars(long seq, Map<String, String> params) {
        return new NamingVars("订单", "客户", "R1", "B1", NOW, seq, params);
    }

    private static String render(String pattern, long seq, Map<String, String> params) {
        return NamingTemplate.render(pattern, vars(seq, params));
    }

    @Test
    void rendersAllPlaceholders() {
        assertEquals("客户_2026-11-09_003", render("{entity}_{date}_{seq:3}", 3, Map.of()));
        assertEquals("0012", render("{param:机构号}", 1, Map.of("机构号", "0012")));
        assertEquals("R1_B1", render("{runId}_{batch}", 1, Map.of()));
        assertEquals("103005", render("{time}", 1, Map.of()));
    }

    /** seq 宽度不足时**不截断**（补零只发生在宽度大于原长时）。 */
    @Test
    void seqWidthNeverTruncates() {
        assertEquals("03", render("{seq:2}", 3, Map.of()));
        assertEquals("003", render("{seq:3}", 3, Map.of()));
        assertEquals("1234", render("{seq:2}", 1234, Map.of()), "宽度小于位数时不能截断");
    }

    @Test
    void undefinedParamIsRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> render("{param:不存在}", 1, Map.of()));
        assertTrue(ex.getMessage().contains("不存在"), ex.getMessage());
    }

    /** 行内字段值只在「每行一文件」时有；文件级命名用到应明确报错。 */
    @Test
    void rowValuePlaceholderFailsWhenAbsent() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> render("{值:custNo}", 1, Map.of()));
        assertTrue(ex.getMessage().contains("值"), ex.getMessage());
    }

    @Test
    void unknownPlaceholderIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> render("{未知}", 1, Map.of()));
        // 空格式串回落到默认格式（date: = yyyy-MM-dd）——不是错误
        assertEquals("2026-11-09", render("{date:}", 1, Map.of()));
    }

    /**
     * 参数值原样进入文件名——这是**设计取舍**，但危险字符不能悄悄变成越界路径。
     *
     * <p>实测（ CLI 端到端）：{@code ../} 与绝对路径都被 RunService 的目录包含校验拦下，
     * 不会写出批次目录；空参数值会产生 {@code .txt}（不好看但不危险）。
     * 这里固定住「渲染层不做静默改写」这一行为——净化由调用方负责。
     */
    @Test
    void paramValueIsPassedThroughVerbatim() {
        assertEquals("..", render("{param:点}", 1, Map.of("点", "..")));
        assertEquals("sub/dir", render("{param:路径}", 1, Map.of("路径", "sub/dir")));
    }
}
