package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.model.Value;
import com.bb_docs.hermitix.seed.testkit.FakeGenContext;
import com.bb_docs.hermitix.seed.testkit.GeneratorContract;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * 所有内置生成器都通过同一套 SPI 契约（与第三方插件同标准，见 docs/13 §6）——
 * 这样「内置」不会被特殊对待，契约套件本身也就一直被验证着。
 */
class BuiltinGeneratorContractTest {

    private static FakeGenContext ctx(Map<String, Object> options) {
        return new FakeGenContext("订单", "字段", 3L, options);
    }

    @Test
    void seqSatisfiesContract() {
        GeneratorContract.verify(new SeqGenerator(), ctx(Map.of("prefix", "OD", "width", 6)));
    }

    @Test
    void constSatisfiesContract() {
        GeneratorContract.verify(new ConstGenerator(), ctx(Map.of("value", "X")));
    }

    @Test
    void enumSatisfiesContract() {
        GeneratorContract.verify(new EnumGenerator(), ctx(Map.of("values", List.of("金卡", "银卡"))));
    }

    @Test
    void intSatisfiesContract() {
        GeneratorContract.verify(new IntGenerator(), ctx(Map.of("min", 0, "max", 100)));
    }

    @Test
    void decimalSatisfiesContract() {
        GeneratorContract.verify(new DecimalGenerator(), ctx(Map.of("min", 0, "max", 100, "scale", 2)));
    }

    @Test
    void dateSatisfiesContract() {
        GeneratorContract.verify(new DateGenerator(), ctx(Map.of()));
    }

    @Test
    void stringSatisfiesContract() {
        GeneratorContract.verify(new StringGenerator(), ctx(Map.of("minLen", 2, "maxLen", 5)));
    }

    @Test
    void dictSatisfiesContract() {
        GeneratorContract.verify(new DictGenerator(),
                ctx(Map.of("dict", "等级")).withDict("等级", List.of("金卡", "银卡")));
    }

    @Test
    void refSatisfiesContract() {
        GeneratorContract.verify(new RefGenerator(),
                ctx(Map.of("from", "客户", "field", "custNo", "by", "mod(5)"))
                        .withRef("客户", "custNo", 3L, Value.of("C000004")));
    }

    /**
     * 业务字段生成器也必须过契约——它们此前**全都没测**。
     *
     * <p>docs/13 §6 把「契约套件」列为 M6 验收项，但原来只覆盖 9 个生成器，
     * 身份证 / 银行卡 / 统一社会信用代码 / 手机号 / 邮箱 / 地址 / 姓名这 7 个
     * **最该被验证的**反而一个都没有。这些字段的契约恰恰最重要：
     * 取值要「像真的」是业务底线，而「同种子同结果」是可复现底线。
     *
     * <p>已另用 200 行真实脚本独立验证过：身份证校验位、卡号长度、
     * 手机号号段、USCC 形态、邮箱、地址、姓名全部合规。这里补的是
     * **契约层**（确定性与无隐藏状态），不让「值对不对」只有人工验证背书。
     */
    @Test
    void idCardSatisfiesContract() {
        GeneratorContract.verify(new IdCardGenerator(), ctx(Map.of()));
    }

    @Test
    void bankCardSatisfiesContract() {
        GeneratorContract.verify(new BankCardGenerator(), ctx(Map.of()));
    }

    @Test
    void usccSatisfiesContract() {
        GeneratorContract.verify(new UsccGenerator(), ctx(Map.of()));
    }

    @Test
    void phoneSatisfiesContract() {
        GeneratorContract.verify(new PhoneGenerator(), ctx(Map.of()));
    }

    @Test
    void emailSatisfiesContract() {
        GeneratorContract.verify(new EmailGenerator(), ctx(Map.of()));
    }

    @Test
    void addressSatisfiesContract() {
        GeneratorContract.verify(new AddressGenerator(), ctx(Map.of()));
    }

    @Test
    void nameSatisfiesContract() {
        GeneratorContract.verify(new NameGenerator(), ctx(Map.of()));
    }
}
