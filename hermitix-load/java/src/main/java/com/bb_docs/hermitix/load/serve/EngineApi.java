package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.agent.Runner;
import com.bb_docs.hermitix.load.agent.DriverJson;
import com.bb_docs.hermitix.load.proto.PluginRegistry;
import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 引擎 API 的实现：路由表 → 具体动作。
 *
 * <p><b>第一版范围</b>（桌面三页所需的核心子集，路由见 {@link Route}）：
 * 场景列表/读/写/建/删 + 脚本读/写/建/校验 + 运行启动/快照/停止。
 * SSE 实时流与运行中控制是下一步（需要把 Runner 的循环改成可暂停的
 * 控制面，而不是一次性跑完）。
 *
 * <p><b>工作目录</b>：桌面端启动时会把引擎的工作目录钉到 exe 同级，
 * 场景扫描按"当前目录 + 当前目录下 scenarios/"两处合并（与 Go 版
 * guiserve 的 handleListScenarios 同一规则）。
 */
public final class EngineApi {

    private static final Logger LOG = LoggerFactory.getLogger(EngineApi.class);
    /** 场景目录约定：当前目录 + scenarios/ 子目录（与 Go 版一致）。 */
    private final Path workDir;
    /** 项目(多项目定位):default 用工作目录根,其余在 projects/<名>/。 */
    private final ProjectStore projects;

    /** 在途运行（第一版只支持一轮并发——桌面同一时刻只会看一个）。 */
    private final AtomicReference<RunHandle> current = new AtomicReference<>();

    /** 插件注册表（/api/plugins 用）：进程内缓存一次——DLL 装载有副作用，不逐请求重扫。 */
    private volatile PluginRegistry pluginCache;
    /** 一轮运行的状态。 */
    private static final class RunHandle {
        final long startedAt = System.currentTimeMillis();
        final Path scenario;
        /** 场景是本请求落的临时文件:收尾时删除。 */
        final boolean tempScenario;
        /** 运行线程（停止 = interrupt，用户循环每轮开头协作式检查）。 */
        volatile Thread thread;
        volatile int iterations;
        volatile String lastError = "";

        RunHandle(Path scenario, boolean tempScenario) {
            this.scenario = scenario;
            this.tempScenario = tempScenario;
        }
    }

    public EngineApi(Path workDir) {
        this.workDir = workDir == null ? Path.of("") : workDir;
        this.projects = new ProjectStore(this.workDir);
    }

    /** 路由入口。EngineServer 把两通道的请求都送进这里。 */
    public String dispatch(String method, String fullPath, String body) throws Exception {
        // 路径与 query 分离(query 里有 GET 的参数)
        String query = "";
        String path = fullPath;
        int qm = fullPath.indexOf('?');
        if (qm >= 0) {
            query = fullPath.substring(qm + 1);
            path = fullPath.substring(0, qm);
        }
        Map<String, Object> req = body == null || body.isBlank()
                ? new LinkedHashMap<>() : Json.parseObject(body);
        // GET 的参数在 query string(桌面用 ?file=... 取原文/脚本),
        // POST 走 body——合并进同一个 req 统一读法。
        if (!query.isEmpty()) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    req.putIfAbsent(urlDecode(pair.substring(0, eq)),
                            urlDecode(pair.substring(eq + 1)));
                }
            }
        }

        return switch (path) {
            case "/api/ping" -> ok("engine");
            case "/api/scenarios" -> listScenarios();
            case "/api/scenario/raw" -> rawScenario(req);
            case "/api/scenario/save" -> saveScenario(req);
            case "/api/scenario/delete" -> deleteScenario(req);
            case "/api/scenario/create" -> createScenario(req);
            case "/api/script/get" -> scriptGet(req);
            case "/api/script/save" -> scriptSave(req);
            case "/api/script/create" -> scriptCreate(req);
            case "/api/script/check" -> scriptCheck(req);
            case "/api/script/list" -> Json.write(Map.of(
                    "scripts", ScriptLibrary.list(projectRoot())));
            case "/api/script/new" -> scriptNew(req);
            case "/api/script/delete" -> scriptDelete(req);
            case "/api/project/list" -> Json.write(Map.of("projects", projects.list()));
            case "/api/project/overview" -> projectOverview();
            case "/api/project/template" -> projectTemplate(req);
            case "/api/project/diff" -> projectDiff(req);
            case "/api/project/template/extract" -> projectTemplateExtract();
            case "/api/project/template/apply" -> projectTemplateApply(req);
            case "/api/project/select" -> projectSelect(req);
            case "/api/project/copy" -> projectCopy(req);
            case "/api/project/rename" -> projectRename(req);
            case "/api/project/delete" -> projectDelete(req);
            case "/api/script/compile" -> scriptCompile(req);
            case "/api/script/versions" -> scriptVersions(req);
            case "/api/script/restore" -> scriptRestore(req);
            case "/api/script/package" -> scriptPackage(req);
            case "/api/plugins" -> pluginList();
            case "/api/run/start" -> runStart(req);
            case "/api/run/list" -> runList();
            case "/api/run/snapshot" -> runSnapshot();
            case "/api/run/stop" -> runStop();
            case "/api/run/control" -> runControl(req);
            case "/api/run/report" -> runReport();
            case "/api/run/history" -> runHistory();
            case "/api/run/history/detail" -> runHistoryDetail(req, fullPath);
            case "/api/run/sla" -> slaResults();
            default -> throw new Route.NotFound("未知接口: " + path);
        };
    }

    /** 当前项目根(所有场景/脚本/产物路径都基于它)。 */
    private Path projectRoot() {
        return projects.root();
    }

    /**
     * 插件清单（双轨 dll/jar + 被跳过记账）：诊断"装了却没生效"，
     * 也是界面函数箱（docs/界面重构/界面方案.md D4）的数据源。
     */
    private String pluginList() {
        PluginRegistry r = pluginCache;
        if (r == null) {
            synchronized (this) {
                if (pluginCache == null) {
                    pluginCache = PluginRegistry.loadFrom(DriverJson.pluginsDir());
                }
                r = pluginCache;
            }
        }
        List<Map<String, Object>> drivers = new ArrayList<>();
        for (String name : r.names()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("kind", r.kindOf(name));
            m.put("source", r.get(name).source());
            drivers.add(m);
        }
        return Json.write(Map.of("plugins", drivers, "skipped", r.skipped()));
    }

    /** 切换项目(多项目定位)。 */
    private String projectSelect(Map<String, Object> req) throws IOException {
        String name = str(req, "name");
        if (name == null || name.isBlank()) {
            throw new Route.BadRequest("缺少 name");
        }
        projects.select(name);
        return Json.write(projects.status());
    }

    /**
     * 跨项目复制场景(含脚本与 .dat——"能跑起来"的最小闭包)。
     * body: {from:"源项目", name:"场景.yaml"}
     */
    private String projectCopy(Map<String, Object> req) throws IOException {
        String from = str(req, "from");
        String name = str(req, "name");
        if (from == null || from.isBlank() || name == null || name.isBlank()) {
            throw new Route.BadRequest("缺少 from 或 name");
        }
        Path src = projects.rootOf(from);
        Path dst = projects.root();
        var copied = ProjectCopy.copyScenario(src, dst, name);
        return Json.write(Map.of("copied", copied, "project", projects.current()));
    }

    /** 脚本库:新建脚本(空模板或指定内容)。 */
    private String scriptNew(Map<String, Object> req) throws IOException {
        String name = str(req, "name");
        String content = str(req, "content");
        var r = ScriptLibrary.create(projectRoot(), name, content);
        return Json.write(r);
    }

    /** 脚本库:删除脚本。 */
    private String scriptDelete(Map<String, Object> req) throws IOException {
        ScriptLibrary.delete(projectRoot(), str(req, "file"));
        return ok("deleted");
    }

    /**
     * 跨项目总览:所有项目的运行历史汇总(哪个项目跑过什么/最新一次
     * 表现如何)。多项目定位下的"全局视图"——只看当前项目会漏掉
     * 其他项目的迭代。
     */
    private String projectOverview() {
        List<java.nio.file.Path> roots = new ArrayList<>();
        roots.add(workDir.resolve("out"));
        Path projectsDir = workDir.resolve("projects");
        if (Files.isDirectory(projectsDir)) {
            try (var ds = Files.list(projectsDir)) {
                ds.filter(Files::isDirectory).forEach(p -> {
                    roots.add(p.resolve("out"));
                    roots.add(p);
                });
            } catch (IOException ignored) {
            }
        }
        var items = RunHistory.scan(roots);
        // 按场景分组统计:每个场景的迭代次数与最近一次指标
        Map<String, Object[]> stat = new java.util.LinkedHashMap<>();
        for (var it : items) {
            String scen = String.valueOf(it.get("scenario"));
            Object[] acc = stat.computeIfAbsent(scen, k -> new Object[]{0L, null, null});
            acc[0] = (Long) acc[0] + 1L;
            acc[1] = it.get("at");
            acc[2] = it.get("tps");
        }
        List<Map<String, Object>> byScenario = new ArrayList<>();
        stat.forEach((scen, acc) -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("scenario", scen);
            m.put("runs", acc[0]);
            m.put("lastAt", acc[1]);
            m.put("lastTps", acc[2]);
            byScenario.add(m);
        });
        byScenario.sort((a, b) -> Long.compare(
                ((Number) b.getOrDefault("lastAt", 0)).longValue(),
                ((Number) a.getOrDefault("lastAt", 0)).longValue()));
        return Json.write(Map.of("runs", items, "scenarios", byScenario));
    }

    /**
     * 项目对比:body {a:"项目甲", b:"项目乙"} → 场景清单差异 +
     * 同名场景的参数段差异。多项目并行时"这两个项目差在哪"是高频问题。
     */
    private String projectDiff(Map<String, Object> req) throws IOException {
        String an = str(req, "a");
        String bn = str(req, "b");
        if (an == null || an.isBlank() || bn == null || bn.isBlank()) {
            throw new Route.BadRequest("缺少 a 或 b");
        }
        var d = ProjectDiff.compare(projects.rootOf(an), projects.rootOf(bn));
        return Json.write(d);
    }

    /** 读取当前项目的参数模板。 */
    private String projectTemplate(Map<String, Object> req) throws IOException {
        return Json.write(ProjectTemplate.load(projectRoot()));
    }

    /** 从当前项目抽取参数模板(取第一个场景的骨架)。 */
    private String projectTemplateExtract() throws IOException {
        var tpl = ProjectTemplate.extract(projectRoot());
        ProjectTemplate.save(projectRoot(), tpl);
        return Json.write(tpl);
    }

    /** 把参数模板套到当前项目的所有场景。 */
    private String projectTemplateApply(Map<String, Object> req) throws IOException {
        // 指定 from 项目则用它的模板,否则用当前项目已存模板
        String from = str(req, "from");
        Map<String, Object> tpl;
        if (from != null && !from.isBlank()) {
            tpl = ProjectTemplate.load(projects.rootOf(from));
        } else {
            tpl = ProjectTemplate.load(projectRoot());
        }
        if (tpl.isEmpty()) {
            throw new Route.BadRequest("没有可用模板——先抽取或指定 from");
        }
        int n = ProjectTemplate.apply(projectRoot(), tpl);
        return Json.write(Map.of("applied", n));
    }

    /** 项目重命名。 */
    private String projectRename(Map<String, Object> req) throws IOException {
        String from = str(req, "from");
        String to = str(req, "to");
        ProjectAdmin.rename(workDir, from, to);
        projects.renamed(from, to);
        return Json.write(Map.of("renamed", true, "current", projects.current()));
    }

    /** 项目删除(默认保留产物,便于回看历史)。 */
    private String projectDelete(Map<String, Object> req) throws IOException {
        Object wipeObj = req.get("wipe");
        boolean wipe = wipeObj instanceof Boolean b ? b : false;
        String name = str(req, "name");
        ProjectAdmin.delete(workDir, name, wipe);
        projects.deleted(name);
        return Json.write(Map.of("deleted", true, "current", projects.current()));
    }

    // ---- 场景 ----

    private String ok(String what) {
        return Json.write(Map.of("ok", what));
    }

    /** 场景扫描：当前目录的 *.yaml + scenarios/ 子目录（与 Go 版同一规则）。 */
    private String listScenarios() throws IOException {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Path dir : scanDirs()) {
            if (dir == null || !Files.isDirectory(dir)) {
                continue;
            }
            // 双扫:*.yaml(普通场景)与 *.zip(脚本包,docs/23 §3 的
            // 第一等公民——列表里没有它,桌面上就没法跑包)。
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.{yaml,zip}")) {
                for (Path p : ds) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    // file 必须是**相对项目根**的路径(scenarios/xxx.yaml):
            // 早先按扫描目录 relativize 给出裸文件名(round.yaml),
            // 而 resolveScenario 按项目根解析——两边对不上,桌面上点
            // "打开"任何场景都 404"场景不存在"(实测)。
            item.put("file",
                    projectRoot().relativize(p).toString().replace('\\', '/'));
                    item.put("name", p.getFileName().toString());
                    if (p.getFileName().toString().toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".zip")) {
                        // zip 的标题用包检测的类型(读中央目录,不解压)
                        String label;
                        try {
                            com.bb_docs.hermitix.load.agent.Package.Detection det =
                                    com.bb_docs.hermitix.load.agent.Package.detect(p);
                            label = det == null ? "zip 包(无入口)"
                                    : "zip 包(" + det.type() + ")";
                        } catch (Exception e) {
                            label = "zip 包(读取失败)";
                        }
                        item.put("title", label);
                        item.put("zip", true);
                    } else {
                        try {
                            String raw = Files.readString(p, StandardCharsets.UTF_8);
                            // 只读 name 一个标量,不需要 yaml 库——按行找 name:
                            item.put("title", readYamlName(raw));
                        } catch (Exception e) {
                            item.put("title", "(解析失败)");
                        }
                        item.put("zip", false);
                    }
                    items.add(item);
                }
            }
        }
        return Json.write(Map.of("scenarios", items));
    }

    /** 极简 name: 提取（避免为读一个标量引 yaml 解析）。 */
    private static String readYamlName(String raw) {
        for (String line : raw.split("\n")) {
            String t = line.strip();
            if (t.startsWith("name:")) {
                return t.substring("name:".length()).trim()
                        .replace("\"", "").replace("'", "");
            }
        }
        return "(未命名)";
    }

    private List<Path> scanDirs() {
        List<Path> dirs = new ArrayList<>();
        dirs.add(projectRoot());
        dirs.add(projectRoot().resolve("scenarios"));
        return dirs;
    }

    private Path resolveScenario(String file) {
        if (file == null || file.isBlank()) {
            throw new Route.BadRequest("缺少 file 参数");
        }
        // 相对路径按工作目录解析;防 ../ 越界(桌面传来的也是不可信输入)。
        Path root = projectRoot();
        // **双候选兜底**:先按项目根解析(scenarios/xxx.yaml),找不到
        // 再试 scenarios/ 子目录(裸名 xxx.yaml)。新建向导历史上一直
        // 传裸名——只认一种口径会让"新建向导→保存"静默 404
        // (实测:保存失败被调用方的 let _ = 吞掉,引擎里留下的是模板
        // 而不是用户填的内容)。
        Path p = root.resolve(file).normalize();
        if (!p.startsWith(root)) {
            throw new Route.BadRequest("路径越出工作目录: " + file);
        }
        if (!Files.isRegularFile(p)) {
            Path alt = root.resolve("scenarios").resolve(file).normalize();
            if (alt.startsWith(root) && Files.isRegularFile(alt)) {
                return alt;
            }
            throw new Route.NotFound("场景不存在: " + file);
        }
        return p;
    }

    private String rawScenario(Map<String, Object> req) throws IOException {
        Path p = resolveScenario(str(req, "file"));
        return Json.write(Map.of("raw", Files.readString(p, StandardCharsets.UTF_8)));
    }

    private String saveScenario(Map<String, Object> req) throws IOException {
        String file = str(req, "file");
        String raw = str(req, "raw");
        if (raw == null) {
            throw new Route.BadRequest("缺少 raw");
        }
        Path p = resolveScenario(file);
        // 保存前快照(场景同样可回溯)
        ScriptOps.snapshot(projectRoot(), p);
        // 先写临时文件再原子 rename:写一半崩掉不会留下半份场景。
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        Files.writeString(tmp, raw, StandardCharsets.UTF_8);
        Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        return ok("saved");
    }

    private String deleteScenario(Map<String, Object> req) throws IOException {
        Path p = resolveScenario(str(req, "file"));
        Files.deleteIfExists(p);
        return ok("deleted");
    }

    private String createScenario(Map<String, Object> req) throws IOException {
        String name = str(req, "file");
        if (name == null || name.isBlank()) {
            throw new Route.BadRequest("缺少 file");
        }
        Path root = projectRoot();
        // name 可能是裸名(订单)也可能是**规范相对路径**
        // (scenarios/订单.yaml)——后者再套一层 scenarios/ 就成了
        // scenarios/scenarios/...(实测 500:父目录不存在)。
        String fileName = name.endsWith(".yaml") ? name : name + ".yaml";
        Path p = fileName.contains("/")
                ? root.resolve(fileName).normalize()
                : root.resolve("scenarios").resolve(fileName);
        if (!p.startsWith(root)) {
            throw new Route.BadRequest("路径越出工作目录: " + name);
        }
        Files.createDirectories(p.getParent());
        if (Files.exists(p)) {
            throw new Route.BadRequest("场景已存在: " + p.getFileName());
        }
        // 模板:可跑的最小场景(fixed 100 TPS 需 10 用户,别再掉进校验坑)
        String tpl = "name: " + Path.of(fileName).getFileName().toString()
                .replace(".yaml", "")
                + "\nscript: {type: groovy, path: scripts/script.groovy}\n"
                + "pool: {users: 10, workers: {compose: 4, send: 8}}\n"
                + "throttle: {mode: fixed, tps: 100}\n"
                + "rampup: {mode: all}\n"
                + "run: {mode: duration, durationSec: 30}\n";
        Files.writeString(p, tpl, StandardCharsets.UTF_8);
        // 连带模板脚本:新建场景后立刻可编辑可跑。放 **scripts/**(
        // 脚本库的口径)而不是 scenarios/——否则库里列不到它,
        // 用户在脚本页看不见自己刚建的脚本。
        Path script = root.resolve("scripts").resolve("script.groovy");
        Files.createDirectories(script.getParent());
        if (!Files.exists(script)) {
            Files.writeString(script, groovyTemplate(), StandardCharsets.UTF_8);
        }
        return Json.write(Map.of("file",
                root.relativize(p).toString().replace('\\', '/')));
    }

    private static String groovyTemplate() {
        return """
                import com.bb_docs.hermitix.load.api.Api
                import com.bb_docs.hermitix.load.api.Context
                import com.bb_docs.hermitix.load.api.HttpRequest
                import com.bb_docs.hermitix.load.api.Script

                // 类名不能与文件名同名:Groovy 会为脚本文件生成同名类,
                // 撞名报 "Invalid duplicate class definition"(我们的
                // Loader 已把这条翻译成人话,但最好一开始就不踩)。
                class Demo implements com.bb_docs.hermitix.load.api.Script {
                    void init(Context ctx, Api api) {}
                    void action(Context ctx, Api api, int iteration) {
                        def res = api.http('查询', HttpRequest.of('GET',
                            'http://127.0.0.1:18080/health'))
                        api.check('状态码200', res.statusCode == 200)
                    }
                    void end(Context ctx, Api api) {}
                }
                new Demo()
                """;
    }

    // ---- 脚本 ----

    private Path resolveScript(String file) {
        return resolveScript(file, true);
    }

    /**
     * 解析脚本路径。mustExist=false 时允许"将要新建"的路径
     * (新建向导用 script_save 写不存在的脚本——只认已存在就 404)。
     */
    private Path resolveScript(String file, boolean mustExist) {
        if (file == null || file.isBlank()) {
            throw new Route.BadRequest("缺少 file");
        }
        Path root = projectRoot();
        // 双候选兜底(与 resolveScenario 同理):裸名 demo.lua 也去
        // scripts/ 里找——否则老调用方(向导/外部脚本)一律"脚本不存在"。
        Path p = root.resolve(file).normalize();
        if (!p.startsWith(root)) {
            throw new Route.BadRequest("路径越出工作目录: " + file);
        }
        if (!Files.isRegularFile(p)) {
            Path alt = root.resolve("scripts").resolve(file).normalize();
            if (alt.startsWith(root) && Files.isRegularFile(alt)) {
                return alt;
            }
            if (mustExist) {
                throw new Route.NotFound("脚本不存在: " + file);
            }
            // 不存在(将要创建):**已带目录前缀的就按原样**(scripts/x.lua),
            // 裸名才落到 scripts/ 下——否则再拼一次会得到
            // scripts/scripts/x.lua(实测:新建向导的脚本落错地方,
            // 脚本库列不到)。
            Path create = file.contains("/")
                    ? p
                    : root.resolve("scripts").resolve(file).normalize();
            if (create.startsWith(root)) {
                return create;
            }
            throw new Route.NotFound("脚本不存在: " + file);
        }
        return p;
    }

    private String scriptGet(Map<String, Object> req) throws IOException {
        Path p = resolveScript(str(req, "file"));
        return Json.write(Map.of("raw", Files.readString(p, StandardCharsets.UTF_8)));
    }

    private String scriptSave(Map<String, Object> req) throws IOException {
        String raw = str(req, "raw");
        if (raw == null) {
            throw new Route.BadRequest("缺少 raw");
        }
        Path p = resolveScript(str(req, "file"), false);
        // **新建向导的落点**:它用 script_save 写一个尚不存在的脚本
        // (scripts/订单.lua)。只允许覆盖的话这里 404,向导的"新建
        // 场景+脚本"整步断(实测)。save 的语义本就是 upsert。
        if (!Files.isRegularFile(p)) {
            Files.createDirectories(p.getParent());
        }
        // 保存前快照(版本管理):每次保存都可回溯
        ScriptOps.snapshot(projectRoot(), p);
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        Files.writeString(tmp, raw, StandardCharsets.UTF_8);
        Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        return ok("saved");
    }

    private String scriptCreate(Map<String, Object> req) throws IOException {
        String name = str(req, "file");
        if (name == null || name.isBlank()) {
            throw new Route.BadRequest("缺少 file");
        }
        // 落 **scripts/**(脚本库口径),不是 scenarios/
        Path root = projectRoot();
        Path dir = root.resolve("scripts");
        Files.createDirectories(dir);
        Path p = dir.resolve(name);
        if (Files.exists(p)) {
            throw new Route.BadRequest("脚本已存在: " + name);
        }
        Files.writeString(p, groovyTemplate(), StandardCharsets.UTF_8);
        return ok("created");
    }

    private String scriptCheck(Map<String, Object> req) {
        // 校验在保存路径由 scenario.Load 兜底;这里先回 ok 形状,
        // Groovy/Lua 的静态校验是后续增强。
        return Json.write(Map.of("ok", true));
    }

    // ---- 运行 ----

    private String runStart(Map<String, Object> req) {
        RunHandle prev = current.get();
        if (prev != null && prev.thread != null && prev.thread.isAlive()) {
            throw new Route.BadRequest("已有运行在途（先 stop 或等它结束）");
        }
        // 两种入口:file(已在工作目录)或 scenario(原文,直接给——
        // 分布式任务从 Controller 转发而来,场景不在本机磁盘上)。
        // 原文形态落服务端临时文件:脚本/jar 的相对路径解析仍按
        // "场景所在目录"规则走,与文件形态完全一致。
        Path p;
        boolean isTemp = false;
        String file = str(req, "file");
        if (file == null || file.isEmpty()) {
            String scenarioYaml = str(req, "scenario");
            if (scenarioYaml == null || scenarioYaml.isBlank()) {
                throw new Route.BadRequest("缺少 file 或 scenario");
            }
            try {
                p = Files.createTempFile("hermitix-load-serve-task-", ".yaml");
                Files.writeString(p, scenarioYaml, StandardCharsets.UTF_8);
                isTemp = true;
            } catch (IOException e) {
                throw new Route.BadRequest("落临时场景失败: " + e.getMessage());
            }
        } else {
            p = resolveScenario(file);
        }
        RunHandle h = new RunHandle(p, isTemp);
        Thread t = new Thread(() -> {
            try {
                // 走引擎主路径(Runner.run):完整生命周期、指标、报表全走同一套
                int code = Runner.run(p);
                h.lastError = code == 0 ? "" : "退出码 " + code;
                // 运行史落库(P2 store 层,最佳努力):未配置 DB 时是 no-op,
                // 失败只告警——文件产物 out/ 仍是权威明细。
                com.bb_docs.hermitix.load.store.RunStore.get().recordFromExit(code);
            } catch (Throwable e) {
                h.lastError = String.valueOf(e.getMessage());
                // 必须同时落 stderr:只写 h.lastError 的话,失败对看日志的人
                // 完全隐形(实测:场景校验拒绝被吞了 20 分钟才发现——
                // 快照里 error 字段有,但没人盯着快照看)。
                LOG.error("运行失败: {}", h.lastError);
            } finally {
                // 临时场景(分布式转发来的)用完即删
                if (h.tempScenario) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                }
            }
        }, "engine-run");
        h.thread = t;
        current.set(h);
        t.start();
        return Json.write(Map.of("started", true,
                "file", file == null ? "(内联场景)" : file));
    }

    private String runList() {
        RunHandle h = current.get();
        List<Map<String, Object>> runs = new ArrayList<>();
        if (h != null) {
            boolean alive = h.thread != null && h.thread.isAlive();
            runs.add(Map.of(
                    "file", h.scenario.getFileName().toString(),
                    "running", alive,
                    "startedAt", h.startedAt,
                    "error", h.lastError));
        }
        return Json.write(Map.of("runs", runs));
    }

    private String runSnapshot() {
        RunHandle h = current.get();
        if (h == null) {
            return Json.write(Map.of("running", false));
        }
        boolean alive = h.thread != null && h.thread.isAlive();
        // 迭代数从引擎桶读(Runner.currentBucket)——之前是 RunHandle 自己的
        // 字段,永远是 0(记在 docs/23 §4 的已知缺口)。错误率也带上:
        // 桌面运行页最想看的就是这两个数字。
        int iterations = 0;
        double errRate = 0;
        List<Map<String, Object>> tx = List.of();
        com.bb_docs.hermitix.load.metrics.Bucket b = Runner.currentBucket();
        if (b == null && !alive) {
            // 运行已结束、桶已清空(CURRENT 收尾)——回退终局摘要,
            // 否则桌面轮询"结束后"永远显示 0(本地 50 迭代亚秒跑完,
            // 观感就是"白跑了")
            String last = Runner.lastSummaryJson();
            if (last != null && !last.isEmpty()) {
                var sum = Json.parseObject(last);
                var tot = Json.objField(sum, "total");
                if (tot != null) {
                    iterations = (int) Json.numFieldOr(tot, "iterations", 0);
                    errRate = Json.numFieldOr(tot, "errorRate", 0);
                }
            }
        }
        if (b != null) {
            iterations = b.iterations.get();
            errRate = b.errorRate();
            // 实时事务表(LR Controller 运行视图的底部表):名称/次数/avg/P95
            List<Map<String, Object>> rows = new ArrayList<>();
            b.tx.forEach((name, st) -> {
                var lat = st.latencyStat;
                double avg = lat.count > 0 ? lat.sumMs / lat.count : 0;
                double p95 = lat.count > 0 ? lat.percentile(0.95) : 0;
                int failed = st.errors.entrySet().stream()
                        .filter(e -> !com.bb_docs.hermitix.load.api.ErrKind.OK.equals(e.getKey()))
                        .mapToInt(e -> e.getValue().get()).sum();
                rows.add(Map.of("name", name, "count", lat.count,
                        "avgMs", avg, "p95Ms", p95, "failed", failed));
            });
            tx = rows;
        }
        return Json.write(Map.of(
                "running", alive,
                "iterations", iterations,
                "errorRate", errRate,
                "tx", tx,
                "vuserStates", Runner.vuserStates(),
                "elapsedMs", System.currentTimeMillis() - h.startedAt,
                "error", h.lastError));
    }

    /**
     * 运行中控制(改时长/改 TPS):写 control.yaml 指令,引擎的轮询会拾取。
     * 与 CLI 的 control.yaml 是**同一条路径**——桌面和手工放文件效果一致。
     *
     * <p>请求体:{"action":"extendSeconds","seconds":30} 等(action 取值
     * 与 Go 的 scheduler 常量逐字一致)。
     */
    private String runControl(Map<String, Object> req) {
        RunHandle h = current.get();
        if (h == null || h.thread == null || !h.thread.isAlive()) {
            throw new Route.BadRequest("没有运行中的压测");
        }
        String action = str(req, "action");
        if (action == null || action.isBlank()) {
            throw new Route.BadRequest("缺少 action");
        }
        int seconds = 0;
        Object s = req.get("seconds");
        if (s instanceof Number n) {
            seconds = n.intValue();
        }
        // stop 走 writeStop(与 runStop 同一形状);其它指令写 key: value
        if (com.bb_docs.hermitix.load.agent.ControlPlane.ACTION_STOP.equals(action)) {
            com.bb_docs.hermitix.load.agent.ControlPlane.writeStop(h.scenario);
        } else {
            com.bb_docs.hermitix.load.agent.ControlPlane.writeControl(h.scenario,
                    action + ": " + seconds + "\n");
        }
        return Json.write(Map.of("accepted", action, "seconds", seconds));
    }

    private String runStop() {
        RunHandle h = current.get();
        if (h == null || h.thread == null || !h.thread.isAlive()) {
            return Json.write(Map.of("stopped", false));
        }
        // 协作式停止:control.yaml 的 stop 指令(与 CLI 停止同一条路径;
        // ControlPlane.writeStop 统一写入,避免两处拼文件)。
        com.bb_docs.hermitix.load.agent.ControlPlane.writeStop(h.scenario);
        return Json.write(Map.of("stopped", true));
    }

    /**
     * 最后一轮的终局摘要(结果页渲染的数据源)。
     *
     * <p>透传 Runner 序列化好的 JSON(字段名契约在 Runner/sink 侧钉住)。
     * 没跑过返回 {"report":null}——桌面按 null 显示"还没有结果"。
     */
    private String runReport() {
        String json = Runner.lastSummaryJson();
        if (json == null || json.isEmpty()) {
            // Map.of 不允许 null 值(会 NPE)——空值分支用 LinkedHashMap
            // 或干脆写字面量。第一版用 Map.of("report", null) 直接炸出
            // NullPointerException,而它发生在"还没跑过"这个最常见状态。
            return "{\"report\":null}";
        }
        return Json.write(Map.of("report", json));
    }

    // ---- 脚本工作台(编译/版本/打包)——VuGen 对齐 ----

    /** 编译:jar→javac+jar / groovy→parseClass / lua→luaj 检查。 */
    private String scriptCompile(Map<String, Object> req) throws IOException {
        Path p = resolveScript(str(req, "file"));
        ScriptOps.Result r = ScriptOps.compile(projectRoot(), p);
        java.util.Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", r.ok());
        out.put("message", r.message());
        if (r.artifact() != null) {
            out.put("artifact", r.artifact());
        }
        return Json.write(out);
    }

    /** 版本列表(新→旧;每次保存前自动快照)。 */
    private String scriptVersions(Map<String, Object> req) throws IOException {
        Path p = resolveScript(str(req, "file"));
        return Json.write(Map.of("versions", ScriptOps.versions(projectRoot(), p)));
    }

    /** 恢复版本(恢复前先快照当前——恢复本身可撤销)。 */
    private String scriptRestore(Map<String, Object> req) throws IOException {
        Path p = resolveScript(str(req, "file"));
        String version = str(req, "version");
        ScriptOps.restore(projectRoot(), p, version);
        String raw = Files.readString(p, StandardCharsets.UTF_8);
        return Json.write(Map.of("restored", version, "raw", raw));
    }

    /** 场景打包成 zip(包根 = scenario.yaml + 脚本 + 数据;产物在 out/)。 */
    private String scriptPackage(Map<String, Object> req) throws IOException {
        Path p = resolveScenario(str(req, "file"));
        ScriptOps.PackageResult r = ScriptOps.packageScenario(projectRoot(), p);
        return Json.write(Map.of("entries", r.entries(), "artifact", r.artifact()));
    }

    /**
     * 历史运行的详情(回看某次迭代的完整报告):?path=<产物路径>。
     * 越界的路径直接拒绝(HistoryDetail 内做边界检查)。
     */
    private String runHistoryDetail(Map<String, Object> req, String fullPath) throws IOException {
        String path = str(req, "path");
        if (path == null || path.isBlank()) {
            // query 形态:直接解析 ?path=
            int q = fullPath.indexOf('?');
            if (q >= 0) {
                for (String pair : fullPath.substring(q + 1).split("&")) {
                    if (pair.startsWith("path=")) {
                        path = java.net.URLDecoder.decode(
                                pair.substring(5), StandardCharsets.UTF_8);
                    }
                }
            }
        }
        String summary = HistoryDetail.read(projectRoot(), path);
        return Json.write(Map.of("summary", summary));
    }

    /**
     * 运行历史(多次迭代对比的数据源):扫描产物根目录下的每次运行
     * 独立目录,列出场景/时刻/迭代/TPS/SLA。
     */
    private String runHistory() {
        List<java.nio.file.Path> roots = new ArrayList<>();
        roots.add(projectRoot().resolve("out"));
        // 场景里配了自定义 sinks dir 的也扫(项目根相对)
        roots.add(projectRoot());
        var items = RunHistory.scan(roots);
        return Json.write(Map.of("runs", items));
    }

    /**
     * 最后一轮的 SLA 判定(与 /api/run/report 同源——从终局摘要里抽)。
     * 没跑过或场景没配 SLA 返回空数组(不是 404——空是合法状态)。
     */
    private String slaResults() {
        String json = Runner.lastSummaryJson();
        if (json == null || json.isEmpty()) {
            return Json.write(Map.of("sla", List.of()));
        }
        var summary = Json.parseObject(json);
        var sla = summary.get("sla");
        // 摘要里的 sla 可能是 JSON 字符串(slaJson)或已展开的数组——统一成数组
        if (sla instanceof String s && !s.isEmpty()) {
            try {
                return Json.write(Map.of("sla", Json.parse(s)));
            } catch (Exception ignored) {
            }
        }
        if (sla != null) {
            return Json.write(Map.of("sla", sla));
        }
        return Json.write(Map.of("sla", List.of()));
    }

    // ---- utils ----

    /** URL 解码(UTF-8;+ 号当空格——查询串惯例)。 */
    private static String urlDecode(String s) {
        try {
            return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s; // 畸形编码原样返回,好过抛错
        }
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
