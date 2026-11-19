package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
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
 * 引擎**热加载**里几条"只在真删文件时才走"的路径。
 *
 * <p>为什么单独立类：这些逻辑在 {@code AbstractGroovyScriptEngine.checkAndReload} 里，
 * 常规测试只覆盖"zip 变更→重载"，从没删过交易配置——而
 * 「删掉 {@code transaction.yaml} ⇒ 该交易的路由应被移除」是用户会依赖的行为
 * （"我删了配置，想让这个交易消失"），代码有、注释有、却既没测也没写进文档。
 */
class EngineTransactionRemovalTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(r);
        return r;
    }

    @Test
    @DisplayName("删掉 transaction.yaml：该交易路由被移除（组内其余交易不受影响）")
    void removingConfigUnregistersRoute() throws Exception {
        Path root = root();
        TxFixtures.writeTx(root, "g", "keep", TxFixtures.getYaml("GET", "/api/keep"));
        TxFixtures.writeTx(root, "g", "gone", TxFixtures.getYaml("GET", "/api/gone"));
        ZipFixtures.zipGroup(root, "g", "keep", "gone");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertNotNull(engine.matchRequest("GET", "/api/keep"));
            assertNotNull(engine.matchRequest("GET", "/api/gone"));

            // 删掉 gone 的交易配置（模拟"我不想再要这个交易了"）
            Path unpacked = root.resolve(".unpacked").resolve("g").resolve("gone")
                .resolve("transaction.yaml");
            assertTrue(Files.exists(unpacked), "解压目录里应有该配置: " + unpacked);
            Files.delete(unpacked);

            // 再扫一次：mtime 未变的 zip 通常会被跳过，故直接驱动解压目录的那一层
            rescanUnpacked(engine, "g");

            assertNotNull(engine.matchRequest("GET", "/api/keep"),
                "同组其它交易不应被牵连");
            assertNull(engine.matchRequest("GET", "/api/gone"),
                "配置已删的交易，路由应被移除");
            assertEquals(1, engine.groups.get("g").transactions.size(),
                "组里应只剩 1 个交易");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("删配置后又恢复：路由应重新注册（失败/移除记忆不会永久卡住）")
    void restoringConfigReRegisters() throws Exception {
        Path root = root();
        TxFixtures.writeTx(root, "g", "t", TxFixtures.getYaml("GET", "/api/t"));
        ZipFixtures.zipGroup(root, "g", "t");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            Path txDir = root.resolve(".unpacked").resolve("g").resolve("t");
            Path cfg = txDir.resolve("transaction.yaml");
            byte[] original = Files.readAllBytes(cfg);

            Files.delete(cfg);
            rescanUnpacked(engine, "g");
            assertNull(engine.matchRequest("GET", "/api/t"), "删配置后应无路由");

            // 恢复配置（内容相同也行——但 mtime 变了才会触发重注册）
            Files.write(cfg, original);
            rescanUnpacked(engine, "g");
            assertNotNull(engine.matchRequest("GET", "/api/t"),
                "恢复配置后应重新注册——否则删了就得改 zip，热加载名存实亡");
        } finally {
            engine.close();
        }
    }

    /**
     * 驱动一次「解压目录」层的检查（等价于热加载那一层，但不经 zip 变更判断）。
     *
     * <p>为何要反射：{@code scanUnpackedGroup} 是 private，而公开入口 {@code scanAll}
     * 会因 zip mtime 未变而整组跳过——删解压目录里的文件不改变 zip，走不到这一层。
     */
    private static void rescanUnpacked(ProxyGroovyScriptEngine engine, String group) {
        var g = engine.groups.get(group);
        try {
            var m = AbstractGroovyScriptEngine.class.getDeclaredMethod(
                "scanUnpackedGroup", Group.class);
            m.setAccessible(true);
            m.invoke(engine, g);
        } catch (Exception e) {
            throw new IllegalStateException("驱动 scanUnpackedGroup 失败", e);
        }
    }
}