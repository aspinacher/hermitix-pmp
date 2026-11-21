package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.PluginSchemaMigrator;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.router.Router;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 插件运行时：`扫描插件目录 → 装载 → 执行自带 DDL → 按清单把接口路由注册进 Router`。
 *
 * <p>URL 全在 `plugin.json` 的 `api` 里；命中的路由调用**处理器**（Java 插件是实现 {@code ApiHandler}
 * 的类，脚本插件是 `handle(ctx)` 脚本）。路由的 `permission` 一并带进 Router，由请求处理器统一校验。</p>
 *
 * <p>插件目录下可同时存在：**直接子目录**（开发期源码 / 解压后的包）、**`*.zip`**（脚本插件包）、
 * **`*.jar`**（Java 插件包）。扫描分**三趟</p>
 *
 * <p>① 登记全部插件（读清单 + 准备处理器）——依赖判定才能看到彼此；
 * ② **jar 插件按类路径依赖拓扑排序后装载**（S-233：jar 态各插件的类互相看不见，
 * 要让 A 能 {@code import} B（公共组件）的类，B 的类加载器必须作 A 的父加载器，
 * 故 B 必须先装载）；③ 逐个生效（建表 + 注册路由），只对「已启用且**硬依赖**齐备」的插件做。</p>
 *
 * <p>否则「按目录名排序在前」的插件会看不到排在它后面的依赖。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginRuntime {

    private static final Logger log = LoggerFactory.getLogger(PluginRuntime.class);

    private final Router router;
    private final Database database;
    private final PluginLoader loader;
    private final PluginRegistry registry;
    private final String dialect;
    private final File pluginRoot;
    /** 插件包签名校验；未开启签名的部署为 null（此时不做任何校验） */
    /** 内核路由的记号：热加载时只回滚它之后注册的插件路由 */
    private int kernelMark = -1;

    /** M2-2：是否装载内核自带模块（classpath modules/）；测试默认关以保隔离。 */
    private boolean embeddedModules = false;

    public PluginRuntime(Router router, Database database, PluginLoader loader, PluginRegistry registry,
                         String dialect, File pluginRoot) {
        this(router, database, loader, registry, dialect, pluginRoot, false);
    }

    public PluginRuntime(Router router, Database database, PluginLoader loader, PluginRegistry registry,
                         String dialect, File pluginRoot, boolean embeddedModules) {
        this.embeddedModules = embeddedModules;
        this.router = router;
        this.database = database;
        this.loader = loader;
        this.registry = registry;
        this.dialect = dialect;
        this.pluginRoot = pluginRoot;
    }

    /**
     * 扫描插件目录：装载 → 执行自带 DDL → 按清单注册接口路由。
     *
     * <p>可重复调用：每次先回滚到内核路由的记号，因此不会重复注册。</p>
     *
     * <p><b>记号在首次调用时取</b>（而非构造时）：调用方可能在本类构造之后还要注册内核路由，
     * 记号取早了会把那些路由一并当成插件路由回滚掉。</p>
     */
    public void start() {
        if (kernelMark < 0) {
            kernelMark = router.mark();
        }
        router.resetTo(kernelMark);
        // 重扫前先关掉上一轮 jar 插件的类加载器：Windows 下它占用着 jar 文件句柄，
        // 不关会导致「替换 / 删除 jar 包」失败（下一步写入或删除同一个包时）。
        closeArchiveLoaders();
        registry.clear();
        // 插件 SQL 目录也整批重建（内核目录保留）——否则热加载重载目录会因「key 重复」直接失败
        SqlCatalog.resetExcept(SqlCatalog.KERNEL_SOURCE);
        if (pluginRoot == null || !pluginRoot.isDirectory()) {
            log.info("插件目录不存在，跳过插件装载：{}", pluginRoot);
            return;
        }
        File[] entries = pluginRoot.listFiles();
        if (entries == null) {
            return;
        }

        List<File> directories = new ArrayList<>();
        List<File> javaArchives = new ArrayList<>();
        for (File entry : entries) {
            // 点开头的都是运行时工作目录（.work / .staging），不是插件
            if (entry.getName().startsWith(".")) {
                continue;
            }
            if (entry.isDirectory()) {
                if (new File(entry, "module.json").isFile()) {
                    directories.add(entry);
                }
                continue;
            }
            if (!entry.isFile()) {
                continue;
            }
            String lower = entry.getName().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".zip")) {
                String id = entry.getName().substring(0, entry.getName().length() - ".zip".length());
                try {
                    directories.add(PluginArchives.extract(entry, new File(pluginRoot, ".work/" + id)));
                } catch (Exception ex) {
                    // 一个坏包不该拖垮整个平台：记下来、跳过它
                    log.warn("插件包不可用，跳过：{} -> {}", entry.getName(), ex.getMessage());
                }
            } else if (lower.endsWith(".jar")) {
                try {
                    javaArchives.add(entry);
                } catch (Exception ex) {
                    log.warn("插件 jar 不可用，跳过：{} -> {}", entry.getName(), ex.getMessage());
                }
            }
        }
        directories.sort(Comparator.comparing(File::getName));
        javaArchives.sort(Comparator.comparing(File::getName));

        // 第一趟：登记全部插件（读清单 + 准备处理器），依赖判定才能看到彼此
        List<PluginLoader.LoadedPlugin> loaded = new ArrayList<>();
        for (File directory : directories) {
            PluginManifest manifest = loader.readManifest(directory);
            if (manifest == null) {
                continue;
            }
            try {
                PluginLoader.LoadedPlugin plugin = loader.load(directory, manifest);
                registry.register(plugin);
                loaded.add(plugin);
            } catch (Exception ex) {
                // **一个坏插件不该拖垮整个平台**：脚本编译失败就跳过它，记一条错误，其余照常装载
                log.error("插件装载失败，已跳过：{} -> {}", directory.getName(), ex.getMessage());
            }
        }
        // **jar 插件**（S-233）：先只**读清单**，不建类加载器——
        // 类加载器要按 `requires` **串联**（A 的父加载器 = B 的类加载器），
        // 故必须先知道依赖关系与拓扑顺序（见下面的第二趟）。
        List<JarPlugin> jars = new ArrayList<>();
        for (File archive : javaArchives) {
            String id = archive.getName().substring(0, archive.getName().length() - ".jar".length());
            try {
                PluginManifest manifest = loader.readManifestFromArchive(archive, id);
                if (manifest == null) {
                    log.warn("插件 jar 缺少 module.json，跳过：{}", archive.getName());
                    continue;
                }
                jars.add(new JarPlugin(archive, manifest));
            } catch (Exception ex) {
                log.error("插件 jar 读取失败，已跳过：{} -> {}", archive.getName(), ex.getMessage());
            }
        }
        // S-310 L2 单类加载：全部插件 jar 共享一个 URLClassLoader（父 = 应用类加载器）——
        // 模块 = 构建产物（44 册），同仓同构建同部署，无需每-jar 隔离与 requires 串联。
        java.util.List<URL> allJarUrls = new ArrayList<>();
        for (JarPlugin jar : jars) {
            try {
                allJarUrls.add(jar.archive.toURI().toURL());
            } catch (Exception ex) {
                log.error("插件 jar URL 解析失败，已跳过：{}", jar.archive.getName());
            }
        }
        ClassLoader sharedLoader = allJarUrls.isEmpty()
                ? PluginLoader.class.getClassLoader()
                : new java.net.URLClassLoader(allJarUrls.toArray(new URL[0]), PluginLoader.class.getClassLoader());

        // 第二趟：装载 jar 插件（共享类加载），再逐个生效
        for (JarPlugin jar : jars) {
            try {
                PluginLoader.LoadedPlugin plugin = loader.loadJavaArchive(jar.archive, jar.manifest, sharedLoader);
                registry.register(plugin);
                loaded.add(plugin);
            } catch (Exception ex) {
                log.error("插件 jar 装载失败，已跳过：{} -> {}", jar.archive.getName(), ex.getMessage());
            }
        }

        // 第三趟：生效（建表 + 注册路由），只对「已启用且依赖齐备」的插件做
        for (PluginLoader.LoadedPlugin plugin : loaded) {
            String id = plugin.manifest.id;
            if (!registry.isEnabled(id)) {
                log.info("插件已禁用，跳过生效：{}", id);
                continue;
            }
            List<String> missing = registry.missingDependencies(plugin.manifest);
            if (!missing.isEmpty()) {
                log.warn("插件 {} 的依赖未满足，跳过生效：{}", id, String.join(", ", missing));
                continue;
            }
            // 插件 schema 落库（41 册 §3.2-4）：db/migration 走 Flyway/h2 双轨，
            // 兼容期（老插件只有 db/schema-<dialect>.sql）由 migrator 内部回退
            PluginSchemaMigrator.migrate(database, plugin);
            loadSqlCatalog(plugin, plugin.manifest);
            registerRoutes(plugin);
            log.info("已装载插件：{}（{} 条接口路由，{} 个页面）", id,
                    plugin.manifest.api == null ? 0 : plugin.manifest.api.size(),
                    plugin.manifest.getFrontendRoutes().size());
        }

        if (embeddedModules) {
            loadClasspathModules();
        }
    }

    /**
     * 装载**内核自带模块**（M2-2）：classpath 下 modules 目录内各 module.json 声明的模块——
     * 其类已在应用类加载器上（与内核同 jar 或同 lib），无独立类加载器；
     * SQL 目录从 classpath modules/<id>/sql/*.sql 装载。
     *
     * <p>46 册：policy / rbac 并入内核后走这条路径；模块 id 冲突（与 pluginDir 重复）报错。</p>
     */
    private void loadClasspathModules() {
        try {
            ClassLoader cl = PluginRuntime.class.getClassLoader();
            java.util.Enumeration<java.net.URL> roots = cl.getResources("modules/");
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (roots.hasMoreElements()) {
                java.net.URL root = roots.nextElement();
                if (!"file".equals(root.getProtocol())) {
                    continue; // fat-jar 内的资源枚举由 Spring/自研索引另行支持（P2）
                }
                File base = new File(root.toURI());
                File[] mods = base.listFiles();
                if (mods == null) {
                    continue;
                }
                for (File mod : mods) {
                    File manifest = new File(mod, "module.json");
                    if (!manifest.isFile() || !seen.add(mod.getName())) {
                        continue;
                    }
                    PluginManifest cm = loader.readManifest(mod);
                    if (cm == null) {
                        continue;
                    }
                    PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
                    plugin.manifest = cm;
                    plugin.classLoader = PluginRuntime.class.getClassLoader();
                    plugin.directory = mod;
                    if (plugin == null) {
                        continue;
                    }
                    if (registry.all().stream().anyMatch(p -> p.manifest.id.equals(plugin.manifest.id))) {
                        throw new IllegalStateException("模块 id 冲突：" + plugin.manifest.id + "（内核模块与插件目录重复）");
                    }
                    registry.register(plugin);
                    if (!registry.isEnabled(plugin.manifest.id)) {
                        log.info("内核模块已禁用，跳过生效：{}", plugin.manifest.id);
                        continue;
                    }
                    PluginSchemaMigrator.migrate(database, plugin);
                    loadSqlCatalog(plugin, plugin.manifest);
                    registerRoutes(plugin);
                    log.info("已装载内核模块：{}（{} 条接口路由）", plugin.manifest.id,
                            plugin.manifest.api == null ? 0 : plugin.manifest.api.size());
                }
            }
        } catch (Exception ex) {
            log.error("内核模块装载失败：{}", ex.getMessage(), ex);
        }
    }

    /**
     * 一个待装载的 jar 插件（包 + 清单）。
     *
     * @param archive 包文件（测试入口里可为空）
     * @param manifest 清单（已从包内读出）
     */
    private record JarPlugin(File archive, PluginManifest manifest) {
    }

    /**
     * 找本插件的**父类加载器**（S-233）：其类路径依赖（{@code requires} ∪ {@code imports}）里
     * 那些**已装载**插件的类加载器。
     *
     * <p>多个依赖时，取**第一个已装载的**（其余依赖的类若不在这条链上，
     * 消费方只能靠 HTTP 接口或 SQL key 用它们——<b>公共 API 只经一条父链暴露</b>，
     * 这是 Java 类加载的固有形态：单继承）。</p>
     *
     * <p><b>为什么不是「全部依赖的父」</b>：{@code URLClassLoader} 只有一个 parent。
     * 要让 A 同时看到 B 与 C 的类，得把 B、C 串成一条链（B 的 parent 是 C）——
     * 那样 B 会「顺带」看到 C 的类，<b>依赖关系被隐式放大</b>，且 C 停用时 B 也会失效。
     * 故只取一条链，<b>并在清单里用 {@code requires} / {@code imports} 显式声明顺序</b>
     * （先声明的优先）。</p>
     */
    /** 取清单的**类路径依赖**（`requires` ∪ `imports`）——与 {@link PluginRegistry#classpathDepsOf} 同一处定义。 */
    // S-310：插件 = jar 拆分的构建产物——无热加载/重扫；插件变更 = 重新构建 + 重新部署（43 册）。

    /** 关掉所有由插件包（jar）自带的类加载器；目录插件用应用类加载器，跳过。 */
    private void closeArchiveLoaders() {
        ClassLoader appLoader = PluginLoader.class.getClassLoader();
        for (PluginLoader.LoadedPlugin plugin : registry.all()) {
            ClassLoader loader = plugin.classLoader;
            if (loader instanceof java.net.URLClassLoader urlLoader && loader != appLoader) {
                try {
                    urlLoader.close();
                } catch (Exception ignored) {
                    // 关不掉不影响重扫
                }
            }
        }
    }

    /**
     * 载入插件 **SQL 目录**（`sql/*.sql`，key 形如 `<id>.<名称>`）——**按方言分层**。
     *
     * <p>与建表脚本 {@code db/schema-<dialect>.sql} 同一套约定：
     * <ul>
     *   <li>{@code sql/<name>.sql} 双方言共用；</li>
     *   <li>{@code sql/<name>-<dialect>.sql} 方言差异，**同 key 覆盖**前者（后加载即覆盖）。</li>
     * </ul>
     * 为什么需要：{@code insert or ignore} 只有 SQLite 认、{@code from dual} 只有 MySQL 认，
     * 而这类幂等插入到处都有。只有「共用一份」时遇到差异只能在调用方绕（先查后插），
     * 那是退而求其次。</p>
     *
     * <p>注意：共通文件里被方言文件覆盖的 key **仍须在另一方言下语法合法**——那份也会被加载。</p>
     */
    private void loadSqlCatalog(PluginLoader.LoadedPlugin plugin, PluginManifest manifest) {
        try {
            if (plugin.directory != null && plugin.directory.isDirectory()) {
                File[] files = new File(plugin.directory, "sql").listFiles((dir, name) -> name.endsWith(".sql"));
                if (files == null) {
                    return;
                }
                // 共通文件先、**当前方言**文件后（后者覆盖前者同 key 语句）。
                // 只载当前方言那一份：note-mysql.sql 在 sqlite 下也必须跳过，
                // 否则它会把共通文件覆盖成 MySQL 语法，SQLite 直接语法错。
                java.util.Arrays.sort(files, Comparator.comparing(f -> dialectRank(f.getName())));
                for (File file : files) {
                    int rank = dialectRank(file.getName());
                    if (rank == -1) {
                        continue;   // 别的方言的文件
                    }
                    SqlCatalog.loadText(manifest.id, Files.readString(file.toPath(), StandardCharsets.UTF_8),
                            rank == 1);
                }
                // M2-3 聚合模块：sql/<子目录>/<name>.sql → key 前缀 = <子目录名>——
                // 多域聚合进一个 jar 时保留原插件 id 前缀，ctx.sql("docs.*") 等调用零改动。
                File[] subdirs = new File(plugin.directory, "sql").listFiles(File::isDirectory);
                if (subdirs != null) {
                    for (File sub : subdirs) {
                        File[] subFiles = sub.listFiles((dir, name) -> name.endsWith(".sql"));
                        if (subFiles == null) {
                            continue;
                        }
                        java.util.Arrays.sort(subFiles, Comparator.comparing(f -> dialectRank(f.getName())));
                        for (File file : subFiles) {
                            int rank = dialectRank(file.getName());
                            if (rank == -1) {
                                continue;
                            }
                            SqlCatalog.loadText(sub.getName(),
                                    Files.readString(file.toPath(), StandardCharsets.UTF_8), rank == 1);
                        }
                    }
                }
            } else {
                try (ZipFile zip = new ZipFile(plugin.directory)) {
                    List<String> names = new ArrayList<>();
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        String name = entries.nextElement().getName();
                        if (name.startsWith("sql/") && name.endsWith(".sql")) {
                            names.add(name);
                        }
                    }
                    names.sort(Comparator.comparing(n -> dialectRank(n.substring(n.lastIndexOf('/') + 1))));
                    for (String name : names) {
                        int rank = dialectRank(name.substring(name.lastIndexOf('/') + 1));
                        if (rank == -1) {
                            continue;   // 别的方言的文件
                        }
                        SqlCatalog.loadText(manifest.id, readArchiveEntry(plugin.directory, name), rank == 1);
                    }
                }
            }
        } catch (Exception ex) {
            throw new IllegalStateException("载入插件 SQL 目录失败：" + manifest.id, ex);
        }
    }

    /** 已知方言后缀（用于识别「别的方言」的 SQL 目录文件）。新增方言在此登记。 */
    private static final List<String> DIALECT_SUFFIXES = List.of("sqlite", "mysql");

    /**
     * SQL 目录文件该不该载、以什么次序载：
     * <ul>
     *   <li>{@code -1} —— **别的方言**的文件（当前 sqlite 时的 {@code *-mysql.sql}），跳过；</li>
     *   <li>{@code 0} —— 双方言共用的文件，先载；</li>
     *   <li>{@code 1} —— **当前方言**的文件，后载并覆盖共通文件的同 key 语句。</li>
     * </ul>
     * 区分 -1 与 1 是必须的：若把别的方言也当 1 载入，它会用 MySQL 语法覆盖 SQLite 的语句（反之亦然）。
     */
    private int dialectRank(String fileName) {
        if (fileName.endsWith("-" + dialect + ".sql")) {
            return 1;
        }
        return DIALECT_SUFFIXES.stream().anyMatch(suffix -> fileName.endsWith("-" + suffix + ".sql")) ? -1 : 0;
    }

    /** 从 jar/zip 里按名字读一个文本条目；不存在返回 null。 */
    private static String readArchiveEntry(File archive, String name) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive)) {
            java.util.zip.ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                return null;
            }
            try (java.io.InputStream input = zip.getInputStream(entry)) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("读取插件包条目失败：" + archive.getName() + "#" + name, ex);
        }
    }

    /** 按清单把每条接口路由注册进 Router；命中即调用对应的处理器（Java 类或脚本），权限码一并带上。 */
    private void registerRoutes(PluginLoader.LoadedPlugin plugin) {
        List<Map<String, Object>> api = plugin.manifest.api == null ? List.of() : plugin.manifest.api;
        for (Map<String, Object> route : api) {
            String method = route.get("method") == null ? null : route.get("method").toString();
            String path = route.get("path") == null ? null : route.get("path").toString();
            String permission = route.get("permission") == null ? null : route.get("permission").toString();
            boolean anonymous = Boolean.TRUE.equals(route.get("anonymous"))
                    || "true".equalsIgnoreCase(String.valueOf(route.get("anonymous")));
            boolean hasHandler = route.get("handler") != null && !route.get("handler").toString().isEmpty();
            boolean hasScript = route.get("script") != null && !route.get("script").toString().isEmpty();
            if (method == null || path == null || (!hasHandler && !hasScript)) {
                log.warn("插件 {} 有一条无效的接口路由：{}", plugin.manifest.id, route);
                continue;
            }
            Object handler;
            try {
                handler = loader.routeHandlerFor(plugin, route);
            } catch (Exception ex) {
                log.error("插件 {} 的处理器不可用，跳过该路由：{} -> {}",
                        plugin.manifest.id, path, ex.getMessage());
                continue;
            }
            if (anonymous) {
                router.addPluginPublic(method, path, handler, plugin.manifest.id);
            } else {
                router.addPlugin(method, path, handler, permission, plugin.manifest.id);
            }
        }
    }
}
