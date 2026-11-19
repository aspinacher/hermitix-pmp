package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkContextImpl;
import com.bb_docs.hermitix.seed.plugin.builtin.ConstGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedFileSink;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端：引擎 + 内置生成器 + 定长文件输出端（GBK）。 */
class FixedFileEndToEndTest {

    private static final Charset GBK = Charset.forName("GBK");

    private static GeneratorRegistry registry() {
        GeneratorRegistry r = new GeneratorRegistry();
        r.register(new ConstGenerator());
        r.register(new SeqGenerator());
        r.register(new DecimalGenerator());
        return r;
    }

    private static EntityDef reconciliation() {
        return new EntityDef("对账", 3, List.of(
                new FieldDef("机构号", "const", Map.of("value", "0012")),
                new FieldDef("订单号", "seq", Map.of("prefix", "OD", "width", 6)),
                new FieldDef("金额", "decimal", Map.of("min", 1, "max", 9999, "scale", 2))
        ), List.of());
    }

    private static final List<ColumnSpec> LAYOUT = List.of(
            ColumnSpec.leftText("机构号", 0, 4),
            ColumnSpec.leftText("订单号", 4, 8),
            new ColumnSpec("金额", 12, 14, ColumnSpec.Align.RIGHT, '0', "0.00", 2));

    private static byte[] run(Path dir, long seed) {
        Path out = dir.resolve("对账.txt");
        new Engine(registry(), Map.of(), seed).run(reconciliation(), new FixedFileSink(),
                new SinkContextImpl(out, GBK, Map.of("columns", LAYOUT, "lineSep", "LF")));
        try {
            return Files.readAllBytes(out);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void generatesGbkFixedWidthFile(@TempDir Path dir) {
        String text = new String(run(dir, 20261108L), GBK);
        String[] lines = text.split("\\R");
        assertEquals(3, lines.length, "应有 3 行");
        for (String line : lines) {
            assertEquals(26, line.getBytes(GBK).length, "每行应恒为 26 字节：" + line);
        }
        assertTrue(lines[0].startsWith("0012OD000001"), "首行前缀应正确：" + lines[0]);
        assertTrue(lines[2].startsWith("0012OD000003"), "第 3 行序号应为 OD000003：" + lines[2]);
    }

    @Test
    void reproducibleWithSameSeed(@TempDir Path dirA) throws Exception {
        Path dirB = Files.createTempDirectory("hermitix-seed-fixed-b");
        assertEquals(new String(run(dirA, 42L), GBK), new String(run(dirB, 42L), GBK),
                "定长文件同种子两次运行必须逐字节一致");
    }
}
