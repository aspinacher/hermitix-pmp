package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本引擎**服务端识别**（S-187 兜底）：四类确定性信号各命中一次；认不出**不硬塞**默认引擎；
 * 认得出但清单里没有对应格式时给出「认得出但无处落」的可动手结论。
 */
class ScriptEngineDetectTests {

    /** 内置四引擎，与 {@link PerfSupport#DEFAULT_ENGINES} 同形。 */
    private static final List<Map<String, Object>> ENGINES = List.of(
            engine("jmeter", "jmx"),
            engine("k6", "k6"),
            engine("gatling", "gatling"),
            engine("locust", "locust"));

    private static Map<String, Object> engine(String id, String format) {
        return Map.of("id", id, "name", id, "scriptFormat", format);
    }

    // ---------- 四类信号 ----------

    @Test
    void jmxByRootElement() {
        String jmx = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<jmeterTestPlan version=\"1.2\"><hashTree/></jmeterTestPlan>";
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(jmx, ENGINES);
        assertTrue(d.found());
        assertEquals("jmeter", d.engineId());
        assertTrue(d.reason().contains("jmeterTestPlan"), d.reason());
    }

    @Test
    void k6ByImport() {
        String k6 = "import http from 'k6/http'\nimport { sleep } from 'k6'\n"
                + "export default function () { http.get('http://x'); sleep(1) }";
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(k6, ENGINES);
        assertTrue(d.found());
        assertEquals("k6", d.engineId());
    }

    @Test
    void k6ByRequire() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(
                "const k6 = require('k6'); module.exports = {};", ENGINES);
        assertTrue(d.found());
        assertEquals("k6", d.engineId());
    }

    @Test
    void gatlingByExtendsSimulation() {
        String gatling = "package computerdatabase\nimport io.gatling.core.Predef._\n"
                + "class BasicSimulation extends Simulation { val scn = scenario(\"x\") }";
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(gatling, ENGINES);
        assertTrue(d.found());
        assertEquals("gatling", d.engineId());
    }

    @Test
    void locustByHttpUser() {
        String locust = "from locust import HttpUser, task\n"
                + "class QuickstartUser(HttpUser):\n    @task\n    def hello(self): pass";
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(locust, ENGINES);
        assertTrue(d.found());
        assertEquals("locust", d.engineId());
    }

    @Test
    void locustByTaskDecoratorOnly() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(
                "class U:\n    @task\n    def a(self): pass", ENGINES);
        assertTrue(d.found());
        assertEquals("locust", d.engineId());
    }

    // ---------- 认不出：不硬塞 ----------

    @Test
    void xmlButNotJmeterIsUnknown() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect("<something/>", ENGINES);
        assertFalse(d.found());
        assertTrue(d.reason().contains("根元素"), d.reason());
    }

    @Test
    void plainTextIsUnknown() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(
                "// 一段普通文本，没有任何压测引擎的特征\nconsole.log(1)", ENGINES);
        assertFalse(d.found());
    }

    @Test
    void emptyContentIsUnknown() {
        assertFalse(ScriptEngineDetect.detect("", ENGINES).found());
        assertFalse(ScriptEngineDetect.detect("   \n ", ENGINES).found());
        assertFalse(ScriptEngineDetect.detect(null, ENGINES).found());
    }

    // ---------- 认得出但清单里没有该格式 ----------

    @Test
    void recognizedButNoMatchingEngine() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect(
                "import http from 'k6/http'", List.of(engine("jmeter", "jmx")));
        assertFalse(d.found());
        assertTrue(d.reason().contains("k6"), d.reason());
    }

    @Test
    void emptyEngineListDoesNotCrash() {
        ScriptEngineDetect.Detection d = ScriptEngineDetect.detect("<jmeterTestPlan v=\"1\">", List.of());
        assertFalse(d.found());
        assertTrue(d.reason().contains("jmx"), d.reason());
    }
}
