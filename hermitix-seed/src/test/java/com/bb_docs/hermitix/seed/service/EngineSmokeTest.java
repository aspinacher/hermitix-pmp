package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkContextImpl;
import com.bb_docs.hermitix.seed.plugin.builtin.ConstGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.DateGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.DecimalGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.EnumGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.IntGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.StringGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.CsvSink;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端冒烟：引擎 + 内置生成器 + CSV 输出端。 */
class EngineSmokeTest {

    private static GeneratorRegistry registry() {
        GeneratorRegistry r = new GeneratorRegistry();
        r.register(new SeqGenerator());
        r.register(new ConstGenerator());
        r.register(new EnumGenerator());
        r.register(new IntGenerator());
        r.register(new DecimalGenerator());
        r.register(new DateGenerator());
        r.register(new StringGenerator());
        return r;
    }

    private static EntityDef orders() {
        return new EntityDef("订单", 5, List.of(
                new FieldDef("机构号", "const", Map.of("value", "0012")),
                new FieldDef("订单号", "seq", Map.of("prefix", "OD", "width", 6)),
                new FieldDef("状态", "enum", Map.of("values", List.of("待支付", "已支付", "已取消"))),
                new FieldDef("金额", "decimal", Map.of("min", 1, "max", 9999, "scale", 2)),
                new FieldDef("交易日期", "date", Map.of("from", "2026-01-01", "to", "2026-12-31")),
                new FieldDef("备注", "str", Map.of("minLen", 2, "maxLen", 6))
        ), List.of());
    }

    private static String runOnce(Path dir, long seed) throws Exception {
        Path out = dir.resolve("订单.csv");
        Engine engine = new Engine(registry(), Map.of(), seed);
        long rows = engine.run(orders(), new CsvSink(),
                new SinkContextImpl(out, StandardCharsets.UTF_8, Map.of()));
        assertEquals(5L, rows, "应生成 5 行");
        return Files.readString(out, StandardCharsets.UTF_8);
    }

    @Test
    void generatesFileWithExpectedRows(@TempDir Path dir) throws Exception {
        String content = runOnce(dir, 20261108L);
        String[] lines = content.split("\\R");
        assertEquals(5, lines.length, "应有 5 行数据");
        assertTrue(lines[0].startsWith("0012,OD000001,"), "首行应含常量与定宽序号：" + lines[0]);
        assertTrue(lines[4].contains("OD000005"), "第 5 行序号应为 OD000005：" + lines[4]);
    }

    @Test
    void reproducibleWithSameSeed(@TempDir Path dirA) throws Exception {
        Path dirB = Files.createTempDirectory("hermitix-seed-e2e-b");
        assertEquals(runOnce(dirA, 20261108L), runOnce(dirB, 20261108L),
                "同种子两次运行必须逐字节一致");
    }

    @Test
    void differentSeedChangesData(@TempDir Path dir) throws Exception {
        assertNotEquals(runOnce(dir.resolve("a"), 1L), runOnce(dir.resolve("b"), 2L),
                "不同种子应产生不同数据");
    }
}
