package com.bb_docs.hermitix.mock.server.engine.tcp;

import com.bb_docs.hermitix.mock.server.base.Group;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TcpGroovyScriptEngine 的路由冲突判定：cmdId/routeKey 相同即冲突；
 * **端口**同组应当一致，故判「不同端口」才冲突（相同是正常）。
 */
class TcpRouteConflictTest {

    @TempDir
    Path tempRoot;

    private Group group() {
        return new Group("g", new groovy.lang.GroovyClassLoader(), Path.of("."));
    }

    private TcpGroovyScriptEngine.TcpTransaction tx(Group g, String name,
                                                    Integer cmdId, String routeKey, Integer port) {
        return new TcpGroovyScriptEngine.TcpTransaction(
            g, name, Path.of("."), "main.groovy", "execute", cmdId, routeKey, port, null, null, null);
    }

    @Test
    @DisplayName("cmdId 相同 / routeKey 相同 / 端口不同 ⇒ 冲突；端口相同 ⇒ 不冲突")
    void conflictRules() {
        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(tempRoot.toString());
        Group g = group();
        try {
            TcpGroovyScriptEngine.TcpTransaction base = tx(g, "a", 100, "rk1", 9000);

            assertTrue(engine.isRouteConflict(base, tx(g, "b", 100, null, null)), "同 cmdId 应冲突");
            assertTrue(engine.isRouteConflict(base, tx(g, "b", null, "rk1", null)), "同 routeKey 应冲突");
            assertTrue(engine.isRouteConflict(base, tx(g, "b", null, null, 9001)),
                "同组不同端口应冲突（组内端口应一致）");
            assertFalse(engine.isRouteConflict(base, tx(g, "b", null, null, 9000)),
                "同端口是正常情形，不应冲突");
            assertFalse(engine.isRouteConflict(base, tx(g, "b", 200, "rk2", 9000)));
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("describeRoute：优先 port → cmdId → routeKey → 名称")
    void describeRoute() {
        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(tempRoot.toString());
        Group g = group();
        try {
            assertEquals("port=9000", engine.describeRoute(tx(g, "a", 100, "rk", 9000)));
            assertEquals("cmdId=100", engine.describeRoute(tx(g, "a", 100, "rk", null)));
            assertEquals("routeKey=rk", engine.describeRoute(tx(g, "a", null, "rk", null)));
            assertEquals("a", engine.describeRoute(tx(g, "a", null, null, null)));
        } finally {
            engine.close();
        }
    }
}
