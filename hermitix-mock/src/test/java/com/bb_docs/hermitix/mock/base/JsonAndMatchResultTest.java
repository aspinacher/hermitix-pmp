package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 基础工具：Json 单例序列化/反序列化、MatchResult 取值。
 */
class JsonAndMatchResultTest {

    @Test
    @DisplayName("Json.MAPPER：序列化与反序列化")
    void jsonMapper() throws Exception {
        assertEquals("{\"a\":1}", Json.MAPPER.writeValueAsString(Map.of("a", 1)));
        var node = Json.MAPPER.readTree("{\"b\":2}");
        assertEquals(2, node.get("b").asInt());
    }

    @Test
    @DisplayName("MatchResult：交易与路径参数")
    void matchResult() {
        Transaction tx = new Transaction(null, "t", null, "m", "e", null, null, null, null, null);
        MatchResult m = new MatchResult(tx, Map.of("id", "7"));
        assertSame(tx, m.transaction());
        assertEquals("7", m.pathParams().get("id"));
    }
}
