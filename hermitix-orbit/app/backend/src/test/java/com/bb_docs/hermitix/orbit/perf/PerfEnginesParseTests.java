package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎清单解析 + **高级配置能力声明**（S-108）：第 6 段 `id|name|format|lang|ext|能力`。
 * 纯函数测试，不起库。能力＝高级配置页按引擎显隐各块的依据（不再写死 jmx）。
 */
class PerfEnginesParseTests {

    @SuppressWarnings("unchecked")
    private static List<String> advanced(Map<String, Object> engine) {
        return (List<String>) engine.get("advanced");
    }

    private static Map<String, Object> byId(List<Map<String, Object>> engines, String id) {
        return engines.stream().filter((e) -> id.equals(e.get("id"))).findFirst().orElseThrow();
    }

    @Test
    void builtinDefaultsGiveJmeterFullCapabilitiesAndOthersNone() {
        List<Map<String, Object>> engines = PerfSupport.parseEngines(PerfSupport.DEFAULT_ENGINES);
        assertEquals(4, engines.size());
        assertEquals(List.of("listeners", "engineVersion", "sink", "hosts", "variables"),
                advanced(byId(engines, "jmeter")));
        // 非 JMX 引擎的内置默认＝**空**（能力尚未端到端实现——空是诚实的默认）
        assertTrue(advanced(byId(engines, "k6")).isEmpty());
        assertTrue(advanced(byId(engines, "gatling")).isEmpty());
        assertTrue(advanced(byId(engines, "locust")).isEmpty());
    }

    @Test
    void unitNameIsSeventhSegmentWithNeutralDefault() {
        // S-106：第 7 段＝引擎对「测试单元」的自称；缺省＝通用「测试单元」（前端回落同词，不臆造各家术语）
        List<Map<String, Object>> engines = PerfSupport.parseEngines(PerfSupport.DEFAULT_ENGINES);
        assertEquals("线程组", byId(engines, "jmeter").get("unitName"));
        assertEquals("executor", byId(engines, "k6").get("unitName"));
        assertEquals("测试单元", byId(engines, "gatling").get("unitName"));
        // 老配置只有 6 段 → unitName 为空串（空 = 通用「测试单元」，与种子的显式值同义）
        Map<String, Object> six = PerfSupport.parseEngines("k6|k6|k6|javascript|js|").get(0);
        assertEquals("", six.get("unitName"));
    }

    @Test
    void declaredCapabilitiesAreHonored() {
        List<Map<String, Object>> engines = PerfSupport.parseEngines("k6|k6|k6|javascript|js|hosts,variables");
        assertEquals(List.of("hosts", "variables"), advanced(byId(engines, "k6")));
    }

    @Test
    void legacyRowWithoutCapabilityFieldHasNone() {
        // 陈旧配置（只有 5 段）不报错，能力按「无」处理
        List<Map<String, Object>> engines = PerfSupport.parseEngines("jmeter|JMeter|jmx|xml|jmx");
        assertEquals("jmx", byId(engines, "jmeter").get("scriptFormat"));
        assertTrue(advanced(byId(engines, "jmeter")).isEmpty());
    }

    @Test
    void blankAndDuplicateCodesAreDropped() {
        List<Map<String, Object>> engines = PerfSupport.parseEngines("x|X|fmt|lang|ext|hosts,,hosts, variables ");
        assertEquals(List.of("hosts", "variables"), advanced(byId(engines, "x")));
    }

    @Test
    void blankRowsSkipped() {
        List<Map<String, Object>> engines = PerfSupport.parseEngines("jmeter|JMeter|jmx|xml|jmx|;;   ");
        assertEquals(1, engines.size());
    }
}
