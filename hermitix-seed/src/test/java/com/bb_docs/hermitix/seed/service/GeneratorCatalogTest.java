package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GeneratorCatalog 与注册表的一致性（docs/26 §17 同族）：三端表单由
 * {@code params()} + Catalog 共同驱动，**漏登记不报错**——GUI/Web 下拉就是缺一项。
 *
 * <p>本测试把「每个已注册类型都有中文标签与说明」变成机械事实。custom 逃生舱
 * 曾漏登记一整轮（有生成器、无条目），本测试即那次教训的产物。
 */
class GeneratorCatalogTest {

    private static GeneratorRegistry registry() {
        return DefaultPlugins.generators();
    }

    /** 注册表里的每个类型都必须在 Catalog 有条目（label + description 都非空）。 */
    @Test
    void everyRegisteredTypeIsCatalogued() {
        Set<String> registered = registry().types();
        Set<String> missing = new TreeSet<>();
        for (String type : registered) {
            if (GeneratorCatalog.label(type).equals(type)
                    || GeneratorCatalog.description(type).isEmpty()) {
                missing.add(type);
            }
        }
        assertTrue(missing.isEmpty(), "这些已注册类型缺 Catalog 条目（三端表单会缺项）："
                + missing + "；已知类型：" + GeneratorCatalog.knownTypes());
    }

    /** Catalog 不得有「注册表里没有」的幽灵条目。 */
    @Test
    void noGhostEntries() {
        Set<String> registered = registry().types();
        Set<String> ghosts = new TreeSet<>(GeneratorCatalog.knownTypes());
        ghosts.removeAll(registered);
        assertTrue(ghosts.isEmpty(), "Catalog 有注册表里不存在的类型：" + ghosts);
    }

    /** 中文标签必须唯一（下拉里两个同名项用户分不清）。 */
    @Test
    void labelsAreUnique() {
        Set<String> labels = new TreeSet<>();
        for (String type : GeneratorCatalog.knownTypes()) {
            assertTrue(labels.add(GeneratorCatalog.label(type)),
                    "标签重复：" + GeneratorCatalog.label(type) + "（" + type + "）");
        }
    }

    /** custom 逃生舱条目齐备（2026-11-12 漏登记过一次，钉住）。 */
    @Test
    void customIsCatalogued() {
        assertFalse(GeneratorCatalog.description("custom").isEmpty(),
                "custom 应有说明（逃生舱入口，GUI/Web 要展示）");
        assertEquals("逃生舱", GeneratorCatalog.label("custom"));
    }

    /** name 的描述应跟上 rare/minority 两个参数的实际可配性。 */
    @Test
    void nameDescriptionMentionsPools() {
        String description = GeneratorCatalog.description("name");
        assertTrue(description.contains("生僻字") && description.contains("少数民族"),
                "name 说明应覆盖 rare/minority：" + description);
    }
}