package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工作区配置：默认值与 profile 展开。 */
class WorkspaceConfigTest {

    private static final String YAML = """
            encoding: GBK
            outputRoot: out
            batch:
              dirPattern: "{date:yyyyMMdd}_{batch}"
            database:
              profiles:
                test:
                  url: "jdbc:h2:mem:x"
                  user: "sa"
                  driver: "org.h2.Driver"
                  passwordEnv: "TEST_DB_PWD"
            """;

    private static ScriptDef script() {
        return new ScriptDef("t", List.of(new EntityDef("订单", 1,
                List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                List.of(
                        new OutputDef("文件", "fixed-file", "f.txt", Map.of()),
                        new OutputDef("入库", "jdbc", null,
                                Map.of("profile", "test", "table", "t"))))));
    }

    @Test
    void readsPluginWhitelist(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), """
                plugins:
                  enforceWhitelist: true
                  whitelist:
                    - com.example.demo
                    - com.acme.uscc
                """, StandardCharsets.UTF_8);

        WorkspaceConfig config = WorkspaceConfig.load(dir);
        assertTrue(config.pluginPolicy().enforceWhitelist(), "应启用白名单");
        assertTrue(config.pluginPolicy().allows("com.example.demo"));
        assertFalse(config.pluginPolicy().allows("com.other"), "白名单外的应被拒");
    }

    @Test
    void missingFileFallsBackToDefaults(@TempDir Path dir) {
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        assertEquals(StandardCharsets.UTF_8, config.defaultEncoding());
        assertEquals("output", config.outputRoot());
        assertTrue(config.profileNames().isEmpty());
    }

    @Test
    void loadsConfigAndAppliesDefaults(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), YAML, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);

        assertEquals(Charset.forName("GBK"), config.defaultEncoding());
        assertEquals("out", config.outputRoot());
        assertEquals("{date:yyyyMMdd}_{batch}", config.batchPattern());

        ScriptDef applied = config.apply(script());
        Map<String, Object> file = applied.entities().get(0).outputs().get(0).options();
        assertEquals("GBK", file.get("encoding"), "文本输出端应补上默认编码");

        Map<String, Object> jdbc = applied.entities().get(0).outputs().get(1).options();
        assertEquals("jdbc:h2:mem:x", jdbc.get("url"), "profile 应被展开");
        assertEquals("sa", jdbc.get("user"));
        assertEquals("org.h2.Driver", jdbc.get("driver"));
        assertEquals("TEST_DB_PWD", jdbc.get("passwordEnv"), "密码仍只存环境变量名");
        assertEquals("t", jdbc.get("table"), "输出端自身参数应保留");
    }

    @Test
    void unknownProfileFails(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), YAML, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef bad = new ScriptDef("t", List.of(new EntityDef("订单", 1, List.of(),
                List.of(new OutputDef("入库", "jdbc", null, Map.of("profile", "不存在"))))));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> config.apply(bad));
        assertTrue(ex.getMessage().contains("未定义数据库 profile"), ex.getMessage());
    }

    /**
     * 配置文件按 UTF-8 读不到时要能按 GBK 读——它自己没法声明自己的编码。
     *
     * <p>实测：中文注释的 GBK {@code hermitix-seed.yaml} 此前直接抛
     * 「无法读取工作区配置」，既不说编码不符、也不说试过什么，
     * 用户只会以为是文件权限或路径问题（那条报错在 Windows 上尤其像）。
     */
    @Test
    void gbkEncodedConfigIsStillRead(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Files.write(dir.resolve("hermitix-seed.yaml"),
                "# 中文注释：测试数据工作区\nencoding: GBK\noutputRoot: gbkout\n".getBytes(gbk));

        WorkspaceConfig config = WorkspaceConfig.load(dir);
        assertEquals("gbkout", config.outputRoot(), "GBK 配置应能读出值");
        assertEquals(gbk, config.defaultEncoding(), "encoding 键应被识别为 GBK");
    }

    /** UTF-8 仍是首选（不能因为要兼容 GBK 就改变默认行为）。 */
    @Test
    void utf8ConfigRemainsPreferred(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), YAML, StandardCharsets.UTF_8);
        assertEquals(Charset.forName("GBK"), WorkspaceConfig.load(dir).defaultEncoding());
        assertEquals("out", WorkspaceConfig.load(dir).outputRoot());
    }
}
