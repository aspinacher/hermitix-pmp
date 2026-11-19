package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.plugin.builtin.NameGenerator;
import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生僻字姓名（docs/31 #8、docs/32 MDU-10）：{@code rare: true} 切生僻字池。
 *
 * <p>验收：rare 名字的**每个字**都来自生僻字池（征信/核心字库兼容场景的依据）；
 * 默认分布不变（既有产物不因加参数而漂移）；参数声明与实读双向一致（坑 11）。
 * 测试放 kernel 包：需要包私有的 {@code GenContextImpl}/{@code RowState}。
 */
class NameGeneratorTest {

    /** 构造指定参数的上下文（种子固定，分布可断言）。 */
    private static GenContext ctx(Map<String, Object> options) {
        RowState state = new RowState("客户", 0, 0, Map.of(), 1L,
                (e, f, i, d) -> Value.of("x"), name -> null, 0);
        return new GenContextImpl(state, "姓名", options, "value");
    }

    /** rare=true：生成的姓名每个字都在生僻字池里。 */
    @Test
    void rareUsesRarePools() {
        NameGenerator generator = new NameGenerator();
        String rareSurnames = "亓邰冼逄庹厍璩逯昝綦宓訾蔺缑仝麴乜郜雒芮晁郁闾";
        String rareGiven = "喆翀赟甦垚芃珩彧翯燊甯筱柊澍玥堃頔旻晗晟翊洺";
        for (int i = 0; i < 60; i++) {
            Value name = generator.generate(ctx(Map.of("rare", "true")));
            String text = name.asText();
            assertTrue(rareSurnames.indexOf(text.charAt(0)) >= 0,
                    "姓应为生僻字：" + text);
            for (int j = 1; j < text.length(); j++) {
                assertTrue(rareGiven.indexOf(text.charAt(j)) >= 0,
                        "名应为生僻字用字：" + text);
            }
        }
    }

    /** 默认（不配 rare）：分布与既有实现一致——常见姓/名字用字。 */
    @Test
    void defaultStaysOnCommonPools() {
        NameGenerator generator = new NameGenerator();
        String surnames = "王李张刘陈杨黄赵周吴徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘于蒋蔡余杜叶程苏魏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤";
        String given = "伟芳娜秀英敏静丽强磊军洋勇艳杰娟涛明超霞平刚建华文玉兰凤春梅红晓东国志小燕雪海淑珍金";
        for (int i = 0; i < 60; i++) {
            String text = generator.generate(ctx(Map.of())).asText();
            assertTrue(surnames.indexOf(text.charAt(0)) >= 0, "默认姓应为常见姓：" + text);
            for (int j = 1; j < text.length(); j++) {
                assertTrue(given.indexOf(text.charAt(j)) >= 0, "默认名应为常见用字：" + text);
            }
        }
    }

    /** 参数自描述：rare/minority 均已声明（GUI/文档可见），默认 false 不改分布。 */
    @Test
    void rareParamIsDeclared() {
        List<ParamSpec> specs = new NameGenerator().params();
        assertEquals(2, specs.size(), "rare + minority");
        assertEquals("rare", specs.get(0).key());
        assertEquals("false", String.valueOf(specs.get(0).defaultValue()));
        assertEquals("minority", specs.get(1).key());
        assertEquals("false", String.valueOf(specs.get(1).defaultValue()));
    }

    // ---- 少数民族姓名（docs/31 #8 的 MDU-10 残留，2026-11-13）----

    /** minority=true：每个字都来自少数民族池，长度 4~5 字（单字姓 + 3~4 字多音节名）。 */
    @Test
    void minorityUsesMinorityPoolsAndLongForm() {
        NameGenerator generator = new NameGenerator();
        String surnames = "阿卓甫茸吉斯沙帕岩滕木乌兰其";
        String given = "依古丽娜提巴特其格图亚萱敖尔登布和玛尼达娃琪仁";
        for (int i = 0; i < 80; i++) {
            String text = generator.generate(ctx(Map.of("minority", "true"))).asText();
            assertTrue(text.length() >= 4 && text.length() <= 5,
                    "少数民族姓名应为 4~5 字（姓1+多音节名3~4）：" + text);
            assertTrue(surnames.indexOf(text.charAt(0)) >= 0, "姓应为少数民族姓：" + text);
            for (int j = 1; j < text.length(); j++) {
                assertTrue(given.indexOf(text.charAt(j)) >= 0,
                        "名用字应来自少数民族池：" + text);
            }
        }
    }

}
