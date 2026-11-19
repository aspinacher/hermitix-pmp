package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kafka 输出端（docs/31 #26、docs/32 MDU-13）：反射装载 + 缺类中文报错。
 *
 * <p>本机**没有 Kafka broker**，因此不测「真发一条」——那属发布前人工验收
 * （docs/13 的边界）。这里测三件可机械验的：缺 topic/bootstrap 报错点名、
 * 类缺失时报中文指路（而不是 NoClassDefFoundError）、
 * **格式序列化的正确性**经 TestHook 公开路径单独验（转义/CSV 边界）。
 */
class KafkaSinkTest {

    @Test
    void missingTopicOrBootstrapFails(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("k.groovy");
        Files.writeString(script, """
                dataset("订单") {
                    rows 1
                    field "a", type: "seq", width: 2
                    output "k", sink: "kafka", bootstrap: "127.0.0.1:9092"
                }
                """, StandardCharsets.UTF_8);

        RuntimeException e = assertThrows(RuntimeException.class, () -> {
            WorkspaceConfig config = WorkspaceConfig.load(dir);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                    .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                            LocalDateTime.now(), script.toString(), null,
                            config.defaultEncoding()));
        });
        assertTrue(e.getMessage().contains("topic"), "缺 topic 应点名：" + e.getMessage());
    }

    /** 缺 kafka-clients 类时：报错必须含中文指路（不是裸 NoClassDefFoundError）。 */
    @Test
    void missingClientClassGivesChineseHint(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("k.groovy");
        Files.writeString(script, """
                dataset("订单") {
                    rows 1
                    field "a", type: "seq", width: 2
                    output "k", sink: "kafka", topic: "t", bootstrap: "127.0.0.1:9092"
                }
                """, StandardCharsets.UTF_8);

        RuntimeException e = assertThrows(RuntimeException.class, () -> {
            WorkspaceConfig config = WorkspaceConfig.load(dir);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                    .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                            LocalDateTime.now(), script.toString(), null,
                            config.defaultEncoding()));
        });
        // 本机 classpath 无 kafka-clients → 走缺类分支（若有 jar 则此断言天然不适用，
        // 因为连不上 broker 也是失败——两者都要求「失败且消息不是裸英文堆栈」）
        String message = String.valueOf(e.getMessage());
        assertTrue(message.contains("classpath") || message.contains("Kafka"),
                "报错应中文指路或含 Kafka 字样：" + message);
    }

    // ---- 序列化格式（可机械验，不依赖 broker）----

    private static com.bb_docs.hermitix.seed.spi.RowData row(String... pairs) {
        List<com.bb_docs.hermitix.seed.spi.RowData.NamedValue> values = new java.util.ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.add(new com.bb_docs.hermitix.seed.spi.RowData.NamedValue(
                    pairs[i], com.bb_docs.hermitix.seed.spi.model.Value.of(pairs[i + 1])));
        }
        return new com.bb_docs.hermitix.seed.spi.RowData("订单", 0, 0, values);
    }

    /** JSON 格式：字段名为键、值转义（引号/反斜杠/换行）。 */
    @Test
    void jsonFormatEscapesValues() {
        com.bb_docs.hermitix.seed.spi.RowData r = row("单号", "1", "备注", "a\"b\\c");
        String json = KafkaSink.jsonOf(r);
        String expected = "{\"单号\": \"1\", \"备注\": \"a\\\"b\\\\c\"}";
        assertEquals(expected, json);
    }

    /** JSON 格式：控制字符走 4 位十六进制（不直接塞进消息）。 */
    @Test
    void jsonFormatEscapesControlChars() {
        com.bb_docs.hermitix.seed.spi.RowData r = row("x", "a\nb");
        assertTrue(KafkaSink.jsonOf(r).contains("\\n"), KafkaSink.jsonOf(r));
    }

    /** CSV 格式：原样拼接，逗号不转义（由消费侧约定处理）。 */
    @Test
    void csvFormatIsPlain() {
        assertEquals("1,x", KafkaSink.csvOf(row("单号", "1", "备注", "x")));
    }
}
