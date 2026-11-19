package com.bb_docs.hermitix.seed.demo;

import com.bb_docs.hermitix.seed.testkit.FakeGenContext;
import com.bb_docs.hermitix.seed.testkit.GeneratorContract;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 示例插件的契约测试——第三方插件照此写即可（见 docs/13 §6、docs/23）。 */
class ExamplePlateGeneratorTest {

    @Test
    void satisfiesGeneratorContract() {
        GeneratorContract.verify(new ExamplePlateGenerator(),
                new FakeGenContext("车辆", "车牌号", 7L, Map.of()));
    }

    @Test
    void producesPlateLookingValue() {
        String plate = new ExamplePlateGenerator()
                .generate(new FakeGenContext("车辆", "车牌号", 1L, Map.of())).asText();
        assertTrue(plate.matches("[京沪粤浙苏][A-Z]\\d{5}"), "应形如「京A12345」，实际：" + plate);
    }
}
