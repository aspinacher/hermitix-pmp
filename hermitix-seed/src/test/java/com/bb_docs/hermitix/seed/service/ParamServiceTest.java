package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 字段参数回写：**定向文本替换**，不重排脚本。 */
class ParamServiceTest {

    private static final String SCRIPT = """
            dataset("客户") {
                rows 5
                field "custNo", type: "seq", prefix: "C", width: 6
                field "年龄", type: "int", min: 1, max: 100
                field "金额", type: "decimal",
                    min: 1, max: 999,
                    scale: 2

                output "文件", sink: "fixed-file", path: "{entity}.txt",
                    columns: [
                        [field: "custNo", at: 0, len: 8]
                    ]
            }
            """;

    /**
     * **给生成器根本不读的参数 → 必须拒绝，不能悄悄写进脚本。**
     *
     * <p>实测（2026-11-11）：给 {@code dict} 字段 {@code param set unicorn 1}，
     * 它照写进脚本，而后 {@code check} 报「校验通过」、{@code run} 照常产出，
     * **没有任何一处会为这个参数变红**——它就那么安静地躺在脚本里，永不生效。
     * 这是 CLAUDE.md 坑 11「幽灵字段」的反方向：那回是"声明了不读"，
     * 这回是"用户写了个没人读的"。
     *
     * <p>报错必须**列出可用参数**——只说"不让设"而说不出该设什么，
     * 跟没有校验一样没用。
     */
    @Test
    void rejectsGhostParameterAndListsUsableOnes(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dict("城市") { values = ["北京", "上海"] }
                dataset("人员") {
                    rows 3
                    field "编号", type: "seq", prefix: "C", width: 5
                    field "城市", type: "dict", dict: "城市"
                }
                """, StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ParamService.write(script, "人员", "城市", "unicorn", 1,
                        DefaultPlugins.generators()));
        assertTrue(ex.getMessage().contains("unicorn"), ex.getMessage());
        assertTrue(ex.getMessage().contains("dict"), ex.getMessage());
        assertTrue(ex.getMessage().contains("pick"),
                "报错应列出该生成器可用的参数（dict 有 pick）：" + ex.getMessage());
        // 文件必须**一个字节都没动**：拒绝发生在写盘之前
        assertTrue(Files.readString(script, StandardCharsets.UTF_8).contains("type: \"dict\""),
                "被拒绝时脚本不应被改动");
        assertFalse(Files.readString(script, StandardCharsets.UTF_8).contains("unicorn"),
                "被拒绝时脚本里不该出现这个参数");
    }

    /** 真有的参数照旧能写——校验不能把合法写入全挡住。 */
    @Test
    void stillWritesParameterTheGeneratorActuallyReads(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t2.groovy");
        Files.writeString(script, """
                dict("城市") { values = ["北京", "上海"] }
                dataset("人员") {
                    rows 3
                    field "编号", type: "seq", prefix: "C", width: 5
                    field "城市", type: "dict", dict: "城市"
                }
                """, StandardCharsets.UTF_8);

        ParamService.write(script, "人员", "城市", "pick", 0.5,
                DefaultPlugins.generators());

        assertEquals(0, new java.math.BigDecimal("0.5")
                        .compareTo((java.math.BigDecimal)
                                ParamService.read(script, "人员", "城市").get("pick")),
                "pick 应写成 0.5");
    }

    /**
     * 生成器**未注册**（如第三方插件没装载）时必须放行。
     *
     * <p>那时我们无从判断它读不读这个参数，报错会把合法写入全挡住——
     * 宁可漏报，不要误报。（内置生成器全都实现了 {@code params()}，
     * 所以这条走的是"注册表里没有这个类型"的分支，即插件缺失的场景。）
     */
    @Test
    void allowsWriteWhenGeneratorIsNotInRegistry(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t3.groovy");
        Files.writeString(script, """
                dataset("x") { rows 3
                    field "a", type: "thirdparty-thing"
                }
                """, StandardCharsets.UTF_8);

        ParamService.write(script, "x", "a", "whatever", 1,
                DefaultPlugins.generators());
        assertEquals(1, ParamService.read(script, "x", "a").get("whatever"));
    }

    /** 不传真注册表时行为与从前完全一致（既有调用点不受影响）。 */
    @Test
    void writeWithoutRegistrySkipsValidation(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t4.groovy");
        Files.writeString(script, """
                dict("城市") { values = ["北京"] }
                dataset("人员") { rows 3
                    field "城市", type: "dict", dict: "城市"
                }
                """, StandardCharsets.UTF_8);

        ParamService.write(script, "人员", "城市", "unicorn", 1);
        assertEquals(1, ParamService.read(script, "人员", "城市").get("unicorn"));
    }

    @Test
    void replacesExistingValueAndNothingElseChanges() {
        String updated = ParamService.rewrite(SCRIPT, "客户", "年龄", "max", 200);

        assertTrue(updated.contains("field \"年龄\", type: \"int\", min: 1, max: 200"), updated);
        assertEquals(SCRIPT.replace("max: 100", "max: 200"), updated,
                "除目标值外，整份脚本应逐字符不变（不重排、不重格式化）");
    }

    @Test
    void insertsNewParameterRightAfterFieldName() {
        String updated = ParamService.rewrite(SCRIPT, "客户", "年龄", "nullRate", 0.2);

        assertTrue(updated.contains("field \"年龄\", nullRate: 0.2, type: \"int\", min: 1, max: 100"),
                updated);
        assertEquals(SCRIPT.replace("field \"年龄\", type:", "field \"年龄\", nullRate: 0.2, type:"),
                updated);
    }

    @Test
    void handlesFieldDeclaredAcrossMultipleLines() {
        String updated = ParamService.rewrite(SCRIPT, "客户", "金额", "scale", 3);

        assertTrue(updated.contains("scale: 3"), updated);
        assertTrue(updated.contains("min: 1, max: 999,"), "多行声明的其它行不应被动");
        assertEquals(SCRIPT.replace("scale: 2", "scale: 3"), updated);
    }

    @Test
    void doesNotTouchOutputColumnsList() {
        // columns 里也有 [field: "custNo", ...]，但那是 output 的列定义，不是字段声明
        String updated = ParamService.rewrite(SCRIPT, "客户", "custNo", "width", 9);

        assertTrue(updated.contains("field \"custNo\", type: \"seq\", prefix: \"C\", width: 9"), updated);
        assertTrue(updated.contains("at: 0, len: 8"), "列定义不应被改动：" + updated);
        assertEquals(SCRIPT.replace("width: 6", "width: 9"), updated);
    }

    @Test
    void readAndWriteRoundTripThroughDisk(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("客户.groovy");
        Files.writeString(file, SCRIPT, StandardCharsets.UTF_8);

        Map<String, Object> before = ParamService.read(file, "客户", "年龄");
        assertEquals("int", before.get("type"));
        assertEquals(100, before.get("max"));

        ParamService.write(file, "客户", "年龄", "max", 200);
        ParamService.write(file, "客户", "年龄", "nullRate", 0.5);

        ScriptDef script = new ScriptLoader().load(file);
        Map<String, Object> params = script.entities().get(0).fields().stream()
                .filter(f -> f.name().equals("年龄")).findFirst().orElseThrow().params();
        assertEquals(200, params.get("max"), "回写后应能重新载入并读到新值");
        // 注意：Groovy 把小数面量解析为 BigDecimal，这里按数值比较
        assertEquals(0.5, ((Number) params.get("nullRate")).doubleValue(), 1e-9);
    }

    @Test
    void unknownEntityOrFieldFails() {
        assertThrows(IllegalArgumentException.class,
                () -> ParamService.rewrite(SCRIPT, "不存在的实体", "年龄", "max", 1));
        assertThrows(IllegalArgumentException.class,
                () -> ParamService.rewrite(SCRIPT, "客户", "不存在的字段", "max", 1));
    }

    @Test
    void renderQuotesStringsAndLists() {
        assertEquals("\"中文\"", ParamService.render("中文"));
        assertEquals("42", ParamService.render(42));
        assertEquals("true", ParamService.render(true));
        assertEquals("[\"金卡\", \"银卡\"]", ParamService.render(List.of("金卡", "银卡")));
        assertEquals("null", ParamService.render(null));
    }

    @Test
    void rewritingIsIdempotentForSameValue() {
        String once = ParamService.rewrite(SCRIPT, "客户", "年龄", "max", 100);
        assertFalse(once.contains("max: 100, max"), "不应重复插入：" + once);
        assertEquals(SCRIPT, once, "写入与当前值相同的参数应得到原脚本");
    }

    /**
     * GBK 脚本必须**按原编码读写**，不能悄悄转成 UTF-8。
     *
     * <p>param set 是就地改写用户文件：读时按错编码不只是报错，一旦读成功就会把
     * 整个文件按 UTF-8 写回——git diff 里每一行都变红，而用户只改了一个值。
     * 这条钉住「编码不变」，是比「改对了」更该守的性质。
     *
     * <p>注意前提校验要用**严格解码**（REPORT）：{@code new String(bytes, UTF_8)}
     * 默认是 REPLACE，再坏的字节也只会变成 U+FFFD、不抛异常，拿它当前提会永远通过。
     */
    @Test
    void gbkScriptIsRewrittenInPlaceWithoutTranscoding(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path script = dir.resolve("t.groovy");
        Files.write(script, SCRIPT.getBytes(gbk));
        byte[] before = Files.readAllBytes(script);
        assertFalse(strictlyDecodes(before, StandardCharsets.UTF_8),
                "前提：这份脚本确实不是 UTF-8，否则本条是空转");
        assertTrue(strictlyDecodes(before, gbk), "前提：这份脚本确实能按 GBK 严格解码");

        ParamService.write(script, "客户", "custNo", "width", 8);

        byte[] after = Files.readAllBytes(script);
        // 仍是 GBK（不是被转成 UTF-8）
        assertFalse(strictlyDecodes(after, StandardCharsets.UTF_8),
                "写回后应保持原编码，而不是转成 UTF-8");
        // 只有目标值变了，其余字节原样
        String text = new String(after, gbk);
        assertTrue(text.contains("width: 8"), "目标参数应被改掉：" + text);
        assertTrue(text.contains("dataset(\"客户\")"), "其余内容应原样保留：" + text);
    }

    /** 严格解码：有一个非法字节就判 false（与 TextReader 探测用同一口径）。 */
    private static boolean strictlyDecodes(byte[] bytes, Charset cs) {
        try {
            cs.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    /** UTF-8 脚本的行为不能被「兼容 GBK」改动：仍按 UTF-8 写回。 */
    @Test
    void utf8ScriptStaysUtf8(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);

        ParamService.write(script, "客户", "custNo", "width", 8);

        byte[] after = Files.readAllBytes(script);
        String text = new String(after, StandardCharsets.UTF_8);   // 解不出来就是被转码了
        assertTrue(text.contains("width: 8"));
        assertTrue(text.contains("dataset(\"客户\")"));
    }
}
