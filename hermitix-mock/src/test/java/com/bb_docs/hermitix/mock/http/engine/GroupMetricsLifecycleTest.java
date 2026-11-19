package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 指标序列生命周期：交易组卸载时其 `(group, transaction)` 序列应一并遗忘。
 *
 * <p>背景：{@link Metrics#series} 原先只增不删，组卸载后序列永久残留在 `/metrics`——
 * 反复替换交易组会累积僵尸 series（采集端拉到的指标永不消失）且内存缓增。
 *
 * <p>本测试覆盖三条触发路径：zip 删除（pruneMissingGroups）/ 同名 zip 替换
 * （processGroupZip）/ `_common.zip` 变更导致全量重建（processCommonZip）。
 */
class GroupMetricsLifecycleTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(r);
        return r;
    }

    /** 组在 /metrics 里是否有序列（有名字即以 group= 标签出现）。 */
    private boolean hasSeries(Metrics m, String group) {
        return m.toPrometheus().contains("group=\"" + group + "\"");
    }

    private Metrics engineWithMetrics(HttpGroovyScriptEngine engine) {
        Metrics m = new Metrics("httpServer", "test", "test");
        engine.setMetrics(m);
        return m;
    }

    @Test
    @DisplayName("zip 删除：该组指标序列应消失")
    void removedZipForgetsSeries() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        Metrics metrics = engineWithMetrics(engine);
        engine.scanAll();

        metrics.begin();
        metrics.end(System.nanoTime(), "g", "alpha", false);
        assertTrue(hasSeries(metrics, "g"), "加载并记数后应有序列");

        Files.deleteIfExists(root.resolve("g.zip"));
        engine.scanAll();
        assertFalse(hasSeries(metrics, "g"), "zip 删除后序列应被遗忘");
    }

    @Test
    @DisplayName("同名 zip 替换：旧组（含已删交易）序列不应残留")
    void replacedZipForgetsOldSeries() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        Metrics metrics = engineWithMetrics(engine);
        engine.scanAll();
        metrics.end(System.nanoTime(), "g", "alpha", false);
        assertTrue(hasSeries(metrics, "g"), "首次加载后应有序列");

        // 换一份 zip：只留 beta，alpha 交易被删
        TxFixtures.tx(root, "g", "beta").method("GET").path("/api/beta").write();
        ZipFixtures.zipGroup(root, "g", "beta");
        engine.scanAll();

        assertFalse(hasSeries(metrics, "g") && metrics.toPrometheus().contains("transaction=\"alpha\""),
            "已删除的 alpha 序列不应残留（全组被遗忘后由新 record 重建）");
    }

    @Test
    @DisplayName("_common.zip 变更导致全量重建：各组序列都应被遗忘")
    void commonZipChangeForgetsAllSeries() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").write();
        ZipFixtures.zipGroup(root, "g", "alpha");
        ZipFixtures.zipGroup(root, "_common");   // 空公共包，只为拿到"变更"的能力

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        Metrics metrics = engineWithMetrics(engine);
        engine.scanAll();
        metrics.end(System.nanoTime(), "g", "alpha", false);
        assertTrue(hasSeries(metrics, "g"), "首次加载后应有序列");

        // 改 _common.zip（追加一个文件）→ 触发全组重建
        Files.deleteIfExists(root.resolve("_common.zip"));
        try (var zf = new ZipOutputStream(Files.newOutputStream(root.resolve("_common.zip")))) {
            zf.putNextEntry(new ZipEntry("CommonUtil.java.txt"));
            zf.write("changed".getBytes(StandardCharsets.UTF_8));
            zf.closeEntry();
        }
        engine.scanAll();

        assertFalse(hasSeries(metrics, "g"), "_common 变更后各组序列都应被遗忘");
    }

    @Test
    @DisplayName("未注入 Metrics：卸载路径不应抛异常（单测/无监控实例照常工作）")
    void noMetricsInjectedIsSafe() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").write();
        ZipFixtures.zipGroup(root, "g", "alpha");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.scanAll();
        Files.deleteIfExists(root.resolve("g.zip"));

        assertDoesNotThrow(engine::scanAll, "未注入 Metrics 时卸载路径应静默跳过");
    }

    @Test
    @DisplayName("坏 _common.zip 被拒：组未被关+清，下一轮不该多余重载（其序列应存活）")
    void rejectedCommonDoesNotSpuriouslyReloadGroups() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "alpha").method("GET").path("/api/alpha").write();
        ZipFixtures.zipGroup(root, "g", "alpha");
        ZipFixtures.zipGroup(root, "_common");   // 空公共包，先让 _common 处于"已加载"态

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        Metrics metrics = engineWithMetrics(engine);
        engine.scanAll();
        metrics.end(System.nanoTime(), "g", "alpha", false);
        assertTrue(hasSeries(metrics, "g"), "首次加载并记数后应有序列");

        // 换一份**校验不过**的 _common.zip（危险调用 System.exit）→ strict 默认拒绝、各组毫发无损
        Files.deleteIfExists(root.resolve("_common.zip"));
        try (var zf = new ZipOutputStream(Files.newOutputStream(root.resolve("_common.zip")))) {
            zf.putNextEntry(new ZipEntry("Bad.groovy"));
            zf.write("System.exit(0)\n".getBytes(StandardCharsets.UTF_8));
            zf.closeEntry();
        }
        engine.scanAll();   // 坏包被拒（发生在"关组之前"，故组未被关+清）
        engine.scanAll();   // 关键下一轮：仅当上一轮误清了组缓存，这里才会把组多余重载并遗忘其序列

        assertTrue(hasSeries(metrics, "g"),
            "坏 _common 被拒后组本身未变——不应被多余重载（其指标序列应存活）");
    }
}