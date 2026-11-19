package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **公共插件可被别的插件导入使用**（S-233）的 **jar 态**验证。
 *
 * <p><b>为什么必须验 jar 态</b>：开发态（插件作为额外源码根编进同一应用）**本来就能互相 import**，
 * 那里验了也说明不了问题——**近似环境说明不了问题**（CLAUDE.md 第 3 条）。
 * 只有 jar 态（每个插件一个独立 {@code URLClassLoader}）才需要**类加载器串联**，
 * 也只有那里才验得动。</p>
 *
 * <p><b>钉四件事</b>：① 消费方能 import 公共组件的类（父链生效）；
 * ② 无依赖的插件仍用自己的类加载器（父 = 应用类加载器）；
 * ③ 拓扑装载：**依赖方在被依赖方之后**装载（否则拿不到它的类加载器）；
 * ④ {@code imports}（软依赖）**不影响生效**：依赖不在时消费方照常生效，
 * 只有真正用到那条能力的路径才报明确错误——**不能整域塌掉**（S-209 的老坑）。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class PluginClasspathDependencyTests {

    private final ObjectMapper json = new ObjectMapper();
    private final PluginLoader loader = new PluginLoader(json);

    private static Database database;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 内核 SQL 目录：`SystemConfigStore` 要读 `kernel.config.all`（启停状态从 sys_config 来）
        if (!com.bb_docs.hermitix.orbit.data.SqlCatalog.keys().contains("kernel.config.all")) {
            com.bb_docs.hermitix.orbit.data.SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-dep-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("dep.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 造一个 registry（真配置库：启停状态从 {@code sys_config} 读）。 */
    private PluginRegistry registry() {
        return new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
    }

    /** 公共组件插件：提供一个可被 import 的类（{@code common.Greeter}）。 */
    @Test
    void consumerCanImportClassesFromCommonPlugin() throws Exception {
        CommonJar common = buildCommonJar();
        File consumer = buildConsumerJar(common.classes());

        PluginLoader.LoadedPlugin commonPlugin = loader.loadJavaArchive(common.archive(), manifest(common.archive(), "common"), null);
        PluginLoader.LoadedPlugin consumerPlugin =
                loader.loadJavaArchive(consumer, manifest(consumer, "consumer"), commonPlugin.classLoader);

        // 消费方的类加载器能加载到公共组件的类（父链生效）
        Class<?> greeter = consumerPlugin.classLoader.loadClass("common.Greeter");
        Object instance = greeter.getDeclaredConstructor().newInstance();
        String greeting = (String) greeter.getMethod("greet").invoke(instance);
        assertEquals("hello from common", greeting, "消费方应能调用公共组件的类");
    }

    /** 无依赖的插件：父仍是应用类加载器（行为不变）。 */
    @Test
    void pluginWithoutDependencyKeepsApplicationClassLoader() throws Exception {
        File solo = buildCommonJar().archive();
        PluginLoader.LoadedPlugin plugin = loader.loadJavaArchive(solo, manifest(solo, "solo"), null);
        assertEquals(PluginLoader.class.getClassLoader(), plugin.classLoader.getParent(),
                "无依赖的插件：父仍是应用类加载器");
    }

    /**
     * **拓扑装载**：依赖方在被依赖方**之后**装载。
     *
     * <p>这是类加载器串联的**前提**——B 必须先装载，A 才能拿到 B 的类加载器当父。</p>
     */
    @Test
    void dependencyIsLoadedBeforeItsConsumer() throws Exception {
        List<String> order = PluginRuntime.classpathOrderForTests(
                List.of(entry("consumer", List.of("common")), entry("common", List.of())));
        assertEquals(List.of("common", "consumer"), order, "依赖方在被依赖方之后装载");
    }

    /**
     * {@code imports}（软依赖）**不影响生效**：依赖不在时消费方照常生效。
     *
     * <p>S-209 的老坑：早先用清单级 {@code requires: ["artifact"]}，依赖不满足 ⇒
     * **整个消费插件不生效** ⇒ 连菜单都整个消失。故「软依赖」必须真的软。</p>
     */
    @Test
    void softDependencyDoesNotBlockActivation() throws Exception {
        PluginManifest manifest = new PluginManifest();
        manifest.id = "consumer";
        manifest.requires = List.of();
        manifest.imports = List.of("common");

        PluginRegistry registry = registry();
        registry.register(dirPlugin("consumer", manifest));

        assertTrue(registry.missingDependencies(manifest).isEmpty(),
                "软依赖不算「未满足的硬依赖」——消费方应照常生效");
    }

    /** 硬依赖（{@code requires}）未满足 ⇒ 仍算未满足（行为不变）。 */
    @Test
    void hardDependencyStillBlocksActivation() {
        PluginManifest manifest = new PluginManifest();
        manifest.id = "consumer";
        manifest.requires = List.of("common");

        PluginRegistry registry = registry();
        registry.register(dirPlugin("consumer", manifest));

        assertEquals(List.of("common"), registry.missingDependencies(manifest),
                "硬依赖未满足 ⇒ 消费方不生效（既有行为不变）");
    }

    // ───────────────── 造 jar ─────────────────

    /** 造一个「目录插件」（只用于 registry.register，不涉类加载）。 */
    private PluginLoader.LoadedPlugin dirPlugin(String id, PluginManifest manifest) {
        Path dir = TestTemp.dir("plugin-dep-" + id);
        try {
            Files.writeString(dir.resolve("plugin.json"), "{\"id\":\"" + id + "\"}");
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = dir.toFile();
        return plugin;
    }

    /** 清单（带 {@code imports} / {@code requires}）。 */
    private PluginManifest manifest(File archive, String id) {
        PluginManifest manifest = loader.readManifestFromArchive(archive, id);
        assertNotNull(manifest, "清单应能读出");
        return manifest;
    }

    /** 拓扑排序的入参项。 */
    private static Map.Entry<String, List<String>> entry(String id, List<String> deps) {
        return Map.entry(id, deps);
    }

    /** 编译一个源文件（**文件名须与公开类名一致**），返回 class 文件目录。 */
    private Path compile(String pkgName, String className, String source, Path classes,
                         String extraClasspath) throws Exception {
        Path src = TestTemp.dir("plugin-dep-src-" + pkgName);
        Path pkg = Files.createDirectories(src.resolve(pkgName));
        Path java = pkg.resolve(className + ".java");
        Files.writeString(java, source, StandardCharsets.UTF_8);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        // **接住编译器的诊断输出**：否则失败时只看到「退出码 1」，看不出错在哪
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        // 编译 classpath：应用 classpath + **额外项**。消费方编译时需要公共组件的类在上面——
        // 这正是真实场景：消费方按公共组件的当前版本编译（maven 依赖公共组件的 artifact）。
        String classpath = System.getProperty("java.class.path")
                + (extraClasspath == null || extraClasspath.isEmpty()
                ? "" : File.pathSeparator + extraClasspath);
        int rc = compiler.run(null, null, diagnostics,
                "-d", classes.toString(), "-classpath", classpath, java.toString());
        if (rc != 0) {
            throw new IllegalStateException("编译插件源码失败，退出码 " + rc + "：\n"
                    + diagnostics.toString(StandardCharsets.UTF_8));
        }
        return classes.resolve(pkgName);
    }

    /** 公共组件 jar 及其类目录（消费方编译时要靠它看到公共组件的类）。 */
    private record CommonJar(File archive, Path classes) {
    }

    /** 造「公共组件」jar：含 {@code common.Greeter}。 */
    private CommonJar buildCommonJar() throws Exception {
        Path classes = TestTemp.dir("plugin-dep-common-out");
        Path pkg = compile("common", "Greeter",
                "package common;\n"
                + "public class Greeter {\n"
                + "    public String greet() { return \"hello from common\"; }\n"
                + "}\n", classes, null);
        File archive = jar("common.jar", Map.of(
                "plugin.json", "{\"id\":\"common\",\"name\":\"Common\",\"version\":\"1.0.0\","
                + "\"provides\":[\"common-api\"]}",
                "common/Greeter.class", new String(Files.readAllBytes(pkg.resolve("Greeter.class")),
                StandardCharsets.ISO_8859_1)));
        return new CommonJar(archive, classes);
    }

    /** 造「消费方」jar：含 {@code consumer.Consumer}，它 **import** 公共组件的类。 */
    private File buildConsumerJar(Path commonClasses) throws Exception {
        Path classes = TestTemp.dir("plugin-dep-consumer-out");
        Path pkg = compile("consumer", "Consumer",
                "package consumer;\n"
                + "import common.Greeter;\n"
                + "public class Consumer {\n"
                + "    public String call() { return new Greeter().greet(); }\n"
                + "}\n", classes, commonClasses.toString());
        return jar("consumer.jar", Map.of(
                "plugin.json", "{\"id\":\"consumer\",\"name\":\"Consumer\",\"version\":\"1.0.0\","
                + "\"imports\":[\"common\"]}",
                "consumer/Consumer.class", new String(Files.readAllBytes(pkg.resolve("Consumer.class")),
                StandardCharsets.ISO_8859_1)));
    }

    /** 打一个 jar（条目名 → 文本内容；class 文件按 ISO-8859-1 过桥，与二进制兼容）。 */
    private File jar(String name, Map<String, String> entries) throws Exception {
        Path archive = TestTemp.dir("plugin-dep-jars").resolve(name);
        Files.deleteIfExists(archive);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(archive))) {
            for (java.util.Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.ISO_8859_1));
                out.closeEntry();
            }
        }
        return archive.toFile();
    }
}
