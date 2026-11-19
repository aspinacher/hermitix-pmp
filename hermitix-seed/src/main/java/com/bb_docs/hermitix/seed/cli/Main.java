package com.bb_docs.hermitix.seed.cli;

import com.bb_docs.hermitix.seed.service.DelimitedDiffService;
import com.bb_docs.hermitix.seed.service.DiffService;
import com.bb_docs.hermitix.seed.service.InferService;
import com.bb_docs.hermitix.seed.service.Issue;
import com.bb_docs.hermitix.seed.service.PackService;
import com.bb_docs.hermitix.seed.service.ParamService;
import com.bb_docs.hermitix.seed.service.PluginLoader;
import com.bb_docs.hermitix.seed.service.PluginPolicy;
import com.bb_docs.hermitix.seed.service.PluginScaffold;
import com.bb_docs.hermitix.seed.service.PreviewService;
import com.bb_docs.hermitix.seed.service.Registries;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunResult;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.ScriptValidator;
import com.bb_docs.hermitix.seed.service.TableDiffService;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.infer.ColumnGuess;
import com.bb_docs.hermitix.seed.infer.DbInferrer;
import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.DraftScript;
import com.bb_docs.hermitix.seed.infer.ExcelInferrer;
import com.bb_docs.hermitix.seed.infer.FixedLengthInferrer;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.web.WebServer;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * hermitix-seed 命令行入口（见 docs/07 §3）。
 *
 * <p>已实现的子命令：{@code run} / {@code preview} / {@code check} / {@code infer} /
 * {@code diff} / {@code verify} / {@code replay} / {@code plugin list|new} /
 * {@code serve} / {@code pack} / {@code unpack} / {@code param get|set} / {@code gui}。
 */
@Command(name = "hermitix-seed", mixinStandardHelpOptions = true, version = "hermitix-seed 0.1.0",
        description = "插件化、脚本驱动的测试数据生成工具",
        subcommands = {Main.RunCommand.class, Main.PreviewCommand.class, Main.CheckCommand.class,
                Main.InferCommand.class, Main.DiffCommand.class, Main.VerifyCommand.class,
                Main.ReplayCommand.class, Main.PluginCommand.class, Main.ServeCommand.class,
                Main.PackCommand.class, Main.UnpackCommand.class, Main.ParamCommand.class,
                Main.ExecNodeCommand.class, Main.NodeCommand.class})
public final class Main implements Callable<Integer> {

    @Override
    public Integer call() {
        CommandLine.usage(this, System.out);
        return 0;
    }

    public static void main(String[] args) {
        CommandLine cmd = new CommandLine(new Main());
        cmd.setExecutionExceptionHandler((ex, commandLine, parseResult) -> {
            System.err.println("运行失败：" + ex.getMessage());
            return 2;
        });
        System.exit(cmd.execute(args));
    }

    /**
     * 校验 {@code --rows}：必须为正数。
     *
     * <p>实测 {@code preview -n -3} 抛的是 JDK 内部的
     * {@code Illegal Capacity: -3}——既不提参数名，也不像人话。
     * 用户看到这串根本不知道是 -n 传错了。{@code -n 0} 则静默输出 0 行，
     * 看着像成功。两者都在参数边界就该挡住。
     */
    private static int requirePositiveRows(int n) {
        if (n < 1) {
            throw new IllegalArgumentException("--rows 必须 ≥ 1（要预览/比对多少行），实际：" + n);
        }
        return n;
    }

    /** 装配内置能力并加载插件（见 docs/06 §4）——各子命令共用，避免行为不一致。 */
    private static Registries registries(Path workspace) {
        WorkspaceConfig config = WorkspaceConfig.load(workspace);
        return Registries.withPlugins(Registries.pluginDirs(workspace), config.pluginPolicy(),
                new Registries.PluginLog() {
                    @Override
                    public void loaded(String description) {
                        System.out.println("已加载插件：" + description);
                    }

                    @Override
                    public void skipped(String reason) {
                        System.err.println("插件已跳过：" + reason);
                    }
                });
    }

    /** {@code hermitix-seed run <脚本> [-o 输出根] [--seed N] [--shards K] [-p k=v ...]} */
    @Command(name = "run", description = "运行造数脚本，产出到批次目录")
    static final class RunCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "脚本", description = "造数脚本路径（*.groovy）")
        Path script;

        @Option(names = {"-o", "--out"}, paramLabel = "目录", description = "输出根目录（默认取工作区配置）")
        Path outputRoot;

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Option(names = "--seed", description = "随机种子（默认 1）")
        long seed = 1L;

        @Option(names = "--from", paramLabel = "行号",
                description = "起始行号（含，默认 0）。同索引同值：--from 50 生成 50~59 与全量取 50~59 逐字节一致")
        Long fromIndex;

        @Option(names = "--to", paramLabel = "行号",
                description = "结束行号（不含，默认=脚本 rows）。[from,to) 的宽度即条数")
        Long toIndex;

        @Option(names = "--shards", description = "分片并行数（默认 1=串行）；只改并行度，不影响结果")
        Integer shards;

        @Option(names = "--executor", paramLabel = "local|node:<url>",
                description = "执行位置：local（默认）/ nodes（按 nodes: 段轮询分散）/ node:<地址>（见 docs/30）")
        String executor = "local";

        @Option(names = {"-p", "--param"}, paramLabel = "k=v", description = "外部参数，可重复")
        Map<String, String> params = new LinkedHashMap<>();

        /**
         * 失败时多打印一行运维信息（batch 目录 + 残单 + 复现命令）。
         *
         * <p>docs/14 §5 给运维的那一档要的是「失败原因、checkpoint、复现指令」。
         * 这些数据一直都在（残单里记着 script/seed/params），只是失败路径上
         * 一行都没打：实测跑一半失败只输出「运行失败：…」，
         * 运维无从知道产物落在哪、更不知道该用什么命令重跑。
         *
         * <p>刻意不做成"打印堆栈"：那对排查 Groovy 内部有用，对"能不能重跑"没用。
         */
        @Option(names = "--verbose", description = "失败时额外打印批次目录、残单位置与复现命令")
        boolean verbose;

        /** 与 {@code check --json} 同一套结构（docs/14 §6 的 CI 契约）。 */
        @Option(names = "--json", description = "以 JSON 输出运行结果（失败时含错误码，便于 CI 分类）")
        boolean json;

        @Override
        public Integer call() {
            WorkspaceConfig config = WorkspaceConfig.load(workspace);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            // 配置里的 outputRoot 相对工作区目录解析
            Path root = outputRoot != null ? outputRoot : workspace.resolve(config.outputRoot());

            Registries registries = registries(workspace);
            reportStaticWarnings(def, registries, json);
            boolean spread = executor != null && executor.equalsIgnoreCase("nodes");
            RunResult result;
            try {
                // executorOf 也放进 try：它抛的是**配置类**失败（节点 id 不存在、
                // 地址没给 / executor 取值非法）——那正是运维最需要上下文的时候，
                // 只丢一行「配置中没有执行节点 X」等于让他自己去猜该传什么。
                RunService service = spread
                        ? new RunService(registries.generators(), registries.sinks(),
                                executorOf("local", registries, config), config.nodes())
                        : new RunService(registries.generators(), registries.sinks(),
                                executorOf(executor, registries, config));
                result = service
                        .run(def, new RunOptions(params, seed, root, config.batchPattern(),
                                LocalDateTime.now(), script.toString(), shards,
                                config.defaultEncoding(),
                                fromIndex == null ? 0 : fromIndex, toIndex));
            } catch (RuntimeException e) {
                // 残单已由 RunService 落盘（docs/30 §10），这里只负责把它指出来。
                // 不重新生成路径——那会与 RunService 的批次命名漂移。
                if (verbose) {
                    reportFailure(e, script, seed, params, workspace, root);
                }
                if (json) {
                    // 失败也要给机器读的输出：CI 靠退出码只知道"败了"，
                    // 要靠 code 分类（是数据不合法、还是节点连不上）就得有错误码。
                    // 先问校验器：**静态问题它有精确码**（HERMITIX-SEED-SC/REL/SINK…），
                    // 只有真·运行期失败才退回 UNKNOWN。
                    printJson(def.name(), def.entities().size(), false,
                            List.of(Issue.error(
                                    errorCodeOf(e, registries, def), e.getMessage())),
                            0);
                }
                throw e;
            }

            System.out.println("执行位置：" + describe(executor));
            System.out.println("脚本    ：" + def.name() + "（" + def.entities().size() + " 个实体）");
            System.out.println("批次目录：" + result.batchDir());
            System.out.println("产出文件：" + result.files().size() + " 个");
            for (Path file : result.files()) {
                System.out.println("  - " + file.getFileName());
            }
            System.out.println("运行清单：" + result.manifest());
            return 0;
        }

        /**
         * 跑之前把**静态校验的警告**打出来（不影响退出码）。
         *
         * <p>{@code run} 此前完全不过 {@code ScriptValidator}，于是
         * 「配了不报错也不生效」这类问题在 `run` 的输出里一字不提
         * （实测：脚本带 {@code seq.cycle}/{@code str.charset} 两个虚构参数，
         * `check` 报 2 条 SC06 警告，`run` 只打印批次目录，字都不提）。
         * 而 `run` 是用户与 CI 真正会跑的命令（CLAUDE.md：CI 跑的是 run）。
         *
         * <p>**只报警告、不报错误、不改退出码**：错误级问题 `run` 自己就会抛
         * （未注册的生成器类型、路径越界等实测都会在执行期炸出可读报错），
         * 在这里先拦一遍只会重复；而若校验器有误报，让 `run` 因此失败是
         * 把"检查工具的问题"升级成"生产命令的故障"——代价不对称。
         * 警告则相反：它提示一个**本会静默发生**的问题，零风险。
         *
         * <p>{@code --json} 时改走 **stderr**：stdout 要留给机器读的输出
         * （`run --json` 目前成功路径还没吐 JSON，但先守规矩——
         * 往 stdout 掺人话正是早先 `--verbose` 犯过的错）。
         */
        private static void reportStaticWarnings(ScriptDef def, Registries registries,
                                                 boolean json) {
            List<Issue> issues = new ScriptValidator(registries.generators(), registries.sinks())
                    .validate(def);
            List<Issue> warnings = issues.stream()
                    .filter(i -> i.level() == Issue.Level.WARN).toList();
            if (warnings.isEmpty()) {
                return;
            }
            java.io.PrintStream out = json ? System.err : System.out;
            out.println("脚本有 " + warnings.size() + " 条静态警告（仍继续运行，"
                    + "完整列表见 check 命令）：");
            for (Issue w : warnings) {
                out.println("  [警告] " + w.code() + " " + w.message());
            }
        }

        /**
         * 失败时给运维的那一档输出（docs/14 §5）：批次目录、残单、复现命令。
         *
         * <p>批次目录**不重新推名字**，而是取产出根下最近修改的那个——
         * 名字规则归 {@code RunService}，这里再推一份必然漂移
         * （CLAUDE.md 坑 2「别顺手多加一点」的同类）。找不到就明说找不到。
         */
        private static void reportFailure(RuntimeException failure, Path script, long seed,
                                          Map<String, String> params, Path workspace,
                                          Path root) {
            System.err.println("失败详情：");
            // 只报**这次运行**的目录：RunService 在失败时把批次目录挂在异常上。
            // 不去扫产出根——那会翻出别的运行留下的目录，报出来是误导。
            Path batch = com.bb_docs.hermitix.seed.service.RunService.batchDirOf(failure);
            if (batch != null) {
                System.err.println("  批次目录：" + batch);
                System.err.println("  残单    ：" + batch.resolve("manifest.partial.json")
                        + "（记录已成功的卷，可用于核对进度）");
            } else {
                // 没跑到建批次那一步（比如配置/参数阶段就失败了）：
                // 明说"没有产物"，别把别处的目录指给用户
                System.err.println("  批次目录：本次运行未创建（失败发生在生成之前，"
                        + "无产物可核对）");
            }
            System.err.print("  复现命令：hermitix-seed run " + script);
            if (!params.isEmpty()) {
                for (Map.Entry<String, String> e : params.entrySet()) {
                    System.err.print(" -p " + e.getKey() + "=" + e.getValue());
                }
            }
            System.err.println(" --seed " + seed + " -w " + workspace);
        }

        /**
         * {@code --executor} 取值 → 执行器（见 docs/30 §1）。
         *
         * <p>「谁来做」这一跳只在 Controller 这一处决定——这正是拆缝的目的：
         * 换成执行节点不改任何派发逻辑。
         */
        private static com.bb_docs.hermitix.seed.service.exec.Executor executorOf(
                String spec, Registries registries, WorkspaceConfig config) {
            String s = spec == null ? "local" : spec.trim();
            if (s.equalsIgnoreCase("local")) {
                return new com.bb_docs.hermitix.seed.service.exec.LocalExecutor(
                        registries.generators(), registries.sinks(), Path.of("."));
            }
            if (s.equalsIgnoreCase("nodes")) {
                // 用 hermitix-seed.yaml 的 nodes: 段轮询分散；段为空时 RunService 会退回本地
                return new com.bb_docs.hermitix.seed.service.exec.LocalExecutor(
                        registries.generators(), registries.sinks(), Path.of("."));
            }
            if (s.regionMatches(true, 0, "node:", 0, 5)) {
                String what = s.substring(5).trim();
                if (what.isEmpty()) {
                    throw new IllegalArgumentException("--executor node: 后面要跟执行节点地址或 "
                            + "nodes: 里配置的节点 id，如 node:http://10.0.0.7:8081 或 node:nodeA");
                }
                // 形如 http(s):// 就是直连地址；否则按 nodes: 里的 id 查
                if (what.regionMatches(true, 0, "http://", 0, 7)
                        || what.regionMatches(true, 0, "https://", 0, 8)) {
                    return new com.bb_docs.hermitix.seed.service.exec.HttpExecutor(what);
                }
                return config.nodes().executorFor(what);
            }
            throw new IllegalArgumentException("--executor 只支持 local / nodes / node:<地址>，实际：" + spec);
        }

        private static String describe(String spec) {
            if (spec == null || spec.isBlank() || spec.equalsIgnoreCase("local")) {
                return "本进程（local）";
            }
            if (spec.equalsIgnoreCase("nodes")) {
                return "多节点轮询分散（nodes:）";
            }
            return "执行节点 " + spec.substring(5);
        }
    }

    /** {@code hermitix-seed preview <脚本> [-e 实体] [-n 行数] [--seed N] [-p k=v ...]} */
    @Command(name = "preview", description = "干跑预览前 N 行（不落盘）")
    static final class PreviewCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "脚本", description = "造数脚本路径（*.groovy）")
        Path script;

        @Option(names = {"-e", "--entity"}, paramLabel = "实体", description = "实体名（默认第一个有输出端的实体）")
        String entityName;

        @Option(names = {"-n", "--rows"}, paramLabel = "行数", description = "预览行数（默认 20）")
        int rowCount = 20;

        @Option(names = "--seed", description = "随机种子（默认 1）")
        long seed = 1L;

        @Option(names = {"-p", "--param"}, paramLabel = "k=v", description = "外部参数，可重复")
        Map<String, String> params = new LinkedHashMap<>();

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Override
        public Integer call() {
            // 与应用配置后再预览：否则脚本依赖的默认编码（如 GBK）会丢失，
            // 定长预览的字节宽度与填充就会算错
            requirePositiveRows(rowCount);
            WorkspaceConfig config = WorkspaceConfig.load(workspace);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            EntityDef entity = pickEntity(def, entityName);
            RunOptions options = new RunOptions(params, seed, Path.of("."), null, LocalDateTime.now(),
                    script.toString(), null, config.defaultEncoding());
            PreviewService service = new PreviewService(registries(workspace).generators());

            System.out.println("实体：" + entity.name() + "（共 " + entity.rows() + " 行）");
            OutputDef output = entity.outputs().isEmpty() ? null : entity.outputs().get(0);

            if (output == null) {
                int index = 1;
                for (RowData row : service.rows(def, entity, rowCount, options)) {
                    System.out.println("  #" + (index++) + "  " + describe(row));
                }
                return 0;
            }

            PreviewService.Preview preview = service.preview(def, entity, output, rowCount, options);
            System.out.println("输出：" + output.name() + "（" + output.sink() + "）");
            if (preview.width() > 0) {
                System.out.println("  * 列起始：字节 " + preview.columnStarts());
                for (String ruler : PreviewService.ruler(preview.width(), preview.columnStarts())) {
                    System.out.println("  " + ruler);
                }
            }
            int index = 1;
            for (String line : preview.lines()) {
                System.out.println("  #" + (index++) + "  " + line);
            }
            return 0;
        }

        private static EntityDef pickEntity(ScriptDef def, String name) {
            if (name != null) {
                return def.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
            }
            return def.entities().stream().filter(e -> !e.outputs().isEmpty()).findFirst()
                    .orElseGet(() -> def.entities().get(0));
        }

        private static String describe(RowData row) {
            StringBuilder sb = new StringBuilder();
            for (RowData.NamedValue nv : row.values()) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(nv.name()).append('=').append(nv.value().asText());
            }
            return sb.toString();
        }
    }

    /** {@code hermitix-seed check <脚本>} —— 静态 + 语义校验；有错误返回码 1。 */
    @Command(name = "check", description = "校验脚本（静态 + 语义），不运行")
    static final class CheckCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "脚本", description = "造数脚本路径（*.groovy）")
        Path script;

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        /**
         * JSON 输出（给 CI 机读分类用，见 docs/14 §6）。
         *
         * <p>字段直接来自 {@link Issue} 已有的三件：{@code level}/{@code code}/{@code message}——
         * 不另造字段。HTTP 层早已是 {@code {"error": ...}} 口径（见 {@code WebServer.safe}），
         * 这里沿用同一套键名，三端一致。
         */
        @Option(names = "--json", description = "以 JSON 输出校验结果（含错误码，便于 CI 分类）")
        boolean json;

        @Override
        public Integer call() {
            ScriptDef def = WorkspaceConfig.load(workspace).apply(new ScriptLoader().load(script));
            Registries registries = registries(workspace);
            List<Issue> issues = new ScriptValidator(registries.generators(), registries.sinks())
                    .validate(def);

            long errors = issues.stream().filter(Issue::isError).count();
            if (json) {
                printJson(def.name(), def.entities().size(), errors == 0,
                        issues, errors);
            } else if (issues.isEmpty()) {
                System.out.println("校验通过：" + def.name() + "（" + def.entities().size() + " 个实体）");
            } else {
                for (Issue issue : issues) {
                    System.out.println(issue);
                }
            }
            if (!json) {
                System.out.println("共 " + issues.size() + " 条问题（错误 " + errors + "，警告 "
                        + (issues.size() - errors) + "）");
            }
            return errors > 0 ? 1 : 0;
        }
    }

    /**
     * JSON 输出，结构与 {@code WebServer.safe} 的错误口径一致。
     *
     * <p>放在 {@link Main} 层而不是 {@code CheckCommand} 里：{@code run} 的失败路径
     * 也要用它。docs/14 §6 承诺的是「CLI --json 输出时附带错误码，便于 CI 分类」，
     * 而 CI 真正跑的是 {@code run}——只在 check 上有等于承诺只兑现了一半。
     *
     * <p><b>只描述"这一次调用的成败"</b>：{@code ok=false} 时调用方必须已经给出
     * 一条带 message 的 issue（{@code run} 的失败走这支），而不是指望本方法
     * 从 {@code issues} 里再挑一条。我第一版在这里做"若失败就自动补一条」，
     * 结果 {@code check} 有错时也走进这支、message 传了 null，
     * 输出 {@code ok:false} 配一个空 message，且 errors 多加 1（重复计数）——
     * 全是我自己的测试抓出来的。
     *
     * @param ok 本次调用是否成功；false 时 {@code issues} 必须非空且首条带 message
     */
    private static void printJson(String scriptName, int entityCount, boolean ok,
                                  List<Issue> issues, long errors) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("script", scriptName == null ? "" : scriptName);
        root.put("entities", entityCount);
        root.put("ok", ok);
        root.put("errors", ok ? errors : Math.max(errors, 1));
        root.put("warnings", ok ? issues.size() - errors : 0);
        List<Map<String, Object>> list = new ArrayList<>(issues.size());
        for (Issue issue : issues) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("level", issue.isError() ? "error" : "warn");
            m.put("code", issue.code());
            m.put("message", issue.message());
            list.add(m);
        }
        root.put("issues", list);
        System.out.println(com.bb_docs.hermitix.seed.web.Json.of(root));
    }

    /**
     * 给失败挑一个错误码（docs/14 §6 的域前缀：{@code SC}/{@code REL}/{@code SINK}/
     * {@code CFG}…）。
     *
     * <p><b>先问校验器，再退回文本匹配</b>：静态问题（重名、悬空引用、路径越界……）
     * {@code ScriptValidator} 有**精确码**，那才是 CI 能可靠分类的东西。
     * 文本匹配只作兜底——它依赖「中文说明里恰好带着码」，改一次措辞就静默失效。
     *
     * <p>都不命中时给 {@link #UNKNOWN_CODE}：宁可归到"未知"再由人看 message，
     * 也不能让 CI 的分类 switch 落空。
     */
    private static String errorCodeOf(RuntimeException e, Registries registries, ScriptDef def) {
        for (Issue issue : new ScriptValidator(registries.generators(), registries.sinks())
                .validate(def)) {
            if (!issue.isError()) {
                continue;
            }
            // 只取"真的会造成失败"的那类：警告不阻断运行
            return issue.code();
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("HERMITIX-SEED-[A-Z]+\\d+")
                .matcher(e.getMessage() == null ? "" : e.getMessage());
        return m.find() ? m.group() : UNKNOWN_CODE;
    }

    /** 失败里抽不出已知错误码时的兜底码（见 {@link #errorCodeOf}）。 */
    private static final String UNKNOWN_CODE = "HERMITIX-SEED-UNKNOWN";

    /** {@code hermitix-seed infer <样例> [--type auto|fixed|delimited|excel|json|db] [-o 草稿.groovy]} */
    @Command(name = "infer",
            description = "从样例反推结构（定长 / 分隔 / Excel / JSON / DB 表），可选输出草稿脚本")
    static final class InferCommand implements Callable<Integer> {

        @Parameters(index = "0", arity = "0..1", paramLabel = "样例", description = "样例文件（--type db 时可省略）")
        Path sample;

        @Option(names = {"-o", "--out"}, paramLabel = "文件", description = "把草稿脚本写到该文件")
        Path out;

        @Option(names = "--type", paramLabel = "类型",
                description = "样例类型：auto（默认）/ fixed / delimited / excel / json / db")
        String type = "auto";

        @Option(names = "--url", paramLabel = "JDBC URL", description = "（db）连接串")
        String url;

        @Option(names = "--user", paramLabel = "用户", description = "（db）用户名")
        String user;

        @Option(names = "--passwordEnv", paramLabel = "环境变量名", description = "（db）密码所在环境变量")
        String passwordEnv;

        @Option(names = "--table", paramLabel = "表名", description = "（db）要反推的表")
        String table;

        @Override
        public Integer call() {
            String kind = type == null ? "auto" : type.toLowerCase(java.util.Locale.ROOT);
            if (kind.equals("db")) {
                db();
                return 0;
            }
            if (sample == null) {
                throw new IllegalArgumentException("缺少样例文件参数");
            }
            print(InferService.inferFile(sample, kind));
            return 0;
        }

        /** db 分支：反推结论同样由服务层产出，这里只负责连接与打印。 */
        private void db() {
            if (url == null) {
                throw new IllegalArgumentException("--type db 需要 --url");
            }
            if (table == null) {
                throw new IllegalArgumentException("--type db 需要 --table");
            }
            String password = requireEnvPassword(passwordEnv);
            try (Connection connection = DriverManager.getConnection(url, user, password)) {
                print(InferService.inferDb(connection, table));
            } catch (SQLException e) {
                throw new IllegalStateException("连接数据库失败：" + e.getMessage(), e);
            }
        }

        /**
         * 打印反推结论并（若给了 -o）写草稿。
         *
         * <p>本方法**只做渲染**：反推判定全在 {@link InferService}，CLI 与 Web 共用。
         * 早先那一套 fixed()/delimited()/excel()/json()/autoDetect() 各自推断、
         * 各自打印、各自写盘——Web 想要同样的能力只能照抄一遍，
         * 而照抄的那份迟早和这边的行为分叉。
         */
        private void print(InferService.Result result) {
            System.out.println("类型：" + result.kind());
            if (result.encoding() != null) {
                System.out.println("编码：" + result.encoding());
            }
            if (result.width() != null) {
                System.out.println("行宽：" + result.width() + " 字节");
            }
            if (result.delimiter() != null) {
                System.out.println("分隔符：" + printable(result.delimiter().charAt(0)));
            }
            if (!result.sampleType().equals("fixed")) {
                System.out.println("表头：" + (result.hasHeader() ? "有" : "无"));
            }
            if (result.primaryKey() != null) {
                System.out.println("主键：" + result.primaryKey());
            }
            result.foreignKeys().forEach(fk -> System.out.println("外键：" + fk));
            System.out.println("反推出 " + result.columns().size() + " 列：");
            for (InferService.Column column : result.columns()) {
                System.out.println("  " + describe(column));
            }
            result.notes().forEach(note -> System.out.println("  注：" + note));
            writeIfRequested(result.draft());
        }

        /** 一列的可读形式：定长列带上物理位置，其余只有语义。 */
        private static String describe(InferService.Column column) {
            String head = column.at() == null
                    ? column.name()
                    : column.name() + "  at=" + column.at() + " len=" + column.len()
                            + " align=" + column.align() + " pad='" + column.pad() + "'";
            return head + "  → " + column.semantic()
                    + "（置信度 " + String.format("%.2f", column.confidence())
                    + "，建议生成器 " + column.generator() + "）";
        }

        /**
         * 按环境变量名取密码；**变量没设置时立刻报错**。
         *
         * <p>实测：变量名拼错/没 export 时，{@code System.getenv} 静默返回 null，
         * 于是带着空密码去连库，最终报 "Wrong user name or password"——
         * 与「密码确实写错」的报错**一字不差**。用户会去查数据库密码，
         * 而真正的问题在环境变量上，白绕一圈。这跟 replay 那条是同一类错：
         * 别把病因说成另一个地方。
         */
        private static String requireEnvPassword(String envName) {
            if (envName == null) {
                return null;
            }
            String value = System.getenv(envName);
            if (value == null) {
                throw new IllegalArgumentException("环境变量 " + envName
                        + " 未设置（--passwordEnv 要的是变量名，不是密码本身）");
            }
            return value;
        }

        /**
         * 把草稿写盘。
         *
         * <p>stdout 那句提示是一次性的，用户过几天回来 run 的是这个文件。
         * 不含歧义的话，一份"按定长反推"的草稿看上去完全合理，
         * 照着 run 出来的产物与原始分隔样例格式完全不同（实测过）——
         * 所以歧义注由 {@link InferService} 在**拼 draft 时**就写进去，
         * 本方法只管落盘，不再操心顺序（早先的歧义字段就是顺序踩坑，见服务注释）。
         */
        private void writeIfRequested(String draft) {
            if (out == null) {
                return;
            }
            try {
                Files.writeString(out, draft, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException("无法写入草稿：" + out, e);
            }
            System.out.println("草稿已写入：" + out);
        }
    }
    /** 分隔符的可读形式：制表符显示成转义写法，否则控制台上看不出是 tab。 */
    static String printable(char delimiter) {
        return delimiter == '\t' ? "\\t" : String.valueOf(delimiter);
    }

    /** {@code hermitix-seed diff <样例> <脚本>} —— 预演 vs 样例的形态比对；不符返回码 1。 */
    @Command(name = "diff", description = "把预演输出与样例逐列比对形态（值可不同，形态须一致）")
    static final class DiffCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "样例", description = "样例文件（定长或分隔 CSV/TSV）")
        Path sample;

        @Parameters(index = "1", paramLabel = "脚本", description = "造数脚本")
        Path script;

        @Option(names = {"-e", "--entity"}, paramLabel = "实体", description = "实体名（默认第一个有匹配输出的实体）")
        String entityName;

        @Option(names = {"-n", "--rows"}, paramLabel = "行数", description = "比对行数（默认 20）")
        int rowCount = 20;

        @Option(names = "--seed", description = "随机种子（默认 1）")
        long seed = 1L;

        @Option(names = "--type", paramLabel = "类型",
                description = "样例类型：auto（默认）/ fixed / delimited / excel / json")
        String sampleType = "auto";

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Override
        public Integer call() {
            requirePositiveRows(rowCount);
            WorkspaceConfig config = WorkspaceConfig.load(workspace);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            RunOptions options = new RunOptions(Map.of(), seed, Path.of("."), null, LocalDateTime.now(),
                    script.toString(), null, config.defaultEncoding());

            SampleKind kind = decideSampleKind();
            return switch (kind) {
                case DELIMITED -> diffDelimited(def, options);
                case EXCEL, JSON -> diffTable(kind, def, options);
                case FIXED -> diffFixed(def, options);
            };
        }

        /** 样例类型：决定走哪条比对路径。 */
        private enum SampleKind {
            FIXED, DELIMITED, EXCEL, JSON
        }

        /**
         * 判别样例是分隔文件还是定长（docs/26 §14 选项 A）。
         *
         * <p>判据复用 {@code DelimitedInferrer}：能解释成**各行列数一致**就是分隔文件。
         * 与 infer auto 的做法一致（先试更具体的那种）；分不出来时按定长走
         * （定长是本工具的老路，且 §14.2 已说明等宽样例在两个方向都合法）。
         */
        private SampleKind decideSampleKind() {
            String type = sampleType == null ? "auto" : sampleType.trim().toLowerCase(java.util.Locale.ROOT);
            switch (type) {
                case "delimited", "分隔" -> {
                    return SampleKind.DELIMITED;
                }
                case "fixed", "定长" -> {
                    return SampleKind.FIXED;
                }
                case "excel", "表格" -> {
                    return SampleKind.EXCEL;
                }
                case "json" -> {
                    return SampleKind.JSON;
                }
                default -> {
                    // 落到 auto
                }
            }
            if (!type.equals("auto")) {
                throw new IllegalArgumentException(
                        "--type 只能是 auto/fixed/delimited/excel/json，当前：" + sampleType);
            }
            // 表格型按**扩展名**判（.xlsx/.xls、.json），其余先试分隔再按定长走
            String name = sample.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
                return SampleKind.EXCEL;
            }
            if (name.endsWith(".json")) {
                return SampleKind.JSON;
            }
            try {
                DelimitedInferrer.infer(sample);
                return SampleKind.DELIMITED;
            } catch (RuntimeException e) {
                return SampleKind.FIXED;
            }
        }

        /** 表格型样例（Excel / JSON）：按列比形态（docs/26 §14.5）。 */
        private int diffTable(SampleKind kind, ScriptDef def, RunOptions options) {
            List<List<String>> rows;
            boolean hasHeader;
            if (kind == SampleKind.EXCEL) {
                ExcelInferrer.SheetData sheet = ExcelInferrer.sheet(sample);
                rows = sheet.rows();
                hasHeader = sheet.hasHeader();
            } else {
                JsonInferrer.Table table = JsonInferrer.read(sample);
                rows = table.rows();
                hasHeader = false;
            }
            EntityDef entity = pickTableEntity(def, entityName);
            OutputDef output = pickTableOutput(entity, kind);
            TableDiffService.Report report = new TableDiffService(registries(workspace).generators())
                    .diff(rows, hasHeader, def, entity, output, rowCount, options);

            System.out.println("样例类型：" + (kind == SampleKind.EXCEL ? "Excel" : "JSON")
                    + "（" + report.columns() + " 列，"
                    + (report.sampleHasHeader() ? "含表头" : "无表头") + "）");
            printLines(report.lines().stream()
                    .map(l -> new DiffService.LineReport(l.lineNo(), l.ok(), l.problems()))
                    .toList());
            System.out.println((report.ok() ? "比对通过" : "比对不通过")
                    + "：共比对 " + report.compared() + " 行");
            for (String note : report.notes()) {
                System.out.println("注：" + note);
            }
            return report.ok() ? 0 : 1;
        }

        /** 表格型输出端（能按列比的那些）。 */
        private static final java.util.Set<String> TABLE_SINKS =
                java.util.Set.of("csv", "excel", "json");

        private static EntityDef pickTableEntity(ScriptDef def, String name) {
            if (name != null) {
                return def.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
            }
            return def.entities().stream()
                    .filter(e -> e.outputs().stream().anyMatch(o -> TABLE_SINKS.contains(o.sink())))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "脚本中没有表格类输出（csv/excel/json）的实体（可用 -e 指定实体）"));
        }

        /** 选输出端：优先与样例同类型的，其次 csv，再次另一种表格型。 */
        private static OutputDef pickTableOutput(EntityDef entity, SampleKind kind) {
            List<String> preference = kind == SampleKind.EXCEL
                    ? List.of("excel", "csv", "json")
                    : List.of("json", "csv", "excel");
            for (String sink : preference) {
                for (OutputDef output : entity.outputs()) {
                    if (sink.equals(output.sink())) {
                        return output;
                    }
                }
            }
            throw new IllegalArgumentException("实体 " + entity.name()
                    + " 没有表格类输出（csv/excel/json），无法与表格样例比对");
        }

        /** 分隔路径：按列比形态（CSV/TSV）。 */
        private int diffDelimited(ScriptDef def, RunOptions options) {
            EntityDef entity = pickEntity(def, entityName, "csv");
            OutputDef output = entity.outputs().stream()
                    .filter(o -> "csv".equals(o.sink()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "实体 " + entity.name() + " 没有 csv 输出，无法比对"));
            DelimitedDiffService.Report report = new DelimitedDiffService(registries(workspace).generators())
                    .diff(sample, def, entity, output, rowCount, options);

            System.out.println("样例类型：分隔文件（分隔符 " + describe(report.delimiter())
                    + (report.hasHeader() ? "，含表头" : "，无表头") + "）");
            printLines(report.lines().stream()
                    .map(l -> new DiffService.LineReport(l.lineNo(), l.ok(), l.problems()))
                    .toList());
            System.out.println((report.ok() ? "比对通过" : "比对不通过")
                    + "：共比对 " + report.compared() + " 行");
            for (String note : report.notes()) {
                System.out.println("注：" + note);
            }
            return report.ok() ? 0 : 1;
        }

        /** 定长路径：按字节偏移比形态（老路）。 */
        private int diffFixed(ScriptDef def, RunOptions options) {
            EntityDef entity = pickEntity(def, entityName, "fixed-file");
            OutputDef output = entity.outputs().stream()
                    .filter(o -> "fixed-file".equals(o.sink()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "实体 " + entity.name() + " 没有定长输出，无法比对"));
            DiffService.Report report = new DiffService(registries(workspace).generators())
                    .diff(sample, def, entity, output, rowCount, options);
            printLines(report.lines());
            System.out.println((report.ok() ? "比对通过" : "比对不通过")
                    + "：共比对 " + report.compared() + " 行");
            return report.ok() ? 0 : 1;
        }

        private static void printLines(List<DiffService.LineReport> lines) {
            for (DiffService.LineReport line : lines) {
                if (line.ok()) {
                    System.out.println("  #" + line.lineNo() + " ✓");
                } else {
                    System.out.println("  #" + line.lineNo() + " ✗ " + String.join("；", line.problems()));
                }
            }
        }

        private static String describe(char delimiter) {
            return delimiter == '\t' ? "\\t" : String.valueOf(delimiter);
        }

        private static EntityDef pickEntity(ScriptDef def, String name, String sink) {
            if (name != null) {
                return def.entities().stream().filter(e -> e.name().equals(name)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + name));
            }
            return def.entities().stream()
                    .filter(e -> e.outputs().stream().anyMatch(o -> sink.equals(o.sink())))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "脚本中没有 " + sink + " 输出的实体（可用 -e 指定实体）"));
        }

    }

    /** {@code hermitix-seed plugin <list|new>} */
    @Command(name = "plugin", description = "插件管理",
            subcommands = {Main.PluginListCommand.class, Main.PluginNewCommand.class})
    static final class PluginCommand implements Callable<Integer> {

        @Override
        public Integer call() {
            CommandLine.usage(this, System.out);
            return 0;
        }
    }

    /** {@code hermitix-seed plugin list [-w 工作区]} */
    @Command(name = "list", description = "列出插件目录中可加载的插件")
    static final class PluginListCommand implements Callable<Integer> {

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Override
        public Integer call() {
            System.out.println("插件目录：");
            for (Path dir : Registries.pluginDirs(workspace)) {
                System.out.println("  " + dir + (Files.isDirectory(dir) ? "（存在）" : "（无）"));
            }
            // 与 run/preview/check 走同一套策略：否则这里显示「可用」、实际运行时却因
            // 白名单被跳过，诊断信息与真实行为对不上（已实测复现）。
            // 内置插件也一并列出，用户看到的才是完整清单。
            PluginPolicy policy = WorkspaceConfig.load(workspace).pluginPolicy();
            GeneratorRegistry generators = new GeneratorRegistry();
            SinkRegistry sinks = new SinkRegistry();
            PluginLoader loader = new PluginLoader();
            PluginLoader.Report builtin = loader.loadBuiltin(generators, sinks);
            PluginLoader.Report report = loader.load(
                    Registries.pluginDirs(workspace), generators, sinks, policy);

            boolean nothing = builtin.loaded().isEmpty()
                    && report.loaded().isEmpty() && report.skipped().isEmpty();
            if (nothing) {
                System.out.println("未发现插件。");
                return 0;
            }
            for (PluginLoader.Loaded plugin : builtin.loaded()) {
                System.out.println("[内置] " + plugin.name() + " " + plugin.version()
                        + "  注册 " + plugin.registered() + " 项");
            }
            for (PluginLoader.Loaded plugin : report.loaded()) {
                System.out.println("[可用] " + plugin.name() + " " + plugin.version()
                        + "  id=" + plugin.id() + "  api=" + plugin.api()
                        + "  注册 " + plugin.registered() + " 项"
                        + "  来源 sha256:" + plugin.sha256().substring(0, 12) + "…");
            }
            for (String skipped : report.skipped()) {
                System.out.println("[跳过] " + skipped);
            }
            for (String skipped : builtin.skipped()) {
                System.out.println("[跳过] " + skipped);
            }
            return 0;
        }
    }

    /** {@code hermitix-seed plugin new <目录> [--id] [--name] [--type]} */
    @Command(name = "new", description = "生成插件工程骨架")
    static final class PluginNewCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "目录", description = "生成到该目录")
        Path dir;

        @Option(names = "--id", paramLabel = "标识", description = "插件 id（默认取目录名）")
        String id;

        @Option(names = "--name", paramLabel = "名称", description = "插件名称")
        String name;

        @Option(names = "--type", paramLabel = "类型", description = "generator（默认）/ sink")
        String type = "generator";

        @Override
        public Integer call() {
            String pluginId = id != null ? id : "com.example." + dir.getFileName();
            String pluginName = name != null ? name : dir.getFileName().toString();
            PluginScaffold.Result result = PluginScaffold.create(dir, pluginId, pluginName, type);
            System.out.println("已生成插件骨架：" + result.dir());
            for (Path file : result.files()) {
                System.out.println("  - " + dir.relativize(file));
            }
            System.out.println("入口类：" + result.entrypoint());
            return 0;
        }
    }

    /** {@code hermitix-seed serve [-w 工作区] [-p 端口]} —— 启动 Web 端（见 docs/18）。 */
    @Command(name = "serve", description = "启动 Web 服务（Netty HttpServerCodec + 轻量路由，不使用 Spring Boot）")
    static final class ServeCommand implements Callable<Integer> {

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Option(names = {"-p", "--port"}, paramLabel = "端口", description = "监听端口（默认 8080）")
        int port = 8080;

        @Override
        public Integer call() throws Exception {
            WebServer server = new WebServer(workspace, port);
            server.start();
            System.out.println("hermitix-seed Web 已启动：http://localhost:" + server.port());
            System.out.println("工作区：" + server.workspace());
            System.out.println("端点：/api/health /api/scripts /api/preview /api/runs /api/artifacts");
            System.out.println("按 Ctrl+C 停止");
            Thread.currentThread().join();
            return 0;
        }
    }

    /** {@code hermitix-seed pack [-w 工作区] [-o 包.zip]} —— 把工作区打成交付包（见 docs/05 §6）。 */
    @Command(name = "pack", description = "把工作区打包成交付 zip（含完整性清单）")
    static final class PackCommand implements Callable<Integer> {

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Option(names = {"-o", "--out"}, paramLabel = "文件", description = "输出 zip（默认 hermitix-seed-pack.zip）")
        Path out = Path.of("hermitix-seed-pack.zip");

        @Override
        public Integer call() {
            PackService.Result result = PackService.pack(workspace, out);
            System.out.println("已打包：" + result.archive());
            System.out.println("条目数：" + result.entries() + "（另附 pack-manifest.json）");
            System.out.println("包校验和 sha256：" + result.sha256());
            return 0;
        }
    }

    /** {@code hermitix-seed unpack <包.zip> [-o 目录]} —— 解包并按清单校验；不通过返回码 1。 */
    @Command(name = "unpack", description = "解包并按清单校验完整性（含 zip-slip 防护）")
    static final class UnpackCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "包", description = "hermitix-seed pack 产出的 zip")
        Path archive;

        @Option(names = {"-o", "--out"}, paramLabel = "目录", description = "解包目录（默认取包名去后缀）")
        Path out;

        @Override
        public Integer call() {
            Path target = out != null ? out : Path.of(stripExtension(archive.getFileName().toString()));
            PackService.UnpackReport report = PackService.unpack(archive, target);
            System.out.println("解包到：" + report.dir());
            System.out.println("解出文件：" + report.extracted() + " 个");
            // 包自身校验和：与 pack 当时报的值核对。包内清单可被一起伪造，
            // 逐条校验拦不住那种，只有这条带外信道拦得住。
            System.out.println("包校验和 sha256：" + report.archiveSha256()
                    + "（请与 pack 当时报的值核对）");
            for (String problem : report.problems()) {
                System.out.println("  [问题] " + problem);
            }
            System.out.println(report.ok() ? "校验通过" : "校验不通过");
            return report.ok() ? 0 : 1;
        }

        /**
         * 由归档文件名推出默认解包目录名。
         *
         * <p>名字是 {@code .zip} 时点在第 0 位——那是**隐藏文件**的点，不是扩展名分隔符。
         * 原样返回会解出 {@code .zip} 这个**隐藏目录**，用户 ls 看不见，
         * 之后打包还可能被当成垃圾扫进去。所以这种名字退到一个显式后缀。
         * 同理 {@code p.zip.}（点落在末位）也退，否则目录名以点结尾、同样难看清。
         */
        private static String stripExtension(String name) {
            int dot = name.lastIndexOf('.');
            boolean hiddenOrTrailingDot = dot <= 0 || dot == name.length() - 1;
            if (hiddenOrTrailingDot) {
                return name + "-unpacked";
            }
            return name.substring(0, dot);
        }
    }

    /** {@code hermitix-seed exec-node [-p 端口]} —— 以执行节点身份启动（见 docs/30 §6）。 */
    @Command(name = "exec-node", description = "启动执行节点（只接收并执行任务，不读文件/不列目录）")
    static final class ExecNodeCommand implements Callable<Integer> {

        @Option(names = {"-p", "--port"}, paramLabel = "端口", description = "监听端口（默认 18081）")
        int port = 18081;

        @Override
        public Integer call() throws Exception {
            com.bb_docs.hermitix.seed.service.exec.ExecNodeServer node =
                    new com.bb_docs.hermitix.seed.service.exec.ExecNodeServer(port);
            node.start();
            System.out.println("hermitix-seed 执行节点已启动：http://localhost:" + node.port());
            System.out.println("端点：POST /api/exec");
            System.out.println("控制节点用法：hermitix-seed run <脚本> --executor node:http://localhost:"
                    + node.port());
            System.out.println("按 Ctrl+C 停止");
            Thread.currentThread().join();
            return 0;
        }
    }

    /** {@code hermitix-seed node list [-w 工作区]} —— 列出配置的执行节点及其健康状态。 */
    @Command(name = "node", description = "执行节点管理",
            subcommands = {Main.NodeListCommand.class})
    static final class NodeCommand implements Callable<Integer> {

        @Override
        public Integer call() {
            CommandLine.usage(this, System.out);
            return 0;
        }
    }

    @Command(name = "list", description = "列出 hermitix-seed.yaml 里 nodes: 声明的执行节点")
    static final class NodeListCommand implements Callable<Integer> {

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录", description = "工作区目录（默认当前目录）")
        Path workspace = Path.of(".");

        @Override
        public Integer call() {
            com.bb_docs.hermitix.seed.service.exec.NodeRegistry registry =
                    WorkspaceConfig.load(workspace).nodes();
            if (registry.isEmpty()) {
                System.out.println("未配置执行节点（hermitix-seed.yaml 的 nodes: 段为空）。");
                System.out.println("本次运行默认用 local（进程内）执行；要分布执行请先配置 nodes:。");
                return 0;
            }
            for (com.bb_docs.hermitix.seed.service.exec.NodeRegistry.Node node : registry.all()) {
                System.out.println((registry.healthy(node.id()) ? "[可用] " : "[已摘除] ")
                        + node.id() + "  " + node.url()
                        + "  容量=" + node.capacity()
                        + (registry.strikes(node.id()) > 0
                                ? "  连续失败=" + registry.strikes(node.id()) : ""));
            }
            return 0;
        }
    }

    /** {@code hermitix-seed param get|set} —— 字段参数的读写（人工微调的脚本化用法）。 */
    @Command(name = "param", description = "读写字段参数（人工微调的脚本化用法）",
            subcommands = {Main.ParamGetCommand.class, Main.ParamSetCommand.class})
    static final class ParamCommand implements Callable<Integer> {

        @Override
        public Integer call() {
            CommandLine.usage(this, System.out);
            return 0;
        }
    }

    /** {@code hermitix-seed param get <脚本> <实体> <字段>} */
    @Command(name = "get", description = "查看字段参数")
    static final class ParamGetCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "脚本") Path script;
        @Parameters(index = "1", paramLabel = "实体") String entity;
        @Parameters(index = "2", paramLabel = "字段") String field;

        @Override
        public Integer call() {
            Map<String, Object> params = ParamService.read(script, entity, field);
            System.out.println("实体 " + entity + " · 字段 " + field);
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                System.out.println("  " + entry.getKey() + " = " + entry.getValue());
            }
            return 0;
        }
    }

    /** {@code hermitix-seed param set <脚本> <实体> <字段> <键> <值>} */
    @Command(name = "set", description = "设置字段参数（定向文本替换，不重排脚本）")
    static final class ParamSetCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "脚本") Path script;
        @Parameters(index = "1", paramLabel = "实体") String entity;
        @Parameters(index = "2", paramLabel = "字段") String field;
        @Parameters(index = "3", paramLabel = "键") String key;
        @Parameters(index = "4", paramLabel = "值") String value;

        @Override
        public Integer call() {
            // 传真内置生成器注册表：拦住「这个生成器根本不读这个参数」的写入。
            // 不拦的话 param set 会把它照写进脚本，而 check 不红、run 不报，
            // 它就那么安静地躺在脚本里永不生效（CLAUDE.md 坑 11 的反方向）。
            ParamService.write(script, entity, field, key, ParamService.parseText(value),
                    registries(Path.of(".")).generators());
            System.out.println("已更新：" + script);
            System.out.println("  " + key + " = " + ParamService.read(script, entity, field).get(key));
            return 0;
        }
    }

    /**
     * 桌面端已迁到 {@code desktop/}（Rust + GTK4，C/S 客户端）——JavaFX 的
     * {@code gui} 子命令随之移除（docs/26 §40）。起桌面端：
     * {@code cd desktop && cargo run}；它连的是引擎的 {@code hermitix-seed serve}。
     */

    /** {@code hermitix-seed verify <批次目录>} —— 重算校验和并比对清单；不一致返回码 1。 */
    @Command(name = "verify",
            description = "核验批次产物：逐文件比校验和，并查出清单没记的那个（含子目录）")
    static final class VerifyCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "批次目录", description = "批次目录（含 manifest.json）")
        Path batchDir;

        @Override
        public Integer call() {
            Verifier.Report report = Verifier.verify(batchDir);
            for (Verifier.FileResult result : report.results()) {
                System.out.println((result.ok() ? "  [通过]   " : "  [不通过] ") + result.name()
                        + " —— " + result.detail());
            }
            System.out.println(report.ok()
                    ? "核验通过：" + report.results().size() + " 个文件"
                    : "核验不通过");
            return report.ok() ? 0 : 1;
        }
    }

    /** {@code hermitix-seed replay <批次目录> [-o 输出根]} —— 用清单的脚本/参数/种子重跑并比对。 */
    @Command(name = "replay", description = "按清单复现（脚本 + 参数 + 种子）并逐文件比校验和")
    static final class ReplayCommand implements Callable<Integer> {

        @Parameters(index = "0", paramLabel = "批次目录", description = "批次目录（含 manifest.json）")
        Path batchDir;

        @Option(names = {"-o", "--out"}, paramLabel = "目录", description = "复现输出根目录（默认 ./output）")
        Path outputRoot = Path.of("output");

        @Option(names = {"-w", "--workspace"}, paramLabel = "目录",
                description = "工作区目录（清单脚本必须在其内；插件也从这里加载；默认当前目录）")
        Path workspace;

        @Override
        public Integer call() {
            // 插件必须按同一个边界加载：否则凡是用了第三方输出端的批次，
            // 复现时只会得到「未注册的输出端类型：xxx」——批次根本复现不出来
            // （实测：生成器/sink 插件全链跑通，verify 通过，replay 却必然失败）。
            Path root = workspace == null ? Path.of(".") : workspace;
            Registries registries = Registries.withPlugins(Registries.pluginDirs(root),
                    WorkspaceConfig.load(root).pluginPolicy(), new Registries.PluginLog() {
                        @Override
                        public void loaded(String description) {
                            System.out.println("已加载插件：" + description);
                        }

                        @Override
                        public void skipped(String reason) {
                            System.err.println("插件已跳过：" + reason);
                        }
                    });
            Replayer.Report report = new Replayer(registries.generators(), registries.sinks())
                    .replay(batchDir, outputRoot, workspace);
            for (String note : report.notes()) {
                System.out.println("  " + note);
            }
            System.out.println("复现输出：" + report.outputDir());
            System.out.println(report.ok() ? "复现一致" : "复现不一致");
            return report.ok() ? 0 : 1;
        }
    }
}
