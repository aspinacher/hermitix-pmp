package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.base.ScriptValidator;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * **子目录里的脚本也要被热加载发现**。
 *
 * <p>{@code latestMtime} 原本只 `Files.list(transactionDir)` 扫一级目录，
 * 而 {@code registerRoute} 的 {@code transactionDir.resolve(mainFile)} 是支持
 * `main: sub/main.groovy` 这种子目录写法的。两头一对不上，后果是：
 * **改了子目录里的脚本完全不生效，且没有任何提示**——只能重启才更新。
 *
 * <p>实测背景：现有 20 个交易脚本全都平铺在交易目录下，尚无此用法；
 * 但"大型交易组按子目录组织脚本"是可预期的用法，且失效方式太静默，
 * 所以按递归实现并在此钉住。
 */
class SubdirScriptMtimeTest {

    @TempDir
    Path tempRoot;

    private Path root;

    private void writeFile(Path p, String body) throws IOException {
        Files.createDirectories(p.getParent());
        Files.writeString(p, body);
    }

    private ProxyGroovyScriptEngine engine() throws IOException {
        root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);

        Path g = root.resolve("g");
        // 结构：g/sub/ 是**交易目录**（含 transaction.yaml），脚本再往下一层放子目录。
        // 引擎把组根的直接子目录当交易目录，所以 transaction.yaml 必须在 g/sub/ 下；
        // 而 main.groovy 放在 g/sub/inner/ 里，这才是被测的「脚本在子目录」。
        writeFile(g.resolve("sub/transaction.yaml"),
                "method: GET\npath: /api/g/sub\nmain: inner/main.groovy\nentry: execute\n");
        writeFile(g.resolve("sub/inner/main.groovy"), "void execute(request, response) { }\n");

        try (var zf = new ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            try (var walk = Files.walk(g)) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new ZipEntry(g.relativize(f).toString().replace('\\', '/')));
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

    private Path subScript() {
        return root.resolve(".unpacked").resolve("g").resolve("sub").resolve("inner")
                .resolve("main.groovy");
    }

    @Test
    @DisplayName("子目录里的脚本变了要能重载（只扫一级会静默失效）")
    void subdirScriptChangeIsDetected() throws IOException {
        ProxyGroovyScriptEngine engine = engine();
        try {
            assertNotNull(engine.matchRequest("GET", "/api/g/sub"), "子目录脚本应能注册路由");

            Path p = subScript();
            assertTrue(Files.exists(p), "解压目录里应有子目录脚本: " + p);
            Files.writeString(p, "void execute(request, response) {\n    System.exit(9)\n}\n");
            Files.setLastModifiedTime(p, FileTime.from(Instant.now().plusSeconds(3600)));

            assertDoesNotThrow(engine::scanAll);
            assertNull(engine.matchRequest("GET", "/api/g/sub"),
                "子目录脚本改成含 System.exit 后必须被拒载——只扫一级目录的话连变更都发现不了");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("子目录脚本改回合规后能恢复注册")
    void subdirScriptRestored() throws IOException {
        ProxyGroovyScriptEngine engine = engine();
        try {
            Path p = subScript();
            Files.writeString(p, "void execute(request, response) {\n    System.exit(9)\n}\n");
            Files.setLastModifiedTime(p, FileTime.from(Instant.now().plusSeconds(3600)));
            engine.scanAll();
            assertNull(engine.matchRequest("GET", "/api/g/sub"), "改坏后应被拒载");

            Files.writeString(p, "void execute(request, response) { }\n");
            Files.setLastModifiedTime(p, FileTime.from(Instant.now().plusSeconds(7200)));
            engine.scanAll();
            assertNotNull(engine.matchRequest("GET", "/api/g/sub"),
                "改回合规后应恢复注册（时间戳更晚，必须被识别为变更）");
        } finally {
            engine.close();
        }
    }
}
