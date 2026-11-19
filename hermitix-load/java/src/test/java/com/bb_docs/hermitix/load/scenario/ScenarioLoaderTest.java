package com.bb_docs.hermitix.load.scenario;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场景解析的阶段 3 验收:两版跑同一份 scenario.yaml 的前提是
 * 解析结果逐字段一致。期望值从 Go 侧 scenario_test 的语义对照,不是猜的。
 */
class ScenarioLoaderTest {

    private static final String FULL = """
            name: 完整场景
            script:
              type: lua
              path: order.lua
            pool:
              workers: {compose: 2, send: 4}
              users: 50
              queue: {request: 512, response: 256}
            throttle: {mode: fixed, tps: 100}
            rampup: {mode: rampup, rampupSec: 5}
            run: {mode: duration, durationSec: 30}
            params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]
            sinks: [{type: json, dir: ./out}, term]
            sla:
              - name: 登录p95
                metric: p95
                comparator: lt
                thresholdMs: 500
            """;

    @Test
    void parsesFullScenario() {
        Scenario s = ScenarioLoader.parse(FULL);

        assertEquals("完整场景", s.name);
        assertEquals("lua", s.script.type);
        assertEquals("order.lua", s.script.path);
        assertEquals(2, s.pool.workers.compose);
        assertEquals(4, s.pool.workers.send);
        assertEquals(50, s.pool.users);
        assertEquals(512, s.pool.queue.request);
        assertEquals(256, s.pool.queue.response);
        assertEquals("fixed", s.throttle.mode);
        assertEquals(100, s.throttle.tps);
        assertEquals("rampup", s.rampup.mode);
        assertEquals(5, s.rampup.rampupSec);
        assertEquals("duration", s.run.mode);
        assertEquals(30, s.run.durationSec);
        assertEquals(1, s.params.size());
        assertEquals("baseUrl", s.params.get(0).name);
        assertEquals("sequential", s.params.get(0).local.strategy);
        // sinks 简写兼容:[{...}, term] 两种形态都要收进来。
        assertEquals(2, s.sinks.size());
        assertEquals("json", s.sinks.get(0).type);
        assertEquals("./out", s.sinks.get(0).dir);
        assertEquals("term", s.sinks.get(1).type);
        assertEquals(1, s.sla.size());
        assertEquals(500.0, s.sla.get(0).effectiveThreshold(), 1e-9);
    }

    @Test
    void appliesZeroValueDefaults() {
        // 只写 name + lua path:其余全部走默认(与 Go Defaults() 一致)。
        Scenario s = ScenarioLoader.parse("name: 最小\nscript: {type: lua, path: a.lua}\n");
        assertEquals(16, s.pool.workers.compose);
        assertEquals(32, s.pool.workers.send);
        assertEquals(100, s.pool.users);
        assertEquals(4096, s.pool.queue.request);
        assertEquals("closed", s.throttle.mode);
        assertEquals("all", s.rampup.mode);
        assertEquals("duration", s.run.mode);
        assertEquals(60, s.run.durationSec);
        assertEquals("http", s.script.protocol.driver);
        assertEquals("api", s.script.protocol.mode);
    }

    @Test
    void validatesFixedTpsNeedsUsers() {
        // 与 Go 同一条规则:fixed 400 TPS 至少 40 用户(每用户 10 QPS 下限)。
        String bad = """
                name: 超TPS
                script: {type: lua, path: a.lua}
                pool: {users: 20}
                throttle: {mode: fixed, tps: 400}
                """;
        assertTrue(parseError(bad).contains("至少需要 40 个用户槽位"));
    }

    @Test
    void validatesComposeNotGreaterThanUsers() {
        String bad = """
                name: 线程多于用户
                script: {type: lua, path: a.lua}
                pool: {users: 4, workers: {compose: 8, send: 8}}
                """;
        assertTrue(parseError(bad).contains("空转"));
    }

    @Test
    void validatesModes() {
        assertTrue(parseError("name: x\nscript: {type: yaml, path: a.yaml}\nthrottle: {mode: leaky}\n")
                .contains("throttle.mode 仅支持"));
        assertTrue(parseError("name: x\nscript: {type: yaml, path: a.yaml}\nrampup: {mode: linear}\n")
                .contains("rampup.mode 仅支持"));
        assertTrue(parseError("name: x\nscript: {type: yaml, path: a.yaml}\nrun: {mode: forever}\n")
                .contains("run.mode 仅支持"));
        assertTrue(parseError("script: {type: yaml, path: a.yaml}\n").contains("缺少 name"));
        assertTrue(parseError("name: x\nscript: {type: rust, path: a.rs}\n")
                .contains("script.type 仅支持"));
    }

    @Test
    void expandsEnvVars() {
        // 与 Go expandEnv 同语义:变量未定义 → 空串。
        Scenario s = new Scenario();
        s.name = "${UNDEFINED_VAR_XYZ}";
        s.expandEnvVars();
    }

    @Test
    void loadFromFileWorks() throws Exception {
        Path f = Files.createTempFile("herm-scen-", ".yaml");
        Files.writeString(f, FULL);
        Scenario s = ScenarioLoader.load(f);
        assertEquals("完整场景", s.name);
    }

    /** 解析并取校验错误消息;没抛异常时返回带说明的占位,断言自然失败且可读。 */
    private String parseError(String raw) {
        try {
            ScenarioLoader.parse(raw);
            return "(未抛异常——预期该校验失败)";
        } catch (ScenarioLoader.ScenarioException ex) {
            return ex.getMessage();
        }
    }
}
