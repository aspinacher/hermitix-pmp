package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本加载的**解码**行为：按文件实际编码读，不能按平台默认。
 *
 * <p>{@code GroovyClassLoader.parseClass(File)} 内部按**平台默认编码**读文件，
 * {@code -Dfile.encoding=UTF-8} 管不到它——实测 GBK 脚本被解成
 * {@code U+FFFD U+037B U+FFFD}（客户），于是「脚本里没有实体：客户」，
 * 而脚本里明明有。更糟的是字段名/字典名/输出路径里的中文会变成替换字符，
 * **静默写进产物**——那比报错难查得多。
 */
class ScriptLoaderTest {

    private static final String GBK_SCRIPT = """
            dataset("客户") {
                rows 2
                field "城市", type: "str", prefix: "京"
                output "文件", sink: "csv"
            }
            """;

    /** GBK 脚本必须解出正确的实体名与字段名（不是替换字符）。 */
    @Test
    void gbkScriptDecodesToRealCharacters(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path script = dir.resolve("t.groovy");
        Files.write(script, GBK_SCRIPT.getBytes(gbk));

        ScriptDef def = new ScriptLoader().load(script);

        assertEquals(1, def.entities().size());
        EntityDef entity = def.entities().get(0);
        assertEquals("客户", entity.name(), "实体名应按 GBK 正确解出，而不是 U+FFFD");
        assertEquals("城市", entity.fields().get(0).name(), "字段名同理");
        assertEquals("文件", entity.outputs().get(0).name(), "输出名同理");
    }

    /** UTF-8 脚本行为不能因兼容 GBK 而改变。 */
    @Test
    void utf8ScriptStillLoads(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, GBK_SCRIPT, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(script);

        assertEquals("客户", def.entities().get(0).name());
        assertEquals("城市", def.entities().get(0).fields().get(0).name());
    }

    /**
     * 替换字符是「解码错了」的可靠信号——这条保证回归测试不是空转。
     *
     * <p>{@code new String(bytes, UTF_8)} 默认 REPLACE、永不抛异常，
     * 所以只能靠「结果里有没有 U+FFFD」来判断，见 ParamServiceTest 同款教训。
     */
    @Test
    void detectsReplacementCharacterAsDecodingFailure(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.write(script, GBK_SCRIPT.getBytes(Charset.forName("GBK")));

        // 前提：这份字节确实不是 UTF-8（严格解码失败），否则上一条是空转
        byte[] bytes = Files.readAllBytes(script);
        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(bytes)),
                "前提：GBK 字节应无法按 UTF-8 严格解码");
    }

    /** 缺失文件仍给可操作报错（不能被编码探测掩盖成别的错）。 */
    @Test
    void missingScriptReportsClearly(@TempDir Path dir) {
        Path missing = dir.resolve("没有这个文件.groovy");
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> new ScriptLoader().load(missing));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("没有这个文件.groovy"),
                "报错应带路径：" + ex.getMessage());
    }
}
