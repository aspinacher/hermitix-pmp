package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 值修饰层（docs/32 MDU-10）：nullRate 空值注入。
 *
 * <p>验收三件：**语义**（逻辑类型保留的空值，各输出端按类型置空）、
 * **确定性**（同种子两次跑 null 分布一致、分片与串行一致——生成函数纯的约定
 * 在修饰层同样成立）、**边界**（0/1 两个极端 + 非法值报错）。
 */
class ValueDecoratorTest {

    /** 固定值生成器：排除随机干扰，只验证修饰层本身。 */
    private static final Generator CONST = new Generator() {
        @Override
        public String type() {
            return "const-test";
        }

        @Override
        public Value generate(GenContext ctx) {
            return Value.ofDecimal(new java.math.BigDecimal("12.34"));
        }
    };

    private static EntityDef entity(FieldDef field) {
        return new EntityDef("订单", 20, List.of(field), List.of());
    }

    private static Engine engine(EntityDef entity, GeneratorRegistry registry, long seed) {
        return new Engine(registry, Map.of(), seed, List.of(entity), 100);
    }

    private static GeneratorRegistry registryWith(Generator generator) {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(generator);
        return registry;
    }

    /** nullRate=1.0：全部空值，且逻辑类型保留（JDBC/Excel 按类型置空的依据）。 */
    @Test
    void nullRateOneGivesTypedNulls() {
        EntityDef entity = entity(new FieldDef("金额", "const-test", Map.of("nullRate", 1.0)));
        Engine engine = engine(entity, registryWith(CONST), 1L);

        List<RowData> rows = new java.util.ArrayList<>();
        engine.generate(entity, rows::add);

        assertEquals(20, rows.size());
        for (RowData row : rows) {
            Value value = row.value("金额");
            assertNotNull(value, "NamedValue/Value 本身不应为 null（各端按类型置空）");
            assertEquals(com.bb_docs.hermitix.seed.spi.model.FieldType.DECIMAL, value.type());
            assertNull(value.raw(), "应为逻辑类型保留的空值");
        }
    }

    /** nullRate=0：零开销透传，一个空值都没有。 */
    @Test
    void nullRateZeroChangesNothing() {
        EntityDef entity = entity(new FieldDef("金额", "const-test", Map.of("nullRate", 0.0)));
        Engine engine = engine(entity, registryWith(CONST), 1L);

        List<RowData> rows = new java.util.ArrayList<>();
        engine.generate(entity, rows::add);
        for (RowData row : rows) {
            assertEquals("12.34", row.value("金额").asText());
        }
    }

    /** 确定性：同种子 null 分布一致；分片与串行逐行一致。 */
    @Test
    void nullPatternIsDeterministicAndShardStable() {
        EntityDef entity = entity(new FieldDef("金额", "const-test", Map.of("nullRate", 0.4)));
        GeneratorRegistry registry = registryWith(CONST);

        List<Boolean> serial = nullMask(entity, engine(entity, registry, 7L));
        List<Boolean> serialAgain = nullMask(entity, engine(entity, registry, 7L));
        assertEquals(serial, serialAgain, "同种子 null 分布必须一致");

        Engine sharded = engine(entity, registry, 7L);
        List<Boolean> viaShards = new java.util.ArrayList<>();
        sharded.generateSharded(entity, 4, row -> viaShards.add(row.value("金额").raw() == null));
        assertEquals(serial, viaShards, "分片与串行的 null 分布必须逐行一致");
    }

    private static List<Boolean> nullMask(EntityDef entity, Engine engine) {
        List<Boolean> mask = new java.util.ArrayList<>();
        engine.generate(entity, row -> mask.add(row.value("金额").raw() == null));
        return mask;
    }

    /** 非法 rate 在运行期也有防御性报错（静态由 check 的 CHK12 拦截）。 */
    @Test
    void outOfRangeRateFailsAtRuntime() {
        EntityDef entity = entity(new FieldDef("金额", "const-test", Map.of("nullRate", 1.5)));
        Engine engine = engine(entity, registryWith(CONST), 1L);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> engine.generate(entity, row -> { }));
        assertTrue(e.getMessage().contains("nullRate"), e.getMessage());
    }

    // ---- edgeRate 边界值注入（docs/31 #31 的半场）----

    /** 边界 injection 的现实校验：edgeRate=1.0 时每行值必落在声明区间的某一端。 */
    @Test
    void intEdgeValuesAreBounds() {
        for (Value v : edgeRows("int", Map.of("min", 5, "max", 9, "edgeRate", 1.0))) {
            String t = v.asText();
            assertTrue("5".equals(t) || "9".equals(t), "边界值应为 min 或 max：" + t);
        }
    }

    @Test
    void decimalEdgeValuesAreBounds() {
        for (Value v : edgeRows("decimal",
                Map.of("min", "1.00", "max", "9.99", "edgeRate", 1.0))) {
            String t = v.asText();
            assertTrue("1.00".equals(t) || "9.99".equals(t), "边界值应为 min 或 max：" + t);
        }
    }

    @Test
    void strEdgeLengthsAreBounds() {
        for (Value v : edgeRows("str",
                Map.of("minLen", 2, "maxLen", 6, "edgeRate", 1.0))) {
            int len = v.asText().length();
            assertTrue(len == 2 || len == 6, "边界长度应为 minLen 或 maxLen：" + len);
        }
    }

    @Test
    void enumEdgeValuesAreFirstAndLast() {
        for (Value v : edgeRows("enum", Map.of("values", "A,B,C", "edgeRate", 1.0))) {
            String t = v.asText();
            assertTrue("A".equals(t) || "C".equals(t), "边界值应为首或末：" + t);
        }
    }

    @Test
    void dateEdgeValuesAreFromAndTo() {
        for (Value v : edgeRows("date", Map.of(
                "from", "2026-01-01", "to", "2026-12-31",
                "format", "yyyy-MM-dd", "edgeRate", 1.0))) {
            String t = v.asText();
            assertTrue("2026-01-01".equals(t) || "2026-12-31".equals(t),
                    "边界值应为 from 或 to：" + t);
        }
    }

    /** edgeRate=0：与不带该参数的产物逐行一致（零开销透传）。 */
    @Test
    void edgeRateZeroKeepsOrdinaryDistribution() {
        EntityDef plain = entity(new FieldDef("v", "int", Map.of("min", 5, "max", 9)));
        EntityDef zero = entity(new FieldDef("v", "int", Map.of("min", 5, "max", 9,
                "edgeRate", 0.0)));
        List<Value> a = collect(plain, engine(plain, DefaultPlugins.generators(), 11L));
        List<Value> b = collect(zero, engine(zero, DefaultPlugins.generators(), 11L));
        assertEquals(texts(a), texts(b), "edgeRate=0 应与不配该参数逐行一致");
    }

    /** 确定性：同种子边界分布一致；分片与串行逐行一致（修饰层不破坏纯函数约定）。 */
    @Test
    void edgePatternIsDeterministicAndShardStable() {
        EntityDef entity = entity(new FieldDef("v", "int",
                Map.of("min", 5, "max", 9, "edgeRate", 0.5)));
        List<String> serial = texts(collect(entity, engine(entity, DefaultPlugins.generators(), 3L)));
        List<String> again = texts(collect(entity, engine(entity, DefaultPlugins.generators(), 3L)));
        assertEquals(serial, again, "同种子边界分布必须一致");

        Engine sharded = engine(entity, DefaultPlugins.generators(), 3L);
        List<Value> viaShards = new java.util.ArrayList<>();
        sharded.generateSharded(entity, 4, row -> viaShards.add(row.value("v")));
        assertEquals(serial, texts(viaShards), "分片与串行的边界分布必须逐行一致");
    }

    /** 边界 injection 与空值注入同时配：nullRate 优先（空值是更强的语义）。 */
    @Test
    void nullRateTakesPrecedenceOverEdge() {
        EntityDef entity = entity(new FieldDef("v", "int", Map.of(
                "min", 5, "max", 9, "nullRate", 1.0, "edgeRate", 1.0)));
        for (Value v : collect(entity, engine(entity, DefaultPlugins.generators(), 1L))) {
            assertNull(v.raw(), "nullRate=1.0 应全空（优先于边界）");
        }
    }

    /** 非法 edgeRate 运行期防御性报错（静态由 check 的 CHK13 拦截）。 */
    @Test
    void outOfRangeEdgeRateFailsAtRuntime() {
        EntityDef entity = entity(new FieldDef("v", "int", Map.of(
                "min", 5, "max", 9, "edgeRate", 1.5)));
        Engine engine = engine(entity, DefaultPlugins.generators(), 1L);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> engine.generate(entity, row -> { }));
        assertTrue(e.getMessage().contains("edgeRate"), e.getMessage());
    }

    /** 无边界可用的类型：edgeRate 不炸、原样透传（注入是锦上添花，不挡路）。 */
    @Test
    void typeWithoutBoundsPassesThrough() {
        // const 生成器没有 min/max 类边界参数
        EntityDef entity = entity(new FieldDef("v", "const",
                Map.of("value", "固定", "edgeRate", 1.0)));
        List<Value> rows = collect(entity, engine(entity, DefaultPlugins.generators(), 1L));
        assertEquals(20, rows.size());
        for (Value v : rows) {
            assertEquals("固定", v.asText());
        }
    }

    private static List<Value> edgeRows(String type, Map<String, Object> params) {
        EntityDef entity = entity(new FieldDef("v", type, params));
        return collect(entity, engine(entity, DefaultPlugins.generators(), 7L));
    }

    private static List<Value> collect(EntityDef entity, Engine engine) {
        List<Value> out = new java.util.ArrayList<>();
        engine.generate(entity, row -> out.add(row.value("v")));
        return out;
    }

    private static List<String> texts(List<Value> values) {
        return values.stream().map(Value::asText).toList();
    }

    // ---- width 全半角（docs/31 #16）----

    /** full：ASCII 可见字符全角化（测「全角炸弹」：下游 trim/长度/编码都可能炸）。 */
    @Test
    void widthFullConvertsAscii() {
        List<Value> rows = widthRows(Map.of("value", "AB12", "widthMode", "full"));
        for (Value v : rows) {
            String t = v.asText();
            assertEquals(4, t.length());
            assertTrue(t.chars().allMatch(c -> c >= 0xFF01 && c <= 0xFF5E),
                    "全部字符应为全角区（0xFF01-0xFF5E）：" + t);
        }
    }

    /** half：全角字符半角化（测「下游只吃 ASCII」的修复场景）。 */
    @Test
    void widthHalfConvertsFull() {
        List<Value> rows = widthRows(Map.of("value", "ＡＢ１２", "widthMode", "half"));
        for (Value v : rows) {
            assertEquals("AB12", v.asText());
        }
    }

    /** mixed：按行号奇偶交替（偶数原样、奇数全角）——真实数据本来就混合。 */
    @Test
    void widthMixedAlternatesByRowIndex() {
        List<Value> rows = widthRows(Map.of("value", "AB", "widthMode", "mixed"));
        assertEquals(20, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            String t = rows.get(i).asText();
            if (i % 2 == 0) {
                assertEquals("AB", t, "偶数行应原样");
            } else {
                assertTrue(t.chars().allMatch(c -> c >= 0xFF01 && c <= 0xFF5E),
                        "奇数行应全角化：" + t);
            }
        }
    }

    /** 中文不应被误转（转换只作用于 ASCII ↔ 全角区，不动表中的中文）。 */
    @Test
    void widthFullKeepsChineseIntact() {
        List<Value> rows = widthRows(Map.of("value", "客户A", "widthMode", "full"));
        for (Value v : rows) {
            String t = v.asText();
            assertTrue(t.startsWith("客户"), "中文前缀应保留：" + t);
            assertEquals(0xFF21, (int) t.charAt(2), "A 应转全角");
        }
    }

    /** 空串不转（零开销早退）。 */
    @Test
    void widthOnEmptyStaysEmpty() {
        List<Value> rows = widthRows(Map.of("value", "", "widthMode", "full"));
        for (Value v : rows) {
            assertEquals("", v.asText());
        }
    }

    /** 非法 width 运行期报错（静态由 check 的 CHK14 拦截）。 */
    @Test
    void invalidWidthFailsAtRuntime() {
        EntityDef entity = entity(new FieldDef("v", "const",
                Map.of("value", "x", "widthMode", "wide")));
        Engine engine = engine(entity, DefaultPlugins.generators(), 1L);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> engine.generate(entity, row -> { }));
        assertTrue(e.getMessage().contains("width"), e.getMessage());
    }

    private static List<Value> widthRows(Map<String, Object> params) {
        EntityDef entity = entity(new FieldDef("v", "const", params));
        return collect(entity, engine(entity, DefaultPlugins.generators(), 7L));
    }
}
