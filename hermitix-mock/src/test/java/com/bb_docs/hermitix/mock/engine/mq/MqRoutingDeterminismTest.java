package com.bb_docs.hermitix.mock.server.engine.mq;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * MQ 目的地路由的确定性：跨组同名 destination 时，命中恒为「组名序最小」者
 * （原按 ConcurrentHashMap 迭代序取首个，结果不确定）。
 */
class MqRoutingDeterminismTest {

    @TempDir
    Path tempRoot;

    private void writeRouteKeyTx(Path root, String group, String txName, String routeKey) throws IOException {
        Path txDir = root.resolve(group).resolve(txName);
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), """
            routeKey: %s
            main: main.groovy
            entry: execute
            """.formatted(routeKey));
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
    }

    @Test
    @DisplayName("跨组同名 destination：命中恒为组名序最小者（确定）")
    void sameDestinationDeterministic() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("mqServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "zGroup", "t1").destination("/queue/x").write();
        TxFixtures.tx(root, "aGroup", "t2").destination("/queue/x").write();
        ZipFixtures.zipGroupAll(root, "zGroup");
        ZipFixtures.zipGroupAll(root, "aGroup");

        MqGroovyScriptEngine engine = new MqGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            for (int i = 0; i < 5; i++) {
                var m = engine.matchTransaction("/queue/x");
                assertNotNull(m);
                assertEquals("aGroup", m.transaction().getGroup(), "命中应恒为组名序最小者");
            }
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("无 destination 时回退 routeKey 作为目的地")
    void routeKeyFallback() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("mqServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "tg").destination("/queue/with-dest").write();
        writeRouteKeyTx(root, "g", "tr", "/queue/via-routekey");
        ZipFixtures.zipGroupAll(root, "g");

        MqGroovyScriptEngine engine = new MqGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchTransaction("/queue/with-dest"), "按 destination 匹配");
            assertNotNull(engine.matchTransaction("/queue/via-routekey"), "无 destination 应回退 routeKey");
            assertNull(engine.matchTransaction("/queue/nope"));
        } finally {
            engine.close();
        }
    }
}