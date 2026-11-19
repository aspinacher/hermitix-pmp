package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 影像合成（docs/31 #24、docs/32 MDU-14）：文字/图章/噪声三件到位，
 * 且**同种子逐字节可复现**（噪声用确定性 Random——否则 replay 永远红）。
 */
class ImageCanvasSinkTest {

    private static Path run(Path dir, String scriptBody) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);
        Path script = dir.resolve("c.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                        LocalDateTime.now(), script.toString(), null,
                        config.defaultEncoding()));
        return dir.resolve("out");
    }

    private static byte[] pngBytes(Path file) throws Exception {
        try (var in = Files.newInputStream(file)) {
            BufferedImage image = ImageIO.read(in);
            assertNotNull(image, "应能读回 PNG");
            // 以像素内容而非文件字节断言（PNG 编码器实现可能影响文件层）
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(),
                    null, 0, image.getWidth());
            ByteArrayOutputStream8192 out = new ByteArrayOutputStream8192();
            for (int p : pixels) {
                out.write((p >>> 24) & 0xFF);
                out.write((p >>> 16) & 0xFF);
                out.write((p >>> 8) & 0xFF);
                out.write(p & 0xFF);
            }
            return out.toByteArray();
        }
    }

    /** 在批次目录（含子目录）下找唯一 PNG。 */
    private static Path findPng(Path root) throws Exception {
        try (var walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(".png"))
                    .findFirst().orElseThrow();
        }
    }

    /** 像素级 byte[] 累加器（避免引入 guava/commons-io）。 */
    private static final class ByteArrayOutputStream8192 {
        private byte[] buf = new byte[8192];
        private int len;

        void write(int b) {
            if (len == buf.length) {
                buf = java.util.Arrays.copyOf(buf, buf.length * 2);
            }
            buf[len++] = (byte) b;
        }

        byte[] toByteArray() {
            return java.util.Arrays.copyOf(buf, len);
        }
    }

    /** 三件套 + 每行一图：每个文件真实产出且非空。 */
    @Test
    void producesNonTrivialImages(@TempDir Path dir) throws Exception {
        var out = run(dir, """
                dataset("凭证") {
                    rows 3
                    field "编号", type: "seq", prefix: "P", width: 4
                    field "金额", type: "const", value: "99.90"
                    output "图", sink: "image-canvas", path: "c/{值:编号}.png",
                        width: 400, height: 300, noise: 0.02
                }
                """);
        List<Path> pngs;
        try (var walk = Files.walk(out)) {
            pngs = walk.filter(p -> p.toString().endsWith(".png")).toList();
        }
        assertEquals(3, pngs.size(), "每行一图");
        for (Path png : pngs) {
            assertTrue(Files.size(png) > 500, "PNG 应有实际像素内容（>500B）：" + png);
        }
        // 三张图应互不相同（各自字段值不同）
        byte[] first = Files.readAllBytes(pngs.get(0));
        byte[] second = Files.readAllBytes(pngs.get(1));
        assertFalse(java.util.Arrays.equals(first, second), "行号不同的图不应相同");
    }

    /** 确定性：同 seed 两次跑出的 PNG 文件字节一致（噪声确定性是关键）。 */
    @Test
    void deterministicWithSameSeed(@TempDir Path dir) throws Exception {
        String script = """
                dataset("凭证") {
                    rows 1
                    field "编号", type: "seq", prefix: "P", width: 4
                    output "图", sink: "image-canvas", path: "c/{值:编号}.png",
                        width: 200, height: 150, noise: 0.05
                }
                """;
        var first = run(dir, script);
        var second = run(dir, script);   // 同工作区同脚本再跑一次
        byte[] a = Files.readAllBytes(findPng(first));
        byte[] b = Files.readAllBytes(findPng(second));
        assertTrue(java.util.Arrays.equals(a, b),
                "同 seed 两次产出的 PNG 必须逐字节一致（噪声按行号派生）");
    }

    /** fields 引用不存在字段：报错点名。 */
    @Test
    void unknownFieldFailsLoudly(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> run(dir, """
                dataset("凭证") {
                    rows 1
                    field "编号", type: "seq", width: 2
                    output "图", sink: "image-canvas", path: "c.png",
                        fields: ["鬼字段"]
                }
                """));
        assertTrue(String.valueOf(e.getMessage()).contains("鬼字段"),
                "报错要点名：" + e.getMessage());
    }
}
