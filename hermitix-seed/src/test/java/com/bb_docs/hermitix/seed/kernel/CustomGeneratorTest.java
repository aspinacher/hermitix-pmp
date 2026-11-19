package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.plugin.builtin.CustomGenerator;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 逃生舱 custom 生成器（docs/26 §23 选项 A、docs/32 MDU-11）：
 * 声明式 DSL 覆盖不了的场景，用户写 Groovy 闭包按行算值。
 *
 * <p>**用真实脚本而不是 Java 里手造闭包**：闭包由 {@code ScriptLoader} 执行脚本产生，
 * 与用户实际用法完全一致（Java 侧 new Closure 要走 doCall 签名，是另一条路且容易
 * 与真实 payload 脱节——测试的价值正在于逼真）。
 */
class CustomGeneratorTest {

    /** 跑一次生成，返回该字段取到的值。 */
    private static String runOnce(Path scriptFile, long seed, GeneratorRegistry registry,
                                 Map<String, String> params, String fieldName)
            throws Exception {
        com.bb_docs.hermitix.seed.spi.model.ScriptDef def =
                new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile);
        var entity = def.entities().get(0);
        Engine engine = new Engine(registry, params, seed, def.entities(),
                new DictRegistry(), 100);
        List<com.bb_docs.hermitix.seed.spi.RowData> rows = new java.util.ArrayList<>();
        engine.generate(entity, rows::add);
        return rows.get(0).value(fieldName).asText();
    }

    private static Path writeScript(Path dir, String body) throws Exception {
        Path file = dir.resolve("custom_test.groovy");
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return file;
    }

    private static final String SCRIPT = """
            dataset("订单") {
                rows 3
                field "单价", type: "const", value: "100.00"
                field "折后价", type: "custom", generate: { f ->
                    def price = f.field("单价").asText() as java.math.BigDecimal
                    price * 0.8
                }
                output "csv", sink: "csv", path: "x.csv"
            }
            """;

    /** 闭包读同行字段 + 算数：声明式做不到的「字段间运算」就此可行。 */
    @Test
    void closureComputesAcrossFields(@TempDir Path dir) throws Exception {
        String result = runOnce(writeScript(dir, SCRIPT), 1L,
                DefaultPlugins.generators(), Map.of(), "折后价");
        assertEquals("80.000", result);
    }

    /** 确定性：同种子两次跑结果一致（纯函数契约——不分片不复现就红了）。 */
    @Test
    void deterministicWithSameSeed(@TempDir Path dir) throws Exception {
        Path file = writeScript(dir, SCRIPT);
        String first = runOnce(file, 7L, DefaultPlugins.generators(), Map.of(), "折后价");
        String second = runOnce(file, 7L, DefaultPlugins.generators(), Map.of(), "折后价");
        assertEquals(first, second, "同种子两次跑必须一致");
    }

    /** 不同种子 → 不同 rng 流：闭包里用 rng 也能复现（此处证 rng 可达）。 */
    @Test
    void rngIsReachableInsideClosure(@TempDir Path dir) throws Exception {
        String result = runOnce(writeScript(dir, """
                dataset("订单") {
                    rows 3
                    field "折扣", type: "custom", generate: { f ->
                        f.rng().nextInt(1, 100)
                    }
                }
                """), 3L, DefaultPlugins.generators(), Map.of(), "折扣");
        int discount = Integer.parseInt(result);
        assertTrue(discount >= 1 && discount < 100, "折扣应在 [1,100)：" + discount);
    }

    /** 分片并行与串行逐行一致（custom 修饰层不破坏分片等价）。 */
    @Test
    void shardedEqualsSerial(@TempDir Path dir) throws Exception {
        var def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript(dir, SCRIPT));
        var entity = def.entities().get(0);
        GeneratorRegistry registry = DefaultPlugins.generators();

        List<Value> serial = new java.util.ArrayList<>();
        new Engine(registry, Map.of(), 5L, def.entities(), new DictRegistry(), 100)
                .generate(entity, row -> serial.add(row.value("折后价")));

        List<Value> sharded = new java.util.ArrayList<>();
        new Engine(registry, Map.of(), 5L, def.entities(), new DictRegistry(), 100)
                .generateSharded(entity, 3, row -> sharded.add(row.value("折后价")));

        assertEquals(serial.size(), sharded.size(), "行数应一致");
        for (int i = 0; i < serial.size(); i++) {
            assertEquals(serial.get(i).asText(), sharded.get(i).asText(),
                    "第 " + i + " 行分片与串行不一致");
        }
    }

    /** params() 空表如实在案：闭包本身就是配置（CustomGenerator 的契约）。 */
    @Test
    void noDeclaredParams() {
        assertTrue(new CustomGenerator().params().isEmpty());
    }

    /**
     * 缺 generate 闭包：静态阶段由 ScriptValidator 的 **CUS10** 拦（沙箱不报——
     * 它只管危险载荷；缺参数是语法/配置问题）。测校验器而不是 loader：
     * loader 对「字段没有 generate」是**合法**结构（引擎运行时才抱怨）。
     */
    @Test
    void missingClosureFailsAtStaticCheck(@TempDir Path dir) throws Exception {
        Path file = writeScript(dir, """
                dataset("订单") {
                    rows 1
                    field "折后价", type: "custom"
                }
                """);
        var def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(file);
        var issues = new com.bb_docs.hermitix.seed.service.ScriptValidator(
                DefaultPlugins.generators(), DefaultPlugins.sinks()).validate(def);
        assertTrue(issues.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-CUS10")),
                "缺 generate 闭包应报 CUS10：" + issues);
    }
}
