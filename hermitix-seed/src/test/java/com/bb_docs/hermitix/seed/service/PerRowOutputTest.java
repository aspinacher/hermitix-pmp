package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 每行一文件/一图（命名含 {值:字段}）。 */
class PerRowOutputTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    @Test
    void writesOneImagePerRow(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("qrcode.groovy");
        Files.writeString(scriptFile, """
                dataset("客户") {
                    rows 3
                    field "custNo", type: "seq", prefix: "C", width: 4
                    output "二维码", sink: "image", path: "qrcode/{值:custNo}.png",
                        width: 100, height: 100, qr: "custNo"
                }
                """, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(scriptFile);
        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null, NOW));

        assertEquals(3, result.files().size(), "每行应产出一张图片");
        assertTrue(Files.exists(result.batchDir().resolve("qrcode/C0001.png")), result.files().toString());
        assertTrue(Files.exists(result.batchDir().resolve("qrcode/C0003.png")));
    }
}
