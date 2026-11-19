package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 中文姓名生成器：常见姓 + 1~2 个常见名字用字；{@code rare: true} 切生僻字池、
     * {@code minority: true} 切少数民族姓名形态（多音节名，docs/31 #8）。 */
public final class NameGenerator implements Generator {

    private static final String SURNAMES =
            "王李张刘陈杨黄赵周吴徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾肖田董袁潘于蒋蔡余杜叶程苏魏吕丁任沈姚卢姜崔钟谭陆汪范金石廖贾夏韦付方白邹孟熊秦邱江尹薛段雷侯龙史陶黎贺顾毛郝龚邵万钱严覃武戴莫孔向汤";

    private static final String GIVEN =
            "伟芳娜秀英敏静丽强磊军洋勇艳杰娟涛明超霞平刚建华文玉兰凤春梅红晓东国志小燕雪海淑珍金";

    /** 生僻字姓氏（单字，互不重复）：用于测试生僻字/冷僻姓在 GBK/GB18030、
     * 征信报送、核心系统字库里的兼容场景（docs/31 #8、docs/32 MDU-10）。 */
    private static final String RARE_SURNAMES =
            "亓邰冼逄庹厍璩逯昝綦宓訾蔺缑仝麴乜郜雒芮晁郁闾";

    /** 生僻字名字用字（互不重复）。 */
    private static final String RARE_GIVEN =
            "喆翀赟甦垚芃珩彧翯燊甯筱柊澍玥堃頔旻晗晟翊洺";

    /** 少数民族姓氏（单字，取自常见少数民族音译姓）。 */
    private static final String MINORITY_SURNAMES =
            "阿卓甫茸吉斯沙帕岩滕木乌兰其";

    /** 少数民族名字用字（多音节音译风格的单字池，组合出「卓玛」式多段名）。 */
    private static final String MINORITY_GIVEN =
            "依古丽娜提巴特其格图亚萱敖尔登布和玛尼达娃琪仁";

    @Override
    public String type() {
        return "name";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        boolean rare = Boolean.parseBoolean(Options.str(ctx, "rare", "false"));
        boolean minority = Boolean.parseBoolean(Options.str(ctx, "minority", "false"));
        if (minority) {
            return minorityName(rng);
        }
        String surnames = rare ? RARE_SURNAMES : SURNAMES;
        String given = rare ? RARE_GIVEN : GIVEN;
        StringBuilder name = new StringBuilder();
        name.append(surnames.charAt(rng.nextInt(0, surnames.length())));
        int givenLength = rng.nextInt(1, 3);   // 1 或 2 个字
        for (int i = 0; i < givenLength; i++) {
            name.append(given.charAt(rng.nextInt(0, given.length())));
        }
        return Value.of(name.toString());
    }

    /**
     * 少数民族姓名形态：单字姓 + 3~4 字多音节名（如「卓玛其其」式）。
     * 长度 3~5 与汉族姓名（2~3 字）明显不同——测核心系统姓名长度字段
     * 与取姓逻辑（很多系统按首字取姓，少数民族会取错）的兼容场景。
     */
    private static Value minorityName(Rng rng) {
        StringBuilder name = new StringBuilder();
        name.append(MINORITY_SURNAMES.charAt(rng.nextInt(0, MINORITY_SURNAMES.length())));
        int givenLength = rng.nextInt(3, 5);   // 3 或 4 个字
        for (int i = 0; i < givenLength; i++) {
            name.append(MINORITY_GIVEN.charAt(rng.nextInt(0, MINORITY_GIVEN.length())));
        }
        return Value.of(name.toString());
    }

    /**
     * {@code rare}：切生僻字池；{@code minority}：切少数民族姓名形态。
     * 两者默认 false——**不改既有产物的分布**（早年 {@code givenLength}
     * 幽灵参数的教训：声明必须与实读一一对应，两个参数都由
     * {@link #generate} 经 {@code ctx.option} 真实读取）。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.bool("rare", "生僻字姓名", false),
                ParamSpec.bool("minority", "少数民族姓名（多音节名）", false));
    }
}
