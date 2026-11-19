package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.IntGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.StringGenerator;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 字段级校验与 onFail 重掷（见 docs/09 §3.1）。 */
class FieldCheckTest {

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new IntGenerator());
        registry.register(new StringGenerator());
        return registry;
    }

    private static Engine engine(long seed) {
        return new Engine(generators(), Map.of(), seed);
    }

    private static EntityDef entity(FieldDef field) {
        return new EntityDef("t", 1, List.of(field), List.of());
    }

    private static final Map<String, Object> REROLL_ABOVE_90 = Map.of(
            "min", 0, "max", 99, "check", Map.of("min", 90));

    @Test
    void rerollsUntilCheckPasses() {
        EntityDef e = entity(new FieldDef("n", "int", REROLL_ABOVE_90));
        long value = ((Number) engine(20261108L).evalRow(e, 0, 0).value("n").raw()).longValue();
        assertTrue(value >= 90 && value <= 99, "重掷后应满足下限 90：" + value);
    }

    @Test
    void rerollIsReproducible() {
        EntityDef e = entity(new FieldDef("n", "int", REROLL_ABOVE_90));
        Value first = engine(7L).evalRow(e, 0, 0).value("n");
        Value second = engine(7L).evalRow(e, 0, 0).value("n");
        assertEquals(first.asText(), second.asText(), "同种子重掷结果必须一致");
    }

    /**
     * **`onFail: "mark"` 的实际语义只是"别让运行失败"——它不做任何标记。**
     *
     * <p>docs/09 §3.1 原写"保留但打标（写入报告，用于故意构造异常数据场景）"，
     * 2026-11-11 实测那半句**未实现**：产物与"完全不加 check"逐字节相同
     * （CLI 侧比对过 sha256），没有报告文件、清单里也没有字段能看出哪行被标记。
     *
     * <p>所以这条断言的是**当前真实语义**：值原样保留、不抛异常。
     * 它与"完全不配 check"的产出一致——这一点是特性而非 bug（且已登记
     * docs/26 §38 待决策：要不要真加标记，牵动 `RowData` 这个 SPI 表面）。
     */
    @Test
    void markPolicyKeepsValueAndDoesNotFail() {
        EntityDef marked = entity(new FieldDef("n", "int", Map.of(
                "min", 0, "max", 10, "check", Map.of("min", 1000, "onFail", "mark"))));
        Value v = engine(1L).evalRow(marked, 0, 0).value("n");
        assertNotNull(v, "mark 应当原样保留值");
        long n = ((Number) v.raw()).longValue();
        assertTrue(n >= 0 && n <= 10, "保留的就是生成器原本吐的值（0..10）：" + n);

        // 与"完全不配 check"同种子同值——证明它没有偷偷改数据
        EntityDef plain = entity(new FieldDef("n", "int", Map.of("min", 0, "max", 10)));
        assertEquals(engine(1L).evalRow(plain, 0, 0).value("n").asText(), v.asText(),
                "mark 不应改变取到的值（与无 check 一致）");
    }

    /** `skip` 明确报"暂不支持"，不能静默按 mark 处理。 */
    @Test
    void skipPolicyReportsUnsupported() {
        EntityDef e = entity(new FieldDef("n", "int", Map.of(
                "min", 0, "max", 10, "check", Map.of("min", 1000, "onFail", "skip"))));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> engine(1L).evalRow(e, 0, 0));
        assertTrue(ex.getMessage().contains("暂不支持"), ex.getMessage());
    }

    @Test
    void errorPolicyFailsImmediately() {
        EntityDef e = entity(new FieldDef("n", "int", Map.of(
                "min", 0, "max", 10, "check", Map.of("min", 1000, "onFail", "error"))));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> engine(1L).evalRow(e, 0, 0));
        assertTrue(ex.getMessage().contains("小于下限"), ex.getMessage());
    }

    @Test
    void rerollExhaustionFails() {
        EntityDef e = entity(new FieldDef("n", "int", Map.of(
                "min", 0, "max", 10, "check", Map.of("min", 1000))));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> engine(1L).evalRow(e, 0, 0));
        assertTrue(ex.getMessage().contains("重掷"), ex.getMessage());
    }

    @Test
    void notNullCheckPassesForNonEmpty() {
        EntityDef e = entity(new FieldDef("s", "str", Map.of(
                "minLen", 3, "maxLen", 3, "check", Map.of("notNull", true))));
        assertFalse(engine(1L).evalRow(e, 0, 0).value("s").isNull());
    }
}
