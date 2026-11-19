package com.bb_docs.hermitix.seed.kernel;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 占位符模板引擎（docs/32 MDU-2）：XML/JSON/报文/文档七种形式的公共底座。
 *
 * <p>L1 纯函数层（docs/32 §6.1）：无 IO，分支在这里做满——
 * 两种渲染时机、转义注入、汇总占位符的行级拒绝。
 */
class PlaceholderTemplateTest {

    private static final NamingVars VARS = new NamingVars(
            "对账", "订单", "R1", "B7",
            LocalDateTime.of(2026, 11, 12, 14, 30, 5), 3,
            Map.of("机构号", "0012"),
            Map.of("金额", "1234.56", "城市", "北京"));

    /** 行级基础：字段/参数/时间/文件序号。 */
    @Test
    void rowLevelPlaceholders() {
        String out = PlaceholderTemplate.renderRow(
                "{entity}-{seq:4}-{date:yyyyMMdd}|{param:机构号}", VARS, s -> s);
        assertEquals("订单-0003-20261112|0012", out);
    }

    /** 转义只作用于**替换值**，模板字面部分（XML/JSON 语法）原样保留。 */
    @Test
    void escapeAppliesToValueOnly() {
        String out = PlaceholderTemplate.renderRow("<n>{值:城市}</n>", VARS, s -> "[" + s + "]");
        assertEquals("<n>[北京]</n>", out);
    }

    /** 行级见 {汇总:…} 必须立刻报错说清原因——不能等它静默变 0（docs/12 §5.2 同族）。 */
    @Test
    void rowLevelRejectsAggregate() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> PlaceholderTemplate.renderRow("{汇总:count}", VARS, s -> s));
        assertTrue(e.getMessage().contains("文件级渲染"), e.getMessage());
    }

    /** 文件级（close 时）：笔数与合计回填；未累计到的字段按 "0"（与定长 trailer 同口径）。 */
    @Test
    void fileLevelAggregates() {
        String out = PlaceholderTemplate.renderFile(
                "{汇总:count}/{汇总:sum:金额}/{汇总:sum:不存在}", VARS,
                3, Map.of("金额", new BigDecimal("12.50")), s -> s);
        assertEquals("3/12.50/0", out);
    }

    /** 未知字段与未知占位符都要可定位。 */
    @Test
    void unknownTokenIsLocatable() {
        IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class,
                () -> PlaceholderTemplate.renderRow("{值:鬼}", VARS, s -> s));
        assertTrue(e1.getMessage().contains("本行不存在的字段"), e1.getMessage());
        assertTrue(e1.getMessage().contains("{值:鬼}"), e1.getMessage());

        IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class,
                () -> PlaceholderTemplate.renderRow("{鬼}", VARS, s -> s));
        assertTrue(e2.getMessage().contains("{鬼}"), e2.getMessage());
    }

    /** 空格式串回落默认格式——渲染出空串会让模板出现「安静的黑洞」。 */
    @Test
    void emptyFormatFallsBackToDefault() {
        assertEquals("2026-11-12", PlaceholderTemplate.renderRow("{date:}", VARS, s -> s));
        assertEquals("143005", PlaceholderTemplate.renderRow("{time:}", VARS, s -> s));
    }

    /** NamingTemplate 是引擎的恒等转义特例：同一写法文件名与报文模板语义一致。 */
    @Test
    void namingTemplateDelegatesToEngine() {
        assertEquals("订单_0012_0003",
                NamingTemplate.render("{entity}_{param:机构号}_{seq:4}", VARS));
    }
}
