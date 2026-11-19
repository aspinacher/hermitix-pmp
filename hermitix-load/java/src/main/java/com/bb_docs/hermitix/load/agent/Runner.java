package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.Script;
import com.bb_docs.hermitix.load.httpdriver.Session;
import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.reporter.TerminalReport;
import com.bb_docs.hermitix.load.scenario.Scenario;
import com.bb_docs.hermitix.load.scenario.ScenarioLoader;
import com.bb_docs.hermitix.load.scenario.Param;
import com.bb_docs.hermitix.load.script.GroovyLoader;
import com.bb_docs.hermitix.load.script.LuaLoader;
import com.bb_docs.hermitix.load.script.JarLoader;
import com.bb_docs.hermitix.load.scriptrt.Runtime;
import com.bb_docs.hermitix.load.params.Loader;
import com.bb_docs.hermitix.load.pipeline.Pipeline;
import com.bb_docs.hermitix.load.proto.PluginDriver;
import com.bb_docs.hermitix.load.proto.PluginRegistry;
import com.bb_docs.hermitix.load.proto.DriverHandle;
import com.bb_docs.hermitix.load.proto.PluginSession;
import com.bb_docs.hermitix.load.rendezvous.Group;
import com.bb_docs.hermitix.load.sink.BucketJsonEscape;
import com.bb_docs.hermitix.load.sink.JsonSink;
import com.bb_docs.hermitix.load.sla.Evaluator;
import com.bb_docs.hermitix.load.params.Loader.ParamDecl;
import com.bb_docs.hermitix.load.scriptrt.UserContext;
import com.bb_docs.hermitix.load.scriptrun.ScriptFuncs;
import com.bb_docs.hermitix.load.throttle.Fixed;
import com.bb_docs.hermitix.load.throttle.Closed;
import com.bb_docs.hermitix.load.throttle.Limiter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.bb_docs.hermitix.load.throttle.Open;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 压测引擎：读场景 → 装脚本 → 跑 N 个虚拟用户 → 出终局报表。
 *
 * <p><b>阶段定位</b>：阶段 4 的多用户并发块(对照 Go 的 internal/agent)。
 * 语义与 Go 侧 internal/agent/runner.go 的 Run 一致:
 * <ul>
 *   <li>init 每用户一次,失败判 init_failed,不进迭代、不跑 end;</li>
 *   <li>action 每轮一次,panic 兜住记 script_error,该轮仍算一次迭代;</li>
 *   <li>end 每用户一次,无论成败,失败只记录不影响指标;</li>
 *   <li>iterations 模式:全局占号分摊(所有用户共享一个计数器);</li>
 *   <li>duration 模式:同一截止时刻,到点各用户自行收尾;</li>
 *   <li>启动曲线:all 同时进 / rampup 均匀间隔 / step 每 everySec 放一批。</li>
 * </ul>
 *
 * <p><b>流控已接入(阶段 4)</b>:fixed 令牌桶按请求限速(currentTPS>0 才 Acquire,
 * closed 的信号量无 Release、只作最后一道闸);
 * <b>已知边界(阶段 4 后续补)</b>:本地参数化通道、七个 sink、SLA 判定按依赖序补齐。
 * 但已接的部分都是真的:真发 HTTP、真记指标、真出与 Go 同口径的报表。
 *
 * <p>用法:{@code java -cp build;thirdparty/* com.bb_docs.hermitix.load.agent.Runner scenario.yaml}
 */
public final class Runner {

    private static final Logger LOG = LoggerFactory.getLogger(Runner.class);
    private Runner() {
    }

    /**
     * 进程级"当前运行"的指标桶引用(serve 的 run/snapshot 读它)。
     *
     * <p>为什么是静态的:serve 与 Runner 是同进程的不同入口,桶在
     * run() 里创建,serve 的路由拿不到局部变量——挂到类上是最小改动。
     * 并发由 run/start 入口保证(同一时刻只允许一轮),这里只防
     * 引用读写的可见性。
     */
    private static final java.util.concurrent.atomic.AtomicReference<Bucket> CURRENT =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** serve 快照用:当前运行的桶(未运行返回 null)。 */
    public static Bucket currentBucket() {
        return CURRENT.get();
    }

    /**
     * 最后一次终局的摘要 JSON(serve 的结果页读它)。
     *
     * <p>为什么存<b>序列化好的 JSON</b> 而不是对象:终局摘要的形状
     * (JsonSink.Summary)在 run 结束时才完整,serve 侧只管透传给桌面——
     * 存对象会让 serve 依赖 sink 包的内部形状,存 JSON 则两边只共享
     * "字段名契约"(与插件协议同一条纪律)。
     */
    private static final java.util.concurrent.atomic.AtomicReference<String> LAST_SUMMARY =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** 结果页用:最后一轮的终局摘要 JSON(未跑过返回 null)。 */
    public static String lastSummaryJson() {
        return LAST_SUMMARY.get();
    }

    /**
     * Vuser 生命周期状态数组(运行页的 Vuser 状态面板数据源)。
     * 值: run(运行中)/ done(用户线程已结束)/ init_failed(初始化失败)。
     * 引擎的真实跟踪——不从迭代数反推(LR 的状态面板语义)。
     */
    private static final java.util.concurrent.atomic.AtomicReference<
            java.util.concurrent.atomic.AtomicReferenceArray<String>> VUSER_STATES =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** 状态摘要: total/run/done/initFailed 四个计数。 */
    public static java.util.Map<String, Integer> vuserStates() {
        var arr = VUSER_STATES.get();
        if (arr == null) {
            return java.util.Map.of();
        }
        int run = 0, done = 0, failed = 0;
        for (int i = 0; i < arr.length(); i++) {
            switch (arr.get(i)) {
                case "run" -> run++;
                case "done" -> done++;
                case "init_failed" -> failed++;
                default -> { }
            }
        }
        return java.util.Map.of("total", arr.length(), "run", run,
                "done", done, "initFailed", failed);
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            LOG.error("用法: com.bb_docs.hermitix.load.agent.Runner <scenario.yaml | script.zip>");
            System.exit(2);
        }
        int code;
        try {
            // zip 包的展开与收口在 run() 内部(finally)——CLI 与 serve
            // 走同一条路径。收口必须发生在 System.exit 之前(退出即收不了)。
            code = run(Path.of(args[0]));
        } catch (Exception e) {
            LOG.error("引擎执行失败: {}", String.valueOf(e));
            System.exit(1);
            return;
        }
        System.exit(code);
    }

    /**
     * 解析脚本相对路径:<b>先按场景所在目录,再按进程工作目录</b>。
     *
     * <p>为什么两级:zip 包/普通场景的脚本相对场景目录(zip 展开目录就是
     * 场景目录),但 serve 场景下 jar 可能放在工作目录(exe 同级)——
     * 只按场景目录找的话,"场景在 scenarios/ 子目录、jar 在根上"这种
     * 布局就找不到(实测:serve 起的运行报"脚本加载失败")。
     * 绝对路径原样返回。
     */
    static Path resolveScriptPath(String scriptPath, Path scenarioPath) {
        Path p = Paths.get(scriptPath);
        if (p.isAbsolute()) {
            return p;
        }
        // 三级查找:场景目录 → 场景目录的**父目录** → 进程工作目录。
        // 第二级是 serve 场景的刚需:--dir 是引擎的工作目录,场景住在
        // <dir>/scenarios/ 里,而 jar 在 <dir> 根上——只按场景目录与
        // 进程 cwd 找的话,这个最常见的布局必然找不到(实测踩过:
        // 报"脚本加载失败"而 jar 明明在)。
        Path scenarioDir = scenarioPath.toAbsolutePath().getParent();
        if (scenarioDir != null) {
            Path byScenario = scenarioDir.resolve(p);
            if (java.nio.file.Files.isRegularFile(byScenario)) {
                return byScenario;
            }
            if (scenarioDir.getParent() != null) {
                Path byParent = scenarioDir.getParent().resolve(p);
                if (java.nio.file.Files.isRegularFile(byParent)) {
                    return byParent;
                }
            }
        }
        // 进程工作目录兜底
        return Path.of("").toAbsolutePath().resolve(p);
    }

    /** 按文件后缀推断脚本模式；不认识返回 null（那时用场景默认值）。 */
    private static String bySuffix(String path) {
        if (path == null) {
            return null;
        }
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".jar")) {
            return "jar";
        }
        if (lower.endsWith(".groovy")) {
            return "groovy";
        }
        if (lower.endsWith(".lua")) {
            return "lua";
        }
        return null;
    }

    /**
     * 引擎主入口(CLI 与 serve 共用):接受 scenario.yaml 或脚本 zip 包。
     *
     * <p>zip 包(docs/23 §3)在这里展开、在 finally 收口——之前收口只在
     * main 里,serve 调 run() 时 zip 被当文本读(实测 MalformedInput-
     * Exception:"Input length = 1"),失败路径还会漏临时目录(实测残留
     * 13 个 hermitix-load-pkg-*)。展开后脚本/数据文件的相对路径自然落在
     * 展开目录里,加载器不用改。
     */
    public static int run(Path inputPath) throws Exception {
        Package.Opened pkg = null;
        try {
            Path scenarioPath = inputPath;
            Path zipPath = null;
            if (Package.isPackage(inputPath)) {
                pkg = Package.open(inputPath);
                zipPath = inputPath;
                scenarioPath = pkg.scenario();
                LOG.info("脚本包: {}（展开 {} 个文件到 {}）", inputPath.toAbsolutePath(),
                        pkg.entries(), pkg.root());
            }
            return doRun(scenarioPath, zipPath);
        } finally {
            if (pkg != null) {
                pkg.close(); // 抛错路径也收口:不收就白留一个临时目录
            }
        }
    }

    private static int doRun(Path scenarioPath, Path zipPath) throws Exception {
        // traceId(统一规范 §2/§3):一轮压测一个短 id。MDC 随线程走——CLI 是
        // 一次性进程、serve 每轮专用线程,线程消亡即清除,无需手工 remove。
        MDC.put("traceId", "r" + Long.toString(System.currentTimeMillis(), 36));
        Scenario sc = ScenarioLoader.load(scenarioPath);
        if (sc == null) {
            throw new IllegalStateException("场景加载失败");
        }
        if (sc.script == null || sc.script.path == null || sc.script.path.isEmpty()) {
            // 允许"只给一个包"——脚本模式与入口都从包里认。
            // 这种形态连 scenario.yaml 里的 script 段都可以不写。
            if (zipPath != null) {
                Package.Detection det = Package.detect(zipPath);
                if (det == null) {
                    throw new IllegalArgumentException(
                            "脚本包 " + scenarioPath.getFileName()
                                    + " 里没有 .jar / .groovy / .lua 入口文件");
                }
                sc.script.type = det.type();
                sc.script.path = det.entry();
                LOG.info("脚本包识别: {}（按后缀，未解压）→ {}", det.type(), det.entry());
            } else {
                throw new IllegalArgumentException("场景必须指定 script.path");
            }
        } else if (ScenarioLoader.declaredType(scenarioPath) == null) {
            // <b>按后缀推断</b>(docs/23 §3):zip 不解压也能认出形态,
            // 普通文件按扩展名。**只在用户没写 script.type 时生效**——
            // 写了的听用户的(显式配置优先于猜测)。
            Package.Detection det = zipPath != null
                    ? Package.detect(zipPath)
                    : null;
            String inferred = det != null ? det.type() : bySuffix(sc.script.path);
            if (inferred != null && !inferred.equals(sc.script.type)) {
                String from = sc.script.type;
                sc.script.type = inferred;
                // 入口文件也一并对齐:包里认出的条目名就是脚本路径
                if (det != null && det.entry() != null && !det.entry().isEmpty()) {
                    if (!det.entry().equals(sc.script.path)) {
                        sc.script.path = det.entry();
                    }
                }
                LOG.info("脚本模式: {} → {}（按后缀识别，场景未显式写 script.type）", from, inferred);
            }
        }
        // 脚本类型(docs/23 §3 的三态 + go 兼容):
        //   jar / go   → 编译产物(jar 包)
        //   groovy     → Groovy 源码/压缩包(启动期解释执行并编译预热:
        //                 第一轮迭代才编会让首秒 TPS 低一截,被误读成 SUT 慢)
        //   lua        → Lua 源码(luaj 解释执行)
        String type = sc.script.type == null ? "" : sc.script.type;
        // 脚本相对路径按**场景所在目录**解析,不按进程工作目录——
        // 否则 cd 到别处跑同一份场景就找不到脚本(Go 侧 ScenarioPath 的
        // 同一条规则)。这也是"zip 包能跑"的前提:展开目录就是场景目录。
        Path scriptPath = resolveScriptPath(sc.script.path, scenarioPath);
        Script script;
        GroovyLoader groovy = null;
        LuaLoader luaLoader = null;
        switch (type) {
            case "jar", "go" -> {
                script = new JarLoader(scriptPath).load(sc.script.name);
            }
            case "groovy" -> {
                groovy = new GroovyLoader(scriptPath);
                script = groovy.load(sc.script.name);
            }
            case "lua" -> {
                luaLoader = new LuaLoader(scriptPath);
                script = luaLoader.load();
            }
            case "yaml" -> throw new IllegalArgumentException(
                    "yaml 声明式方言 Java 侧未实现(用 jar/groovy/lua 三态)");
            default -> throw new IllegalArgumentException(
                    "未知 script.type: " + type + "(可用 jar / groovy / lua)");
        }
        if (script == null) {
            throw new IllegalStateException("脚本加载失败: " + sc.script.path
                    + (sc.script.name != null ? " 入口 " + sc.script.name : " (自动发现)"));
        }

        // 指标桶:所有用户共享一个总量桶(live 每秒渲染是后续增量),
        // 但记进去的每一项都走与 Go 相同的 Bucket API。并发写安全:
        // Bucket 的 tx/errors 是并发容器、iterations 是原子整数,
        // LatencyStat.add 已加 synchronized(阶段 4 多用户共享桶的前提)。
        Bucket total = new Bucket();
        // 挂到进程级引用:serve 的快照从这里读(清空时机在方法尾部)。
        CURRENT.set(total);

        int users = Math.max(1, sc.pool.users);
        Instant start = Instant.now();
        // 运行中控制(docs/03 §6.1):deadlineNanos 由 ControlPlane 轮询更新
        // (extendSeconds/setDurationSeconds 改这里;fixed 模式还可改 TPS)。
        long deadlineNanos = resolveDeadline(sc, start);
        // 已处理的控制文件改动标记(control.yaml 是"文件变化即生效",
        // 引擎侧按 mtime 判断有没有新指令——与 Go 的轮询同一策略)。
        final java.nio.file.Path controlPath = scenarioPath.toAbsolutePath()
                .getParent().resolve("control.yaml");
        AtomicLong iterTotal = new AtomicLong(); // iterations 模式的全局占号
        // 流控器:与 Go 侧 agent.go 的 throttle.New(mode, tps, users) 对应。
        Limiter limiter = newLimiter(sc, users);

        // 参数加载器:本地文件通道(阶段4)。数据文件按场景所在目录解析
        // (Go 侧 ScenarioPath 的同一规则,不按进程工作目录)。
        Path scenarioDir = scenarioPath.toAbsolutePath().getParent();
        List<ParamDecl> decls = new ArrayList<>();
        for (Param pr : sc.params) {
            if (pr.local == null || pr.local.file == null || pr.local.file.isEmpty()) {
                continue; // 只接本地通道;tdm 通道报错留给 Loader
            }
            decls.add(new ParamDecl(pr.name, pr.local.file, pr.local.strategy));
        }
        Loader loader = new Loader(scenarioDir, decls);

        // TDM 通道(第二条参数化通道):场景里 source: tdm 的声明在这里装配。
        // strict / degrade 的差别见 TdmRepo 的类注释——"以为是集中管理的数据,
        // 实际用的是本地旧文件"比直接失败更危险,所以 strict 会在启动前预检。
        TdmRepo tdmRepo = new TdmRepo();
        boolean hasTdm = false;
        for (Param pr : sc.params) {
            if (pr.tdm == null || pr.source == null
                    || !pr.source.equals("tdm")) {
                continue;
            }
            if (pr.tdm.endpoint == null || pr.tdm.endpoint.isEmpty()) {
                throw new IllegalArgumentException(
                        "参数 " + pr.name + " 走 TDM 通道但没写 tdm.endpoint");
            }
            tdmRepo.bind(pr.name.substring(Loader.TDM_PREFIX.length()),
                    pr.tdm.endpoint, pr.tdm.space,
                    expandEnv(pr.tdm.token),
                    pr.tdm.timeoutMs, scenarioDir, pr.tdm.fallbackFile);
            hasTdm = true;
            // 键用**去掉前缀**的集合名:Loader 传给 TdmSource 的 set 已是
            // 去掉 "tdm." 的部分(Loader.slotFromTdm 做这件)，所以 bind 的键
            // 必须与它一致——用带前缀的 pr.name 会让运行时找不到绑定，
            // 报"数据集 phones 未配置"而场景里明明写了。
            LOG.info("TDM 数据集: {} → 集合 {}", pr.name,
                    pr.name.substring(Loader.TDM_PREFIX.length()));
        }
        // final:线程 lambda 要捕获它。hasTdm 是在循环里赋值的,
        // 所以不是 effectively final——直接捕获它会编译不过,
        // 而报错只说"必须是 final",指不到是哪个变量。
        final boolean useTdm = hasTdm;
        if (hasTdm) {
            // strict 才预检;degrade 允许 TDM 不可用(它的存在意义就是这个)。
            boolean strict = sc.params.stream().anyMatch(pr -> pr.tdm != null
                    && "strict".equals(pr.tdm.onUnavailable));
            if (strict) {
                tdmRepo.preflight();
            }
            loader.setTdm(new Loader.TdmSource() {
                @Override
                public java.util.Map<String, String> acquire(int userId, String set) {
                    return tdmRepo.acquire(userId, set);
                }

                @Override
                public void release(int userId, String set) {
                    tdmRepo.release(userId, set);
                }
            });
            LOG.info("TDM 数据源: {}{}", tdmRepo.sets(),
                    strict ? "（strict）" : "（degrade 允许降级）");
        }

        // 协议插件(阶段5):按 script.protocol.driver 决定请求走哪条路。
        // driver 为 null 或 "http" → 内置 HTTP 驱动;其它名字 → 协议插件(DLL 直载或 jar SPI)。
        // 装了什么 DLL 都记账(诊断"装了却没生效"先看 skipped)。
        PluginRegistry plugins = PluginRegistry.loadFrom(DriverJson.pluginsDir());

        // 协议驱动分流(装配期就定下来,不在每个用户里重复判断):
        // driver 空或 "http" → 内置 HTTP;否则必须是已加载的插件。
        String driverName = sc.script.protocol == null ? null : sc.script.protocol.driver;
        DriverHandle pluginDriver = null;
        PluginDriver.SessionConfig pluginCfg = null;
        if (driverName != null && !driverName.isEmpty() && !driverName.equals("http")) {
            if (!plugins.has(driverName)) {
                throw new IllegalStateException(
                        "场景声明了协议驱动 " + driverName + "，但未找到对应插件（已加载: "
                                + plugins.names() + "；被跳过: " + plugins.skipped().keySet()
                                + "）。把对应插件（DLL 或 jar）放进 plugins 目录（bin/plugins/ 或 plugins/），"
                                + "并确认场景写的是 script.protocol.driver");
            }
            pluginDriver = plugins.get(driverName);
            Map<String, String> opts = sc.script.protocol.options == null
                    ? Map.of() : sc.script.protocol.options;
            pluginCfg = PluginDriver.SessionConfig.of(
                    opts.getOrDefault("endpoint", "127.0.0.1:80"), 5000, opts);
            LOG.info("协议驱动: {}（{}，ABI {}）", driverName,
                    pluginDriver.source(), pluginDriver.abiVersion());
        }

        // 按用户分派会话(接上流水线后 I/O 在发送段线程上,会话不能是
        // 线程局部的——见 UserSessions 的说明)。
        UserSessions sessions = new UserSessions(pluginDriver, pluginCfg,
                Duration.ofSeconds(3), Duration.ofSeconds(10));

        // 三段流水线:发送段常驻工人在另一个池里做 I/O,组装/处理段留在
        // 虚拟用户线程上。这就是"CPU 段与 IO 段互不挤占"的落地。
        // 只取发送段工人数:组装/处理段在虚拟用户线程上跑(与 Go 的
        // pipeline.New 同一形态——它的 Config.ComposeWorkers 也从未用于
        // 起工人,见 Pipeline 的类注释)。
        int sendW = sc.pool.workers.send > 0 ? sc.pool.workers.send : 32;
        Pipeline pipe = new Pipeline(sendW, 4096,
                r -> {
                    Result out = sessions.execute(r.userId, r.step, r.payload);
                    return new Pipeline.Response(r.userId, r.callId, out, null, 0, 0);
                },
                limiter);

        // 停止机制:轮询场景目录的 control.yaml(stop 指令)。契约与 Go 侧
        // 一致(cmdRun 传 context.Background(),停止靠 control.yaml)——两版
        // 同一条路径,否则"一个生效一个不生效"比没有停止更糟。
        StopFlag stop = new StopFlag(scenarioPath);
        // 控制面轮询:每秒读 control.yaml,把 extendSeconds/setDuration/
        // setTPS 作用到 deadline 与流控器(与 Go 的 watchControlFile 同一策略)。
        final long[] deadlineRef = {deadlineNanos};
        stop.setControlListener(actions -> {
            for (ControlPlane.Action a : actions) {
                switch (a.action()) {
                    case ControlPlane.ACTION_EXTEND_SECONDS -> {
                        deadlineRef[0] += Duration.ofSeconds(a.seconds()).toNanos();
                        LOG.info("控制: deadline 延长 {} 秒", a.seconds());
                    }
                    case ControlPlane.ACTION_SET_DURATION_SECONDS -> {
                        long newDeadline = start.toEpochMilli() * 1_000_000L
                                + Duration.ofSeconds(a.seconds()).toNanos();
                        // setDuration 是"相对启动时刻"——可能把 deadline 拉回过去
                        // (那就是"立刻结束",语义自洽)
                        deadlineRef[0] = newDeadline;
                        LOG.info("控制: 总时长改为 {} 秒", a.seconds());
                    }
                    case ControlPlane.ACTION_SET_TPS -> {
                        limiter.adjustTPS(a.seconds());
                        LOG.info("控制: 目标 TPS 改为 {}", a.seconds());
                    }
                    default -> { }
                }
            }
        });
        stop.startWatching();

        // 集合点:全体虚拟用户共享一个 Group(计数范围 = 整个场景,
        // 这正是集合点要的效果:跨用户会齐)。默认会齐人数 = 场景并发数,
        // 与 Go 侧 agent.go 的"rendGroup"同一语义。
        Group rendezvousGroup = new Group();
        rendezvousGroup.setTimeout(30_000);

        // sink 装配:场景没配 sinks 就只出终局报表(与 Go 一致),
        // 配了才每秒推增量桶。
        SinkHub hub = SinkHub.build(sc, scenarioDir, sc.name);
        hub.startSecondEmitter(total, start);

        Thread[] threads = new Thread[users];
        // Vuser 状态跟踪:全量置 run(LR 面板数据源;done 由线程 finally 置)
        var vuserArr = new java.util.concurrent.atomic.AtomicReferenceArray<String>(users);
        for (int i = 0; i < users; i++) {
            vuserArr.set(i, "run");
        }
        VUSER_STATES.set(vuserArr);
        for (int uid = 1; uid <= users; uid++) {
            final int userID = uid;
            // 启动曲线(与 Go 的 gateUser 同节奏):rampup 每个用户间隔
            // RampupSec/total;step 每 everySec 放 addUsers 个。
            if (!gate(sc, userID, users)) {
                break;
            }
            threads[userID - 1] = new Thread(() -> {
    var states = VUSER_STATES.get();
    try {
        runUser(script, sc, total, userID,
                deadlineRef, iterTotal, limiter, loader, rendezvousGroup, stop,
                        pipe, sessions, useTdm ? tdmRepo : null);
    } finally {
        // 任何退出路径(正常/init 失败/异常)都置 done——init_failed
        // 已在 runUser 内先行标记;这里的 done 是 LR 面板语义"用户停了"
        if (states != null) {
            states.set(userID - 1, "done");
        }
    }
}, "vuser-" + userID);
            threads[userID - 1].start();
        }

        for (Thread t : threads) {
            if (t != null) {
                t.join();
            }
        }
        limiter.stop();
        // 先停流水线(排干在途请求)再关会话:顺序反了的话,还在发送段里
        // 飞的请求会用到已关闭的会话。
        pipe.stop();
        try {
            sessions.close();
        } catch (RuntimeException e) {
            LOG.warn("关闭会话时出错(不影响已产生的指标): {}", String.valueOf(e));
        }
        stop.stopWatching();
        if (stop.isStopped()) {
            // 停止原因必须说出来:"为什么这次压测只有这么点迭代"——没有它
            // 用户只会以为是自己配的结束条件没写对。
            LOG.info("压测已被外部终止: {}（已产生的指标正常计入终局报表）", stop.reason());
        }

        Duration elapsed = Duration.between(start, Instant.now());
        // SLA 判定放在收尾:基于跑完之后的最终状态(过程中算分位数
        // 只会得到越来越准但一直不完整的数字——Go 侧同一条纪律)。
        List<Evaluator.Result> slaResults =
                new Evaluator(sc.sla, elapsed.toNanos() / 1e9).evaluate(total);
        if (!slaResults.isEmpty()) {
            // SLA 判定表是报表输出(stdout),与终局报表同通道,不走日志。
            System.out.println(Evaluator.render(slaResults));
        }

        // 终局快照必须在 sink 关闭前注入(Go 侧同一条顺序纪律:
        // JsonSink 只在 Close 时写文件,顺序颠倒会得到空快照且不报错)。
        JsonSink.Summary sum = new JsonSink.Summary();
        sum.scenario = sc.name;
        sum.total = total;
        sum.tps = elapsed.getNano() == 0 ? 0
                : (double) total.iterations.get() / (elapsed.toNanos() / 1e9);
        sum.elapsedSec = elapsed.toNanos() / 1e9;
        sum.slaJson = slaJson(slaResults);
        // 产物路径随摘要走:桌面结果页的"打开所在目录"要它
        sum.artifacts = hub.artifactPaths();
        // 存终局摘要:结果页要它(与 CURRENT 同一挂法——静态引用跨入口共享)
        LAST_SUMMARY.set(sum.toJson());
        // 收尾 flush:把最后不满一秒的量补发成秒桶(分布式汇聚靠它
        // 才能与引擎本地差值 0——冒烟实测尾部 200~300 次迭代曾永久缺失)
        hub.flush(total);
        hub.finish(sum, slaResults);

        // 关闭全部集合点(残留等待者会挂到进程退出),并报告超时批次——
        // 超时 > 0 说明"有的批没到齐就放了",通常是并发数配得不够,
        // 这是重要的诊断线索,不能静默。
        rendezvousGroup.stopAll();
        // 压缩包形态的 Groovy 脚本会展开到临时目录,这里收口
        // (与 Go 的 scriptbuild defer RemoveAll 同一条纪律)。
        if (groovy != null) {
            groovy.close();
        }
        int rendTimeouts = rendezvousGroup.totalTimeouts();
        if (rendTimeouts > 0) {
            // 每个未到齐的批次都让那一轮判了 script_error(与 Go 一致),
            // 所以这里报的是"有多少轮因集合点失败",而不只是提示。
            LOG.warn("集合点: 有 {} 轮因未到齐而失败(已按 script_error 计入错误率)"
                    + "——检查 pool.users 是否够约定人数", rendTimeouts);
        }

        if (hasTdm) {
            int[] tdmStats = tdmRepo.snapshot();
            LOG.info("TDM 取数: {} 次（失败 {}，降级 {}）  队列剩余 {}  平均延迟 {}ms",
                    tdmStats[0], tdmStats[1], tdmStats[3], tdmStats[2],
                    String.format("%.1f", tdmRepo.fetchLatencyAvgMs()));
        }
        int[] qd = pipe.queueDepths();
        LOG.info("流水线: 请求队列 {}，在途 {}（{} 个发送工人）", qd[0], qd[1], sendW);

        CURRENT.compareAndSet(total, null); // 只清自己这轮(防并发串桶)
        printFinal(total, elapsed, toSlaRows(slaResults));

        // SLA 未达成要以非零退出结束：否则 CI 永远接不住"这次压测不达标"。
        // Go 侧 cmdRun 为这件事专门改过（注释原话"那等于 SLA 白做了"），
        // Java 侧照同一纪律做。
        //
        // "数据不足"不算失败：样本太少时无法判定，把它算成未达成会让
        // 低负载场景永远过不了 CI（docs/06 M6 的语义）。
        for (Evaluator.Result r : slaResults) {
            if (!r.passed && !r.insufficient) {
                LOG.error("SLA 未达成: {}（期望 {}，实际 {}）", r.name, r.expected, r.actual);
                return 2;
            }
        }
        return 0;
    }

    private static List<TerminalReport.SlaRow> toSlaRows(List<Evaluator.Result> results) {
        List<TerminalReport.SlaRow> out = new ArrayList<>();
        for (Evaluator.Result r : results) {
            out.add(new TerminalReport.SlaRow(r.name, r.metric, r.expected,
                    r.actual, r.passed, r.insufficient));
        }
        return out;
    }

    /** SLA 结果的 JSON 片段(终局快照的 sla 字段);无判定时为 null(省略)。 */
    private static String slaJson(List<Evaluator.Result> results) {
        if (results.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(256);
        sb.append('[');
        for (int i = 0; i < results.size(); i++) {
            Evaluator.Result r = results.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":\"").append(BucketJsonEscape.str(r.name))
                    .append("\",\"metric\":\"").append(BucketJsonEscape.str(r.metric))
                    .append("\",\"expected\":\"").append(BucketJsonEscape.str(r.expected))
                    .append("\",\"actual\":\"").append(BucketJsonEscape.str(r.actual))
                    .append("\",\"passed\":").append(r.passed)
                    .append(",\"insufficient\":").append(r.insufficient)
                    .append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    /**
     * 按场景建流控器。与 Go 侧 throttle.New 的三模式语义一致:
     * open 不限、fixed 令牌桶精确控 TPS、closed 固定并发用户数
     * (并发由 users 本身控制;closed 的信号量没有 Release,
     * 它只是最后一道闸,绝不能按请求 acquire)。
     */
    private static Limiter newLimiter(Scenario sc, int users) {
        String mode = sc.throttle == null || sc.throttle.mode == null
                ? "" : sc.throttle.mode;
        switch (mode) {
            case "fixed":
                int tps = sc.throttle.tps > 0 ? sc.throttle.tps : 1;
                return new Fixed(tps);
            case "closed":
                return new Closed(users);
            default:
                return new Open();
        }
    }

    /**
     * 一个虚拟用户的完整生命周期。
     *
     * <p>与 Go 侧 goroutine 内那段一一对应:自己的 Runtime/Session/Context,
     * init 失败即终止(不跑 end),否则迭代到结束条件,最后必跑 end。
     */
    private static void runUser(Script script, Scenario sc, Bucket total, int userID,
                                long[] deadlineNanos, AtomicLong iterTotal,
                                Limiter limiter, Loader loader, Group rendezvous,
                                StopFlag stop, Pipeline pipe, UserSessions sessions,
                                TdmRepo tdmRepo) {
        Runtime rt = new Runtime(total);
        // 参数:走 Loader 的本地文件通道(阶段4)——每用户独立游标,
        // 与 Go 的 params.Loader 语义一致(共享游标会让多个用户取到
        // 同一条数据)。取不到时给脚本侧默认值。
        rt.setParamFunc((name, def) -> {
            try {
                return loader.slot(userID, name, null);
            } catch (Loader.NoSuchParam e) {
                // **只有"参数未声明"才给脚本侧默认值**（与 Go 侧"未配置时
                // 不报错"的路径一致）。
                //
                // 这里一度 catch (RuntimeException)——那是错的：TDM 的
                // IllegalStateException（"数据集返回空"等）也会被吞掉并
                // 返回默认值，脚本拿到空 string 继续跑，而空值会让服务端
                // 收到一个难懂的错误。现象是"降级配了像没配"，完全查不到。
                return def;
            }
        });
        // 会话不再在这里建:接上流水线后 I/O 发生在发送段工人线程上,
        // 所以会话要按 userId 分派(见 UserSessions 的说明——同一用户的
        // 迭代是串行的,所以按用户分派就足够安全)。
        final AtomicLong callId = new AtomicLong();

        // 集合点:脚本调 api.rendezvous(N) 时等到 N 人齐再一起放行。
        // 不装配的话 Runtime 会明确报错(不能静默 no-op)。
        rt.setRendezvousFunc(expected -> {
            com.bb_docs.hermitix.load.rendezvous.Point.Outcome out = rendezvous.waitDefault(expected);
            // 超时/停止一律抛错——与 Go 一致:它的 Lua 绑定是
            // L.RaiseError("集合点等待失败: ..."),本轮因此记 script_error。
            //
            // 我一度让超时静默放行(以为"超时不该打断压测"),与 Go 对照后
            // 发现那会让同一场景两版结论相反:约定 8 人而只有 4 个用户时,
            // Go 报 100% 错误率(4/4 轮失败),Java 报 0%——一次容量压测
            // 里"跑得干净"和"根本跑不起来"是天壤之别。
            if (out == com.bb_docs.hermitix.load.rendezvous.Point.Outcome.TIMEOUT) {
                throw new IllegalStateException("集合点等待失败: 集合点等待超时");
            }
            if (out == com.bb_docs.hermitix.load.rendezvous.Point.Outcome.STOPPED) {
                throw new IllegalStateException("集合点等待失败: 集合点已关闭");
            }
        });
        // 走三段流水线:本线程(组装/处理段)在这里挂起,发送段在另一个
        // 线程池里完成 I/O,响应经等待表回来继续执行。流控由 pipeline
        // 内部在"入队之前"生效(只对 fixed),这里不再重复 Acquire——
        // 两处都取会变成双重限速,数字对不上。
        rt.setSender((step, msg) -> {
            long id = callId.incrementAndGet();
            Pipeline.Request req = new Pipeline.Request(step, msg, userID, id,
                    System.nanoTime());
            Pipeline.Response res = pipe.submit(req);
            if (res.err != null) {
                return Result.failed(step, res.err, ErrKind.TRANSPORT_ERROR);
            }
            if (res.result instanceof Result r) {
                return r;
            }
            // 发送段把会话结果放在 result 里(插件路径已解析成 Result)
            if (res.result instanceof String s) {
                return DriverJson.parse(s, step);
            }
            return Result.failed(step, new IllegalStateException(
                    "发送段返回了意外的结果类型: "
                            + (res.result == null ? "null" : res.result.getClass())),
                    ErrKind.SCRIPT_ERROR);
        });
        UserContext ctx = new UserContext(rt, userID, 0);
        Api api = rt;
        ScriptFuncs f = ScriptFuncs.of(script);

        // init:失败判 init_failed,不进迭代、不跑 end(Go 侧同语义)。
        try {
            f.runInit(ctx, api);
        } catch (Throwable t) {
            total.addError(ErrKind.INIT_FAILED);
            total.addErrorDetail("用户 " + userID + " init: " + t.getMessage());
            LOG.warn("虚拟用户: 用户 {} 初始化失败: {}", userID, String.valueOf(t));
            var st = VUSER_STATES.get();
            if (st != null) {
                st.set(userID - 1, "init_failed");
            }
            return;
        }

        long maxIterations = resolveMaxIterations(sc);
        while (true) {
            // 停止是协作式:每轮开头检查一次,"最长多跑完当前迭代"才停
            // (与 Go 的 ctx 取消同一语义)。
            if (stop.isStopped()) {
                break;
            }
            // deadlineRef[0] 是运行中可控的(控制面会改);0 = 不按时间截止。
            if (deadlineNanos[0] > 0 && System.nanoTime() >= deadlineNanos[0]) {
                break;
            }
            if (maxIterations > 0) {
                // 全局占号:所有用户共享一个计数器,拿到号才跑这一轮
                // (与 Go 侧 iterMu 保护的 iterTotal 同一语义)。
                if (iterTotal.incrementAndGet() > maxIterations) {
                    break;
                }
            }

            int iter = (int) iterTotal.get();
            ctx.setIteration(iter);
            // 必须在 RunAction 之前:composeMs 以它为测量起点
            // (Go 侧 a.BeginIteration() 的同一条注释)。
            rt.beginIteration();

            Throwable actionErr = null;
            try {
                f.runAction(ctx, api, iter);
            } catch (Throwable t) {
                // 单轮 panic 兜住:该轮判 script_error,压测继续
                // (Go 侧 docs/04 §8 的承诺:单用户 panic 不影响其他用户)。
                actionErr = t;
            }

            total.iterations.incrementAndGet();
            if (actionErr != null) {
                total.addError(ErrKind.SCRIPT_ERROR);
                total.addErrorDetail("用户 " + userID + " action: " + actionErr.getMessage());
            } else {
                total.addError(ErrKind.OK);
            }
        }

        // end 无论成败都要跑;失败只记录(Go 侧同语义)。
        Throwable endErr = f.runEndSafely(ctx, api);
        if (endErr != null) {
            LOG.warn("虚拟用户: 用户 {} end 段失败(不影响指标): {}", userID, String.valueOf(endErr));
        }
        // 归还本用户在 TDM 上的全部租约:不还的话 TDM 侧数据会被占满,
        // 其他测试取不到数(Go 的 ReleaseUser 同一条)。
        if (tdmRepo != null) {
            tdmRepo.releaseUser(userID);
        }
        // 会话由 UserSessions 统一持有与关闭(收尾在 run 里做),
        // 用户线程只负责自己的循环。
    }

    /** 启动曲线。返回 false 表示不再放后续用户进场。 */
    private static boolean gate(Scenario sc, int uid, int total) {
        if (sc.rampup == null || sc.rampup.mode == null || sc.rampup.mode.isEmpty()
                || sc.rampup.mode.equals("all")) {
            return true;
        }
        switch (sc.rampup.mode) {
            case "rampup": {
                int rampSec = sc.rampup.rampupSec > 0 ? sc.rampup.rampupSec : 1;
                long perNanos = Duration.ofSeconds(rampSec).toNanos() / total;
                sleepNanos(perNanos);
                return true;
            }
            case "step": {
                int batch = sc.rampup.step.addUsers;
                if (batch <= 0) {
                    return true;
                }
                boolean isBatchHead = (uid == 1) || ((uid - 1) % batch == 0);
                if (isBatchHead && uid > 1) {
                    sleepNanos(Duration.ofSeconds(Math.max(1, sc.rampup.step.everySec)).toNanos());
                }
                return true;
            }
            default:
                return true;
        }
    }

    private static void sleepNanos(long nanos) {
        if (nanos <= 0) {
            return;
        }
        long ms = nanos / 1_000_000;
        int ns = (int) (nanos % 1_000_000);
        try {
            Thread.sleep(ms, ns);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** duration 模式的截止时刻(nanoTime);其它模式返回 0 表示不按时间截止。 */
    private static long resolveDeadline(Scenario sc, Instant start) {
        if (sc.run == null || sc.run.mode == null || !sc.run.mode.equals("duration")) {
            return 0;
        }
        long sec = sc.run.durationSec > 0 ? sc.run.durationSec : 60;
        return System.nanoTime() + Duration.ofSeconds(sec).toNanos();
    }

    private static long resolveMaxIterations(Scenario sc) {
        if (sc.run != null && sc.run.mode != null && sc.run.mode.equals("iterations")) {
            return Math.max(0, sc.run.iterations);
        }
        return 0;
    }

    /** 展开 ${ENV_VAR}（token 之类的敏感值不该写死在场景里）。 */
    private static String expandEnv(String s) {
        if (s == null || !s.contains("${")) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            int start = s.indexOf("${", i);
            if (start < 0) {
                out.append(s, i, s.length());
                break;
            }
            out.append(s, i, start);
            int end = s.indexOf('}', start);
            if (end < 0) {
                out.append(s.substring(start));
                break;
            }
            String name = s.substring(start + 2, end);
            String v = System.getenv(name);
            out.append(v == null ? "" : v);
            i = end + 1;
        }
        return out.toString();
    }

    private static void printFinal(Bucket total, Duration elapsed,
                                   List<TerminalReport.SlaRow> slas) {
        // 终局报表是报表输出(stdout),不走日志(P2 日志统一决策)。
        TerminalReport.Snapshot snap =
                TerminalReport.snapshotOf(total, elapsed, 0, 0);
        System.out.println();
        System.out.println(TerminalReport.renderFinal(snap, slas));
    }
}
