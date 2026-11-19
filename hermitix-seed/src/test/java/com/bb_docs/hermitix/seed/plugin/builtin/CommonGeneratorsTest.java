package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.testkit.FakeGenContext;
import com.bb_docs.hermitix.seed.testkit.GeneratorContract;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 常用语义字段生成器：不只验证「看起来像」，还验证**校验位真的算对**
 * （身份证 / 银行卡 / 统一社会信用代码都能通过各自的校验算法）。
 */
class CommonGeneratorsTest {

    private static String generate(Generator generator, long row, Map<String, Object> options) {
        return generator.generate(new FakeGenContext("客户", "字段", row, options)).asText();
    }

    @Test
    void idCardPassesChecksumAndFormat() {
        IdCardGenerator generator = new IdCardGenerator();
        for (long row = 0; row < 50; row++) {
            String id = generate(generator, row, Map.of());
            assertEquals(18, id.length(), id);
            assertTrue(id.matches("\\d{17}[\\dX]"), id);
            assertEquals(IdCardGenerator.checkDigit(id.substring(0, 17)), id.charAt(17),
                    "校验位应正确：" + id);
        }
    }

    @Test
    void idCardHonoursGenderAndBirthRange() {
        IdCardGenerator generator = new IdCardGenerator();
        for (long row = 0; row < 30; row++) {
            String male = generate(generator, row,
                    Map.of("gender", "M", "from", "1990-01-01", "to", "1990-12-31"));
            assertEquals(1, (male.charAt(16) - '0') % 2, "男性顺序码末位应为奇数：" + male);
            assertEquals("1990", male.substring(6, 10), "出生年份应受控：" + male);

            String female = generate(generator, row,
                    Map.of("gender", "F", "from", "1985-06-01", "to", "1985-06-30"));
            assertEquals(0, (female.charAt(16) - '0') % 2, "女性顺序码末位应为偶数：" + female);
            assertEquals("198506", female.substring(6, 12), female);
        }
    }

    @Test
    void phoneMatchesCommonSegments() {
        PhoneGenerator generator = new PhoneGenerator();
        for (long row = 0; row < 50; row++) {
            assertTrue(generate(generator, row, Map.of()).matches("1[3-9]\\d{9}"),
                    "应为 11 位手机号");
        }
        assertTrue(generate(generator, 1, Map.of("prefix", "138")).startsWith("138"));
    }

    @Test
    void emailLooksLikeEmail() {
        EmailGenerator generator = new EmailGenerator();
        for (long row = 0; row < 50; row++) {
            String email = generate(generator, row, Map.of());
            assertTrue(email.matches("[a-z0-9]{6,11}@[a-z0-9.]+"), email);
        }
        assertTrue(generate(generator, 1, Map.of("domain", "example.com")).endsWith("@example.com"));
    }

    @Test
    void chineseNameAndAddress() {
        for (long row = 0; row < 30; row++) {
            assertTrue(generate(new NameGenerator(), row, Map.of()).matches("[\\u4e00-\\u9fa5]{2,3}"),
                    "姓名应为 2~3 个汉字");
            String address = generate(new AddressGenerator(), row, Map.of());
            assertTrue(address.contains("省") || address.contains("市"), address);
            assertTrue(address.endsWith("号"), address);
        }
    }

    @Test
    void bankCardPassesLuhn() {
        BankCardGenerator generator = new BankCardGenerator();
        for (long row = 0; row < 50; row++) {
            String card = generate(generator, row, Map.of());
            assertEquals(19, card.length(), card);
            assertTrue(card.matches("\\d{19}"), card);
            assertEquals(BankCardGenerator.luhn(card.substring(0, 18)), card.charAt(18),
                    "Luhn 校验位应正确：" + card);
        }
    }

    @Test
    void usccPassesChecksum() {
        UsccGenerator generator = new UsccGenerator();
        for (long row = 0; row < 50; row++) {
            String code = generate(generator, row, Map.of());
            assertEquals(18, code.length(), code);
            for (char c : code.toCharArray()) {
                assertTrue(UsccGenerator.CODE_CHARS.indexOf(c) >= 0, "字符应在合法字符集内：" + code);
            }
            assertEquals(UsccGenerator.checkDigit(code.substring(0, 17)), code.charAt(17),
                    "校验码应正确：" + code);
        }
    }

    @Test
    void differentRowsProduceDifferentValues() {
        assertNotEquals(generate(new IdCardGenerator(), 1, Map.of()),
                generate(new IdCardGenerator(), 2, Map.of()), "不同行应产出不同身份证");
    }

    @Test
    void allCommonGeneratorsSatisfyContract() {
        GeneratorContract.verify(new IdCardGenerator(), new FakeGenContext("客户", "证件号", 3L, Map.of()));
        GeneratorContract.verify(new PhoneGenerator(), new FakeGenContext("客户", "手机号", 3L, Map.of()));
        GeneratorContract.verify(new EmailGenerator(), new FakeGenContext("客户", "邮箱", 3L, Map.of()));
        GeneratorContract.verify(new NameGenerator(), new FakeGenContext("客户", "姓名", 3L, Map.of()));
        GeneratorContract.verify(new AddressGenerator(), new FakeGenContext("客户", "地址", 3L, Map.of()));
        GeneratorContract.verify(new BankCardGenerator(), new FakeGenContext("客户", "卡号", 3L, Map.of()));
        GeneratorContract.verify(new UsccGenerator(), new FakeGenContext("客户", "信用代码", 3L, Map.of()));
    }
}
