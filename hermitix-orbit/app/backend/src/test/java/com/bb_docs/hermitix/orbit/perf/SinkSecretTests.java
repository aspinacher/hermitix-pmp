package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 结果输出口令的**外置引用**语义（TD-4）：库中只应出现 `env:名字` 指针，明文只在下发时从环境解析。
 *
 * <p>这几条不变量一旦被破坏，后果都很直接——`isRef` 失灵会把引用当明文下发（连不上数据源）；
 * `resolve` 对引用直接返回原文会把 `env:PATH` 这种字符串当口令发出去。故用单测钉住。</p>
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class SinkSecretTests {

    @Test
    void refWrapsNameAndIsRecognised() {
        String stored = SinkSecret.ref("PERF_SINK_SECRET");
        assertEquals("env:PERF_SINK_SECRET", stored);
        assertTrue(SinkSecret.isRef(stored));
        assertEquals("PERF_SINK_SECRET", SinkSecret.envName(stored));
    }

    @Test
    void plainSecretIsNotARef() {
        assertFalse(SinkSecret.isRef("s3cr3t"));
        assertFalse(SinkSecret.isRef(""));
        assertFalse(SinkSecret.isRef(null));
        assertNull(SinkSecret.envName("s3cr3t"));
        // 非引用原样返回：普通口令既不解析、也不改动
        assertEquals("s3cr3t", SinkSecret.resolve("s3cr3t"));
        assertEquals("", SinkSecret.resolve(null));
    }

    @Test
    void resolveReadsFromEnvironment() {
        // 用宿主必然存在的 PATH 做真值对照：引用 → 环境值；非引用 → 原文
        assertEquals(strOrEmpty(System.getenv("PATH")), SinkSecret.resolve(SinkSecret.ref("PATH")));
    }

    @Test
    void missingVariableResolvesToEmpty() {
        // 变量不存在时下发空串（不让 `env:…` 字面量漏到执行机）
        assertEquals("", SinkSecret.resolve(SinkSecret.ref("HERMITIX_SINK_SECRET_DEFINITELY_MISSING")));
    }

    @Test
    void refTrimsSurroundingWhitespace() {
        assertEquals("env:NAME", SinkSecret.ref("  NAME  "));
        assertEquals("NAME", SinkSecret.envName("env:NAME"));
    }

    private static String strOrEmpty(String value) {
        return value == null ? "" : value;
    }
}
