package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.DictRegistry;
import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.DictGenerator;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 字典生成器与按行号取值（见 docs/09 §2）。 */
class DictTest {

    private static final List<String> LEVELS = List.of("金卡", "银卡", "普通");

    private static GeneratorRegistry generators() {
        GeneratorRegistry registry = new GeneratorRegistry();
        registry.register(new DictGenerator());
        return registry;
    }

    private static EntityDef entity() {
        return new EntityDef("t", 6, List.of(
                new FieldDef("等级", "dict", Map.of("dict", "等级"))), List.of());
    }

    private static DictRegistry levels() {
        DictRegistry registry = new DictRegistry();
        registry.register("等级", LEVELS);
        return registry;
    }

    private static List<String> collect(EntityDef entity, DictRegistry dicts, long seed) {
        List<String> values = new ArrayList<>();
        new Engine(generators(), Map.of(), seed, List.of(entity), dicts, 1000)
                .generate(entity, row -> values.add(row.value("等级").asText()));
        return values;
    }

    @Test
    void cyclePickControlsRatioExactly() {
        assertEquals(List.of("金卡", "银卡", "普通", "金卡", "银卡", "普通"),
                collect(entity(), levels(), 1L),
                "顺序取应精确控制各值占比");
    }

    @Test
    void randomPickIsDeterministic() {
        EntityDef random = new EntityDef("t", 6, List.of(
                new FieldDef("等级", "dict", Map.of("dict", "等级", "pick", "random"))), List.of());
        assertEquals(collect(random, levels(), 7L), collect(random, levels(), 7L),
                "随机取也必须可复现");
    }

    @Test
    void unknownDictFails() {
        Engine engine = new Engine(generators(), Map.of(), 1L, List.of(entity()), new DictRegistry(), 1000);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> engine.evalRow(entity(), 0, 0));
        assertTrue(ex.getMessage().contains("未声明的字典"), ex.getMessage());
    }

    @Test
    void loadsInlineDictFromScript(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("d.groovy");
        Files.writeString(script, """
                dict("等级") {
                    from "inline"
                    values "金卡", "银卡"
                }
                dataset("t") {
                    rows 4
                    field "等级", type: "dict", dict: "等级"
                }
                """, StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(script);
        assertEquals(1, def.dicts().size());
        assertEquals(List.of("金卡", "银卡"), DictLoader.load(def.dicts()).values("等级"));
    }

    @Test
    void loadsFileDict(@TempDir Path dir) throws Exception {
        Path dictFile = dir.resolve("机构号.csv");
        Files.writeString(dictFile, "0012,某支行\n0013,另一支行\n\n0014,第三支行\n",
                StandardCharsets.UTF_8);
        Path script = dir.resolve("f.groovy");
        Files.writeString(script, """
                dict("机构号") {
                    from "file"
                    path "%s"
                }
                dataset("t") {
                    rows 3
                    field "机构号", type: "dict", dict: "机构号"
                }
                """.formatted(dictFile.toString().replace("\\", "/")), StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(script);
        // 每行取第一个字段、跳过空行
        assertEquals(List.of("0012", "0013", "0014"), DictLoader.load(def.dicts()).values("机构号"));
    }
}
