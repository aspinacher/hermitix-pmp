package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.RefGenerator;
import com.bb_docs.hermitix.seed.plugin.builtin.SeqGenerator;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PreviewServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 14, 30, 5);

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new SeqGenerator());
        registry.register(new RefGenerator());
        return registry;
    }

    private static ScriptDef script() {
        EntityDef customer = new EntityDef("客户", 1000, List.of(
                new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 6))), List.of());
        EntityDef reconciliation = new EntityDef("对账", 3, List.of(
                new FieldDef("orderNo", "seq", Map.of("prefix", "OD", "width", 6)),
                new FieldDef("custId", "ref", Map.of("from", "客户", "field", "custNo", "by", "mod(1000)"))),
                List.of(new OutputDef("对账文件", "fixed-file", "{entity}.txt", Map.of(
                        "encoding", "GBK",
                        "lineSep", "LF",
                        "columns", List.of(
                                Map.of("field", "orderNo", "at", 0, "len", 8),
                                Map.of("field", "custId", "at", 8, "len", 7))))));
        return new ScriptDef("对账", List.of(customer, reconciliation));
    }

    private static PreviewService.Preview preview(int n) {
        ScriptDef def = script();
        EntityDef reconciliation = def.entities().get(1);
        return new PreviewService(generators()).preview(def, reconciliation, reconciliation.outputs().get(0), n,
                new RunOptions(Map.of(), 20261108L, Path.of("."), null, NOW));
    }

    @Test
    void previewsFixedLengthRows() {
        PreviewService.Preview preview = preview(3);
        assertEquals(15, preview.width(), "字节宽度");
        assertEquals(List.of(0, 8), preview.columnStarts());
        assertEquals(List.of("OD000001C000001", "OD000002C000002", "OD000003C000003"), preview.lines());
    }

    @Test
    void previewHonoursRowLimit() {
        assertEquals(2, preview(2).lines().size());
    }

    @Test
    void rulerMarksColumnStarts() {
        List<String> ruler = PreviewService.ruler(15, List.of(0, 8));
        assertEquals("012345678901234", ruler.get(0));
        assertEquals("|" + " ".repeat(7) + "|" + " ".repeat(6), ruler.get(1));
    }
}
