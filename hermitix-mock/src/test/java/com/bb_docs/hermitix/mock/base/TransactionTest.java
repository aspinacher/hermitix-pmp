package com.bb_docs.hermitix.mock.server.base;

import groovy.lang.GroovyClassLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 交易基类：路由元数据取值、主脚本缺失时 execute 明确失败（不静默）。
 */
class TransactionTest {

    @TempDir
    Path tmp;

    private Transaction tx(String mainFile) throws IOException {
        Files.createDirectories(tmp.resolve("unpack"));
        Group g = new Group("g", new GroovyClassLoader(), tmp.resolve("unpack"));
        return new Transaction(g, "t", tmp, mainFile, "execute",
            100, "RK", 10001, "iso8583", Map.of("k", "v"));
    }

    @Test
    @DisplayName("路由元数据访问器")
    void accessors() throws IOException {
        Transaction t = tx("main.groovy");
        assertEquals("g", t.getGroup());
        assertEquals("t", t.getName());
        assertEquals(100, t.getCmdId());
        assertEquals("RK", t.getRouteKey());
        assertEquals(10001, t.getPort());
        assertEquals("iso8583", t.getCodecType());
        assertEquals(Map.of("k", "v"), t.getCodecConfig());
    }

    @Test
    @DisplayName("主脚本缺失：execute 抛 IllegalStateException（不静默）")
    void missingScriptThrows() throws IOException {
        Transaction t = tx("does-not-exist.groovy");
        assertThrows(IllegalStateException.class, () -> t.execute(null, null),
            "读取脚本失败应明确抛出，而非静默返回");
    }

    @Test
    @DisplayName("重复 execute：构造器缓存后仍能反复实例化执行（每次新实例）")
    void repeatedExecute() throws IOException {
        Files.createDirectories(tmp.resolve("unpack"));
        Files.writeString(tmp.resolve("main.groovy"), "void execute(req, resp) { }\n");
        Group g = new Group("g", new GroovyClassLoader(), tmp.resolve("unpack"));
        Transaction t = new Transaction(g, "t", tmp, "main.groovy", "execute",
            null, null, null, null, null);
        for (int i = 0; i < 3; i++) {
            int n = i;
            assertDoesNotThrow(() -> t.execute(null, null), "第 " + n + " 次应正常");
        }
    }
}
