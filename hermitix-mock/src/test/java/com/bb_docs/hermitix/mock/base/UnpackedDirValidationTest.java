package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.ScriptValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * **已解压目录这条路也要校验**（热加载的一条支路，此前是漏的）。
 *
 * <p>背景：静态校验原本只在 **zip 路径**调用（解压后、装载前）。而
 * {@code checkAndReload} 这条路——zip 早已解压完毕、用户直接改
 * {@code .unpacked/<组>/<交易>/} 里的脚本、下一轮热扫描走到它——**绕过校验**。
 * 于是往解压目录塞一个 {@code System.exit(0)} 的脚本就能躲开 strict。
 * （用户诉求原话：「挡板交易的代码在第一次运行之前需要检查是否安全……
 * 热更新的也要检查，不通过则给出报错提示」。）
 *
 * <p>本测试钉住三条不变式：
 * <ol>
 *   <li>坏脚本**不被装载**（路由拿不到）；</li>
 *   <li>同组**其它合规交易不受影响**——这条最关键：调用方是 {@code scanUnpackedGroup}
 *       的 {@code forEach}，若把校验异常往外抛会中断整组扫描，一个坏脚本瞎掉一整组，
 *       比不校验更糟；</li>
 *   <li>坏脚本**每轮重新报错**——校验不过不推进 mtime 记忆，否则会被判「已见过了」
 *       而静默跳过，下一轮不提示。</li>
 * </ol>
 *
 * <p>构造要点（踩过的坑）：**zip 必须保持不变**。{@code isZipChanged} 按
 * mtime + SHA-256 判定，一旦 zip 被重写（哪怕只是打包时间戳变），引擎就重走
 * 「解压 → 替换目录」路径，解压产物的 mtime 反而比我手动前移的还新，
 * {@code checkAndReload} 直接判「未变」返回——根本走不到校验。
 * 所以：先用一个全合规 zip 建组，之后**只改解压目录里的脚本**，zip 分字节不动。
 */
class UnpackedDirValidationTest {

    @TempDir
    Path tempRoot;

    private Path root;

    private ProxyGroovyScriptEngine engineWithGroup() throws IOException {
        root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "good").method("GET").path("/api/g/good")
            .script("void execute(request, response) { }\n").write();
        TxFixtures.tx(root, "g", "safe").method("GET").path("/api/g/safe")
            .script("void execute(request, response) { }\n").write();

        // 一次性打包，之后不再碰它（否则 isZipChanged 会重解压、绕开被测路径）
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            try (var walk = Files.walk(root.resolve("g"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        root.resolve("g").relativize(f).toString().replace('\\', '/')));
                    Files.copy(f, zf);
                    zf.closeEntry();
                }
            }
        }
        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.setScriptValidationMode(ScriptValidator.Mode.STRICT);
        engine.scanAll();
        return engine;
    }

    private Path unpackedScript(String tx) {
        return root.resolve(".unpacked").resolve("g").resolve(tx).resolve("main.groovy");
    }

    /** 改解压目录里的脚本 + 前移 mtime（否则被「未变」判定挡住，走不到校验）。 */
    private void rewriteUnpacked(String tx, String body) throws IOException {
        Path p = unpackedScript(tx);
        assertTrue(Files.exists(p), "解压目录应有该脚本: " + p);
        Files.writeString(p, body);
        // **推到很远的将来**：`latestMtime` 与 `group.lastModified` 都以毫秒计，
        // 前移量太小会在同毫秒内被"未变"判定挡住，根本走不到校验。
        // （实测踩过：+30s 时偶发不进校验，+1h 稳定。）
        Files.setLastModifiedTime(p, FileTime.from(Instant.now().plusSeconds(3600)));
    }

    @Test
    @DisplayName("改解压目录里的脚本为坏脚本：不被装载，但同组其它交易照常")
    void badScriptRejectedButGroupSurvives() throws IOException {
        ProxyGroovyScriptEngine engine = engineWithGroup();
        try {
            assertNotNull(engine.matchRequest("GET", "/api/g/good"), "先确认好交易已注册");
            assertNotNull(engine.matchRequest("GET", "/api/g/safe"), "先确认第二个也注册了");

            // 关键在于「**先注册过、再改坏**」：若校验不过只 return 而不摘路由，
            // 上一轮的旧版本仍留在 group.transactions 里被继续调用——
            // 用户以为坏脚本被拒了，实际发的还是旧逻辑（安全没生效）。
            rewriteUnpacked("good", "void execute(request, response) {\n    System.exit(42)\n}\n");
            assertDoesNotThrow(engine::scanAll,
                "校验失败必须就地处理——抛出去会中断整组 forEach 扫描");

            assertNull(engine.matchRequest("GET", "/api/g/good"),
                "改坏后必须卸载旧路由——只 return 不摘的话旧逻辑仍在服务");
            assertNotNull(engine.matchRequest("GET", "/api/g/safe"),
                "同组合规交易必须照常注册（不能被坏脚本连累）");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("坏脚本每轮重新报错：校验不过不推进 mtime 记忆")
    void badScriptKeepsBeingReported() throws IOException {
        ProxyGroovyScriptEngine engine = engineWithGroup();
        try {
            rewriteUnpacked("good", "void execute(request, response) {\n    System.exit(42)\n}\n");
            engine.scanAll();
            assertNull(engine.matchRequest("GET", "/api/g/good"), "第一轮后不注册");

            // 不再动文件，只再扫一轮：若 lastModified 被推进过，本轮会判「未变」而跳过
            engine.scanAll();
            assertNull(engine.matchRequest("GET", "/api/g/good"),
                "第二轮后坏脚本依旧不注册（不应因为「已见过」而静默放过）");

            // 改回合规 → 必须能恢复（证明不是把整个交易「永久拉黑」）
            // 改回合规 → 必须能恢复（证明不是把整个交易「永久拉黑」）。
            // 注意再往前推一段：rewriteUnpacked 里已是 +3600s，此处必须**更晚**，
            // 否则 mtime 与投毒时相同，会被「未变」判定挡住。
            rewriteUnpacked("good", "void execute(request, response) { }\n");
            Files.setLastModifiedTime(unpackedScript("good"),
                FileTime.from(Instant.now().plusSeconds(7200)));
            engine.scanAll();
            assertNotNull(engine.matchRequest("GET", "/api/g/good"),
                "脚本改回合规后应重新注册——校验是逐轮的，不是一次定终身");
        } finally {
            engine.close();
        }
    }
}