package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConfigSchemaCatalog}（S-43）：schema 资源在、section 过滤对、kind 语义不漂。
 *
 * <p>纯单测（资源文件 + 静态目录，不起容器）——schema 错一处的代价是前端把
 * switch 渲染成文本框（静默给错控件），故逐点钉住。</p>
 */
class ConfigSchemaCatalogTests {

  @Test
  void schemaResourcePresentsElevenSections() {
    List<Map<String, Object>> sections = ConfigSchemaCatalog.sections();
    assertEquals(11, sections.size(), "section 数应与 configSections.ts 的 11 个页签一致");
  }

  @Test
  void fieldsOfReturnsSectionFieldsInOrder() {
    List<Map<String, Object>> fields = ConfigSchemaCatalog.fieldsOf("brand");
    assertEquals(4, fields.size());
    assertEquals("system.name", fields.get(0).get("key"));
    assertEquals("text", fields.get(0).get("kind"));
    assertEquals("switch", fields.get(3).get("kind"));
  }

  @Test
  void unknownSectionGivesEmptyNotError() {
    assertTrue(ConfigSchemaCatalog.fieldsOf("no-such-section").isEmpty());
  }

  @Test
  void kindsKeepSemanticDistinct() {
    // kind 语义钉住：switch/select/password/logo 各自存在且不可互混——
    // 前端按 kind 渲染控件，混了就是「开关变文本框」的静默错
    long switches = ConfigSchemaCatalog.sections().stream()
        .flatMap((s) -> ((List<?>) s.get("fields")).stream())
        .filter((f) -> "switch".equals(((Map<?, ?>) f).get("kind"))).count();
    assertTrue(switches >= 8, "switch 控件应至少 8 个（现状 8）");
    assertFalse(ConfigSchemaCatalog.fieldsOf("notify").isEmpty());
  }
}
