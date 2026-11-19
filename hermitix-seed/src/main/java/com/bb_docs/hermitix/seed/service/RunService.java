package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.kernel.NamingTemplate;
import com.bb_docs.hermitix.seed.kernel.NamingVars;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.PostProcessor;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.service.exec.Executor;
import com.bb_docs.hermitix.seed.service.exec.LocalExecutor;
import com.bb_docs.hermitix.seed.service.exec.NodeRegistry;
import com.bb_docs.hermitix.seed.service.exec.Task;
import com.bb_docs.hermitix.seed.service.exec.TaskResult;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 运行服务（三端共用，见 docs/07 §1）：把脚本声明跑成产物。
 *
 * <p>每次运行落到独立批次目录并写运行清单（见 docs/05 §4/§6）。同一实体只生成一趟，
 * 同时写往它的所有输出端（见 docs/04 §8）；无输出端的实体不主动生成，其行在被引用时惰性生成。
 *
 * <p>支持按行数分卷（{@code split: [maxRows: N]}）与**每行一文件**（命名含 {@code {值:字段}}，
 * 见 docs/05 §2/§3）。
 */
public final class RunService {

    private final GeneratorRegistry generators;
    private final SinkRegistry sinks;
    private final Executor executor;
    private final NodeRegistry nodes;

    /** 默认用进程内执行器：行为与改造前完全一致（见 docs/30 §2）。 */
    public RunService(GeneratorRegistry generators, SinkRegistry sinks) {
        this(generators, sinks, new LocalExecutor(generators, sinks));
    }

    /**
     * 指定执行器：本地 / 远程节点之别只在这一处体现（见 docs/30 §1）。
     *
     * <p>控制节点仍负责批次目录、路径模板、分卷编号与清单——派发逻辑与执行位置解耦。
     */
    public RunService(GeneratorRegistry generators, SinkRegistry sinks, Executor executor) {
        this(generators, sinks, executor, null);
    }

    /**
     * 带节点表的构造（见 docs/30 §7）：派发时按节点健康状态记账。
     *
     * <p>{@code nodes} 为 null 时行为与单执行器完全一致（本地与单节点都走这条）。
     */
    public RunService(GeneratorRegistry generators, SinkRegistry sinks, Executor executor,
                      NodeRegistry nodes) {
        this.generators = generators;
        this.sinks = sinks;
        this.executor = executor;
        this.nodes = nodes;
    }

    public RunResult run(ScriptDef script, RunOptions output0) {
        // outputRoot 一律取绝对路径：CLI 传的是工作区相对路径，而 post 链的
        // relativize（Checksum/Zip/Manifest）要求两端同形态——混用会抛
        // 「'other' is different type of Path」（2026-11-13 post-processing 示例实踩）。
        RunOptions options = output0.outputRoot() == null ? output0
                : new RunOptions(output0.params(), output0.seed(),
                        output0.outputRoot().toAbsolutePath().normalize(),
                        output0.batchPattern(), output0.now(), output0.scriptPath(),
                        output0.shardCount(), output0.dictCharset(),
                        output0.fromIndex(), output0.toIndex());
        Batch batch = Batch.create(options.outputRoot(), options.batchPattern(), options.now(),
                script.name(), options.params());
        Manifest manifest = new Manifest();
        // 本地读不到产物时向远端拉（见 docs/30 §8）：单机执行的 LocalExecutor
        // 拉不到东西，fetcher 返回 null，行为与不配 fetcher 完全一致。
        if (executor instanceof com.bb_docs.hermitix.seed.service.exec.HttpExecutor http) {
            // 本地没有就流式拉回并落盘，再由 Manifest 照常算哈希与大小。
            // 走落盘而非 fetch()（整块进堆）：测试数据动辄 GB 级，
            // 那会让控制节点在「只为算个 sha256」时先 OOM。
            // 拉回并落盘后，Manifest 会自己发现「文件现在在了」，
            // 于是走 Files 分支算 sha256 与 size——不必把字节再读进堆。
            manifest.fetcher(path -> {
                try {
                    return http.fetchTo(path.toString(), path) < 0 ? null
                            : java.nio.file.Files.readAllBytes(path);
                } catch (java.io.IOException e) {
                    return null;
                }
            });
        }
        List<Path> produced = new ArrayList<>();
        try {
            for (EntityDef entity : script.entities()) {
                for (OutputDef output : entity.outputs()) {
                    runOutput(entity, script, batch, options, output, produced, manifest);
                }
            }
        } catch (RuntimeException failure) {
            // 失败不清洗半成品是既定选择（沿用此前的清理语义），那就至少要留一份
            // 「哪几卷成功了、为什么停」的残单——否则使用者面对一个有文件却没有
            // manifest 的目录，既看不出进度，verify 也无从跑（见 docs/30 §10）。
            try {
                manifest.writePartial(batch.dir(), batch.runId(), batch.name(), options.now(),
                        options.params(), options.scriptPath(), options.seed(),
                        failure.getMessage());
            } catch (RuntimeException ignored) {
                // 写残单失败不能覆盖真正的失败原因——那才是使用者要看的
            }
            // 把批次目录挂到异常上：CLI 的 --verbose 要报"这次跑到哪儿停的"，
            // 它不可能自己推名字（那会与 Batch.create 的命名规则漂移），
            // 更不能去扫产出根——扫到的是**别的运行**留下的目录，报出来是误导。
            enrich(failure, batch.dir());
            throw failure;
        }
        Path manifestFile = batch.dir().resolve("manifest.json");
        manifest.write(manifestFile, batch.runId(), batch.name(), options.now(), options.params(),
                options.scriptPath(), options.seed(), options.fromIndex(), options.toIndex());
        return new RunResult(batch.dir(), batch.runId(), produced, manifestFile);
    }

    /**
     * 把批次目录挂到失败异常上（供 CLI 的 {@code --verbose} 读取）。
     *
     * <p>放在 {@code RunResult} 之外是因为失败时**没有** {@code RunResult} 可返回，
     * 而调用方又确实需要这个路径——挂在异常上不用改方法签名，
     * 也不会让"失败"看起来像"成功返回了一个空结果」。
     */
    private static void enrich(RuntimeException failure, Path batchDir) {
        BATCH_DIRS.put(failure, batchDir);
    }

    /** 取失败异常上挂的批次目录；不是本类抛的就返回 {@code null}。 */
    public static Path batchDirOf(RuntimeException failure) {
        return BATCH_DIRS.get(failure);
    }

    /**
     * 失败异常 → 批次目录。用 {@code IdentityHashMap} 而非 {@code HashMap}：
     * 异常的 equals/hashCode 没用且不可控；且只在失败路径上写一次、读完即弃，
     * 不构成长期持有（运行成功时这张表是空的）。
     */
    private static final java.util.Map<RuntimeException, Path> BATCH_DIRS =
            new java.util.IdentityHashMap<>();

    /**
     * 字典文件等相对路径的解析基准：**脚本所在目录**。
     *
     * <p>不用进程当前目录——那会让同一条命令换个启动位置就失败（见 {@code DictLoader}）。
     * 脚本没记路径时退回当前目录。
     */
    private static Path workspaceOf(RunOptions options) {
        if (options.scriptPath() == null || options.scriptPath().isBlank()) {
            // 没有脚本路径时退回当前目录——但必须是**绝对**的：
            // 这个值会原样进 Task.dictBase 并可能过网，相对路径在执行节点上
            // 会被解析成"那台机器的 CWD"，与控制节点的预期毫无关系。
            return Path.of(".").toAbsolutePath().normalize();
        }
        Path parent = Path.of(options.scriptPath()).toAbsolutePath().getParent();
        return parent == null ? Path.of(".").toAbsolutePath().normalize() : parent;
    }

    /**
     * 模板类输出的**运行期预渲染**（docs/32 MDU-7）：把 header/rows/footer 里的
     * 运行期占位符（param/date/seq/batch…）在控制节点用冻结时刻渲染掉——
     * 执行端的 SinkContext 只带 options，不带运行上下文；预渲染让模板端只处理
     * 行级（{值:}）与汇总（{汇总:}），且跨节点/同种子复现都不破。
     * 非 template 键原样返回同一实例，零开销。
     */
    private static OutputDef preRenderTemplates(OutputDef output, Batch batch, ScriptDef script,
                                                RunOptions options, String entity, long seq) {
        Map<String, Object> opts = output.options();
        Map<String, Object> copy = null;
        for (String key : List.of("header", "rows", "footer")) {
            if (opts.get(key) instanceof String template) {
                if (copy == null) {
                    copy = new java.util.LinkedHashMap<>(opts);
                }
                copy.put(key, com.bb_docs.hermitix.seed.kernel.PlaceholderTemplate.renderRunScoped(
                        template, new com.bb_docs.hermitix.seed.kernel.NamingVars(
                                script.name(), entity, batch.runId(), batch.name(),
                                options.now(), seq, options.params(), Map.of())));
            }
        }
        return copy == null ? output
                : new OutputDef(output.name(), output.sink(), output.path(), copy);
    }

    /**
     * 普通输出：按分卷切成若干 {@link Task} 交给执行器（见 docs/30 §1）。
     *
     * <p>路径模板、分卷编号、清单登记仍由**控制节点**算——派发位置可换，这些不变。
     * 顺序仍按 {@code file} 升序派发，故 manifest 中文件顺序与改造前一致。
     */
    private void runOutput(EntityDef entity, ScriptDef script, Batch batch,
                           RunOptions options, OutputDef output, List<Path> produced,
                           Manifest manifest) {
        String rawPattern = output.path() == null ? entity.name() + ".out" : output.path();
        if (rawPattern.contains("{值")) {
            runPerRow(entity, script, batch, options, output, rawPattern, produced, manifest);
            return;
        }
        List<Path> own = new ArrayList<>();

        requireLocalExecutable(entity, output, executor);
        long maxRows = maxRowsOf(output);
        // 行号区间 [from, to)：宽度即条数；行的值只由绝对行号派生，
        // 所以切片重跑与全量跑的对应行**逐字节一致**（RangeReproducibilityTest）。
        long from = options.fromIndex();
        long to = options.toIndex() == null ? entity.rows() : options.toIndex();
        requireValidRange(entity, from, to);
        long rows = to - from;
        int fileCount = maxRows > 0 ? (int) ((rows + maxRows - 1) / maxRows) : 1;
        if (fileCount <= 0) {
            fileCount = 1;
        }
        String pattern = patternOf(entity, rawPattern, fileCount > 1);

        for (int file = 0; file < fileCount; file++) {
            Path target = resolveTarget(batch, script, entity, pattern, options, file + 1, Map.of());
            long start = from + (maxRows > 0 ? (long) file * maxRows : 0);
            long end = maxRows > 0 ? Math.min(to, start + maxRows) : to;
            // 模板类输出：运行期占位符（param/date/seq/batch…）在控制节点预渲染，
            // 每卷用自己的卷号；{值:}/{汇总:} 原样透传给执行端按行/收尾渲染
            OutputDef effective = preRenderTemplates(output, batch, script, options,
                    entity.name(), file + 1);
            Task task = new Task(script, entity.name(), start, end, options.seed(), options.params(),
                    effective, target, options.shardCount(), workspaceOf(options),
                    options.dictCharset().name(), null);
            TaskResult result = dispatch(task);
            recordOutcome(task, result);
            if (!result.ok()) {
                throw new IllegalStateException("执行任务失败（" + entity.name() + " → "
                        + target.getFileName() + "）：" + result.problems());
            }
            // 只有真的落了盘才入清单——jdbc 等输出端的 target 上什么都没有
            if (result.artifact() != null) {
                collectArtifacts(Path.of(result.artifact()), own, manifest,
                        result.sha256());
            }
        }
        postProcess(output, batch.dir(), own, produced, manifest);
    }

    /**
     * 校验行号区间：{@code [from, to)} 必须落在实体行数内。
     * 越界的行号会破坏「行号 → 值」的纯函数前提（关联池按行号取值，
     * 超出行数直接失败），且静默越界产出的「索引 120 行」会让人误以为
'     * 数据集真有 120 行——错误必须在入口说清。
     */
    private static void requireValidRange(EntityDef entity, long from, long to) {
        if (from < 0 || to <= from) {
            throw new IllegalArgumentException("行号区间非法：[" + from + ", " + to
                    + ")（要求 0 ≤ from < to）");
        }
        if (to > entity.rows()) {
            throw new IllegalArgumentException("行号区间 [" + from + ", " + to
                    + ") 超出实体 " + entity.name() + " 的行数（" + entity.rows()
                    + "）——要生成更大的索引，请先把脚本的 rows 调大");
        }
    }

    /**
     * 每行一文件/一图（命名含 {@code {值:字段}}）：一行一个 {@link Task}。
     *
     * <p>行号区间为 {@code [i, i+1)}，即「只落这一行」。
     * 仍按行号升序派发，manifest 顺序与改造前一致。
     */
    private void runPerRow(EntityDef entity, ScriptDef script, Batch batch,
                           RunOptions options, OutputDef output, String pattern,
                           List<Path> produced, Manifest manifest) {
        requireLocalExecutable(entity, output, executor);
        List<Path> own = new ArrayList<>();
        long from = options.fromIndex();
        long to = options.toIndex() == null ? entity.rows() : options.toIndex();
        requireValidRange(entity, from, to);
        for (long i = from; i < to; i++) {
            // 命名依赖本行取值，故需先求值该行——但**不落盘**，只用来算路径。
            RowData probe = probeRow(entity, script, options, i);
            Path target = resolveTarget(batch, script, entity, pattern, options, i + 1,
                    rowValues(probe));
            OutputDef effective = preRenderTemplates(output, batch, script, options,
                    entity.name(), i + 1);
            Task task = new Task(script, entity.name(), i, i + 1, options.seed(), options.params(),
                    effective, target, options.shardCount(), workspaceOf(options),
                    options.dictCharset().name(), null);
            TaskResult result = dispatch(task);
            recordOutcome(task, result);
            if (!result.ok()) {
                throw new IllegalStateException("执行任务失败（" + entity.name() + " 第 " + i
                        + " 行 → " + target.getFileName() + "）：" + result.problems());
            }
            if (result.artifact() != null) {
                collectArtifacts(Path.of(result.artifact()), own, manifest,
                        result.sha256());
            }
        }
        postProcess(output, batch.dir(), own, produced, manifest);
    }

    /**
     * 登记输出端**实际产出**的文件（见 {@link Sink#artifacts()}）。
     * 数据库等不落文件的输出端返回空，因此不会往清单里写不存在的路径。
     */
    /** 登记产物：控制节点照 executor 实际写出的路径入清单（见 docs/05 §6）。 */
    /**
     * 派发一个任务（见 docs/30 §7/§9）：**有节点表就轮询分散到各节点**，
     * 否则用构造时那个单一执行器。
     *
     * <p>这是「多节点并行」的真正接线点。此前即使配了 {@code nodes:}，
     * 一运行也只往一个地址打——分散从未发生（见 docs/27 §10 的实测）。
     *
     * <p>轮询到的节点临时不可用（{@link NodeRegistry#next()} 返回 null，
     * 即全部被摘除）时退回单一执行器，不让整个运行因「所有节点同时宕了」而中断。
     */
    private TaskResult dispatch(Task task) {
        if (nodes == null || nodes.isEmpty()) {
            return executor.execute(task);
        }
        NodeRegistry.Node node = nodes.next();
        if (node == null) {
            return executor.execute(task);
        }
        // 记账要知道这个任务派给了谁：nodeId 就是这个用途
        Task withNode = task.withNodeId(node.id());
        return nodes.executorFor(node.id()).execute(withNode);
    }

    /**
     * 按任务成败给节点记账（见 docs/30 §7）：成功清零并加回，失败累计，
     * 连续 {@code FAIL_THRESHOLD} 次摘除。无节点表时（本地执行）什么都不做。
     *
     * <p>记账放在这里而不是 {@code Executor} 里：记账是**控制节点的策略**，
     * 执行器只该关心「跑完没有」。混在一起会让本地执行也被迫带一套计数。
     */
    private void recordOutcome(Task task, TaskResult result) {
        if (nodes == null) {
            return;
        }
        String nodeId = nodeOf(task);
        if (nodeId == null) {
            return;
        }
        if (result.ok()) {
            nodes.markSuccess(nodeId);
        } else {
            nodes.markFailure(nodeId);
        }
    }

    /** 这个任务派给了哪个节点；本地执行返回 null。 */
    private String nodeOf(Task task) {
        return task.nodeId();
    }

    /**
     * 登记产物。{@code reportedSha} 是执行节点自报的校验和——本地读不到该文件时
     * （执行节点在另一台机器）由它兜底，见 {@link Manifest#addRemote}。
     */
    private static void collectArtifacts(Path artifact, List<Path> produced, Manifest manifest,
                                        String reportedSha) {
        produced.add(artifact);
        if (reportedSha == null || reportedSha.isBlank()) {
            manifest.add(artifact);
        } else {
            manifest.addRemote(artifact, reportedSha);
        }
    }

    /**
     * **custom 逃生舱只能本地执行**（docs/32 MDU-11）：闭包不可序列化，
     * {@code TaskJson} 只过结构（params 里是可 YAML/JSON 表达的值）——
     * 派到执行节点要么序列化时炸出不可读的错，要么安静丢掉闭包让字段恒空。
     * 在控制节点派发前用人话拦住：executor 非 local 且含 custom 字段即报错。
     */
    private void requireLocalExecutable(EntityDef entity, OutputDef output, Executor executor) {
        boolean hasCustom = entity.fields().stream()
                .anyMatch(f -> "custom".equals(f.type()));
        if (!hasCustom) {
            return;
        }
        boolean local = executor instanceof com.bb_docs.hermitix.seed.service.exec.LocalExecutor;
        if (local) {
            return;
        }
        throw new IllegalArgumentException(
                "实体 " + entity.name() + "（输出 " + output.name() + "）含 custom 字段，"
                        + "但当前执行位置不是 local——逃生舱闭包跨节点派发会丢失或炸在序列化上；"
                        + "请改用 --executor local，或移除该字段的 generate 闭包");
    }

    /**
     * 输出后处理（docs/32 MDU-5）：本输出端全部产物写完后按 {@code post:} 声明链式执行。
     *
     * <p>顺序即声明顺序，前一个产生的文件进入后一个的处理范围；新增文件照常
     * 登记进运行清单（verify 会核验它们），并进 {@code produced}。失败即整运行失败——
     * 后处理产物与数据产物同口径，不搞「打包失败但数据算成功」。
     */
    private static void postProcess(OutputDef output, Path batchDir, List<Path> own,
                                    List<Path> produced, Manifest manifest) {
        if (!(output.options().get("post") instanceof List<?> posts) || posts.isEmpty()) {
            // 原产物无论如何都要进 produced：漏了它，RunResult.files 与 replay 的
            // 对账就会少文件（实测：配了 post 后 replay 报「复现得到 [订单.zip]」）
            produced.addAll(own);
            return;
        }
        List<Path> current = new ArrayList<>(own);
        for (Object item : posts) {
            if (!(item instanceof Map<?, ?> rawSpec)) {
                throw new IllegalArgumentException(
                        "post 项必须是 Map（如 [type: \"checksum\"]）：" + item);
            }
            Map<String, Object> spec = new HashMap<>();
            for (Map.Entry<?, ?> e : rawSpec.entrySet()) {
                spec.put(String.valueOf(e.getKey()), e.getValue());
            }
            String type = String.valueOf(spec.get("type"));
            PostProcessor processor = PostProcessors.byType(type);
            if (processor == null) {
                throw new IllegalArgumentException("未注册的输出后处理类型：" + type
                        + "（内置：" + PostProcessors.types() + "）");
            }
            current.addAll(processor.process(batchDir, List.copyOf(current), spec));
            // 本步可能**删除**输入（zip 打包后删原件、aes 加密后删明文）：
            // 不剔除的话，最终清单会列已不存在的文件，Manifest.shaOf 直接炸
            // （2026-11-13 实测：post-processing 示例链 shaOf 找不到被 zip 删的 sidecar）
            current.removeIf(p -> !Files.exists(p));
        }
        // 链尾统一登记**存活**产物（顺序 = 原产物在前、后处理产物按链序追加）。三条线：
        // ① own 里的原产物已由 collectArtifacts 进过 manifest，这里只补 produced
        //    （漏了它 RunResult.files 与 replay 对账就少文件——实测就是这么挂的）；
        // ② 本步被删除的输入（aes 删交付.zip）由 removeIf 挡在登记之外；
        // ③ 后处理新增产物两头都记。
        // 剔除链中被删除的**原产物**（它们在 collectArtifacts 时已入清单）：
        // 否则 verify 会逐条报「文件缺失」（2026-11-13 post-processing 示例实测）
        manifest.retainExisting();
        for (Path file : current) {
            if (!Files.exists(file)) {
                continue;
            }
            if (own.contains(file)) {
                produced.add(file);
            } else {
                manifest.add(file);
                produced.add(file);
            }
        }
    }

    /**
     * 为「每行一文件」求一行值来算路径——**不落盘**。
     *
     * <p>命名含 {@code {值:字段}} 时必须先知本行取值才能定文件名，这是原有行为。
     * 求值用与任务相同的种子与参数，故取到的值与任务内一致。
     */
    private RowData probeRow(EntityDef entity, ScriptDef script, RunOptions options, long rowIndex) {
        Engine engine = new Engine(generators, options.params(), options.seed(), script.entities(),
                DictLoader.load(script.dicts(), workspaceOf(options), options.dictCharset()),
                100_000);
        java.util.List<RowData> box = new java.util.ArrayList<>(1);
        java.util.function.Consumer<RowData> take = row -> {
            if (row.rowIndex() == rowIndex) {
                box.add(row);
            }
        };
        engine.generate(entity, take);
        return box.isEmpty() ? null : box.get(0);
    }

    private static Map<String, String> rowValues(RowData row) {
        Map<String, String> values = new HashMap<>();
        for (RowData.NamedValue nv : row.values()) {
            String text = nv.value().asText();
            values.put(nv.name(), text == null ? "" : text);
        }
        return values;
    }

    /** 分卷大小（{@code split: [maxRows: N]}）；未配置返回 0。 */
    private static long maxRowsOf(OutputDef output) {
        Object split = output.options().get("split");
        if (!(split instanceof Map<?, ?> m) || m.get("maxRows") == null) {
            return 0;
        }
        Object value = m.get("maxRows");
        return value instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(value).trim());
    }

    /** 路径模板；分卷而模板未含 {@code {seq}} 时自动补在扩展名前，避免各卷同名。 */
    private static String patternOf(EntityDef entity, String rawPattern, boolean split) {
        if (split && !rawPattern.contains("{seq")) {
            int dot = rawPattern.lastIndexOf('.');
            return dot > 0
                    ? rawPattern.substring(0, dot) + "_{seq}" + rawPattern.substring(dot)
                    : rawPattern + "_{seq}";
        }
        return rawPattern;
    }

    private static Path resolveTarget(Batch batch, ScriptDef script, EntityDef entity, String pattern,
                                      RunOptions options, long seq, Map<String, String> rowValues) {
        String rendered = NamingTemplate.render(pattern, new NamingVars(
                script.name(), entity.name(), batch.runId(), batch.name(), options.now(), seq,
                options.params(), rowValues));
        Path base = batch.dir().normalize();
        Path target = base.resolve(rendered).normalize();
        if (!target.startsWith(base)) {
            throw new IllegalArgumentException("输出路径越出批次目录：" + rendered);
        }
        return target;
    }

    private static Charset charsetOf(OutputDef output) {
        Object encoding = output.options().get("encoding");
        return encoding == null ? StandardCharsets.UTF_8 : Charset.forName(String.valueOf(encoding));
    }
}
