package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.plugindemo.DemoHandlers;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 冒烟测试用的**合成插件**构造：一个 Java 插件 jar（清单 + 处理器类 + 自带建表脚本），一个 zip 插件包。
 *
 * <p>从 {@link HermitixSmokeTests} 拆出，一是控制单文件长度，二是让「插件长什么样」集中在一处。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
final class TestPlugins {

    private static final String DEMO = "com.bb_docs.hermitix.orbit.plugindemo.DemoHandlers";

    private TestPlugins() {
    }

    /** Java 插件 jar：清单（`handler`/`hookHandlers`）+ 处理器类 + 自带建表脚本。 */
    static void writeDemoPluginJar(Path jar) throws Exception {
        String manifest = "{\n"
                + "  \"id\": \"demo\",\n"
                + "  \"name\": \"示例插件\",\n"
                + "  \"version\": \"1.0.0\",\n"
                + "  \"description\": \"冒烟测试用\",\n"
                + "  \"permissions\": [ { \"code\": \"demo:view\", \"name\": \"查看示例\", \"type\": \"BUTTON\" } ],\n"
                + "  \"roleGrants\": { \"VIEWER\": [\"demo:view\"] },\n"
                + "  \"menus\": [ { \"key\": \"demo\", \"title\": \"示例模块\", \"icon\": \"AppstoreOutlined\", \"order\": 10, \"path\": \"/demo\" } ],\n"
                + "  \"frontend\": { \"routes\": [{ \"key\": \"demo.list\", \"path\": \"/demo\", \"title\": \"示例列表\" }] },\n"
                + "  \"api\": [\n"
                + "    { \"method\": \"GET\", \"path\": \"/api/v1/demo/hello\", \"handler\": \"" + DEMO + "$Hello\" },\n"
                + "    { \"method\": \"GET\", \"path\": \"/api/v1/demo/notes\", \"handler\": \"" + DEMO + "$Notes\" },\n"
                + "    { \"method\": \"GET\", \"path\": \"/api/v1/demo/hook-log\", \"handler\": \"" + DEMO + "$HookLog\" },\n"
                + "    { \"method\": \"GET\", \"path\": \"/api/v1/projects/{slug}/functional/echo\", \"handler\": \"" + DEMO + "$Echo\" }\n"
                + "  ],\n"
                + "  \"hookHandlers\": { \"afterRequest\": \"" + DEMO + "$AfterRequest\" },\n"
                + "  \"schema\": { \"mysql\": \"db/schema-mysql.sql\" }\n"
                + "}\n";
        String schema = "create table if not exists demo_note (\n"
                + "    id   bigint not null auto_increment primary key,\n"
                + "    body text\n"
                + ");\n\n"
                + "create table if not exists demo_hook (\n"
                + "    id          bigint not null auto_increment primary key,\n"
                + "    uri         text,\n"
                + "    success     integer,\n"
                + "    create_time text\n"
                + ");\n";

        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            addEntry(out, "module.json", manifest.getBytes(StandardCharsets.UTF_8));
            addEntry(out, "db/schema-mysql.sql", schema.getBytes(StandardCharsets.UTF_8));
            for (String resource : DemoHandlers.classResources()) {
                try (InputStream stream = TestPlugins.class.getResourceAsStream("/" + resource)) {
                    addEntry(out, resource, stream.readAllBytes());
                }
            }
        }
    }

    /** 插件包形态：根目录只有一份清单（验证 zip 解压 + 菜单贡献）。 */
    static void writeZippedPlugin(Path pluginRoot) throws Exception {
        String manifest = "{\n"
                + "  \"id\": \"zipped\",\n"
                + "  \"name\": \"打包插件\",\n"
                + "  \"version\": \"1.0.0\",\n"
                + "  \"menus\": [ { \"key\": \"zipped\", \"title\": \"打包插件\", \"order\": 20, \"path\": \"/zipped\" } ]\n"
                + "}\n";
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(pluginRoot.resolve("zipped.zip")))) {
            addEntry(out, "module.json", manifest.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void addEntry(ZipOutputStream out, String name, byte[] content) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(content);
        out.closeEntry();
    }
}
