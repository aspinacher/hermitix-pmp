package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.kernel.Engine;
import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkContextImpl;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.service.Checksums;
import com.bb_docs.hermitix.seed.service.DictLoader;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * 进程内执行器（见 docs/30 §2）：在**调用者进程里**把 task 跑完。
 *
 * <p>它是 {@link RunService} 原有行为的一份搬迁——引擎怎么建、sink 怎么开、行怎么落，
 * 与改造前逐字等价，只是从「自己驱动」变成「被交办一个 task」。因此默认注入它时，
 * 整条链路的行为与改造前**完全一致**（这是 Phase 1 的验收标准）。
 *
 * <p>Phase 2 起会出现 {@code HttpExecutor} 之类跑到另一台机器的实现，
 * 派发逻辑不需任何改动。
 */
public final class LocalExecutor implements Executor {

    /** 与 {@code RunService} 原实现一致的取值池容量。 */
    private static final int POOL_CAPACITY = 100_000;

    private final GeneratorRegistry generators;
    private final SinkRegistry sinks;
    private final java.nio.file.Path dictBase;
    /** 落盘登记处；null 表示不登记（本地执行没人要拉取）。 */
    private final WrittenLog written;

    public LocalExecutor(GeneratorRegistry generators, SinkRegistry sinks,
                         java.nio.file.Path dictBase) {
        this(generators, sinks, dictBase, null);
    }

    /** 带产物登记的构造：执行节点用它，好让 artifacts 端点知道哪些文件能读。 */
    public LocalExecutor(GeneratorRegistry generators, SinkRegistry sinks,
                         java.nio.file.Path dictBase, WrittenLog written) {
        this.generators = generators;
        this.sinks = sinks;
        // 一律绝对化：dictBase 可能被带进 Task 过网（见 dictBaseOf 的契约说明），
        // "当前目录"这种相对基准在另一台机器上毫无意义
        this.dictBase = dictBase == null
                ? Path.of(".").toAbsolutePath().normalize()
                : dictBase.toAbsolutePath().normalize();
        this.written = written;
    }

    /** 当前用的产物登记簿（测试与执行节点服务端要对同一份）。 */
    WrittenLog writtenLog() {
        return written;
    }

    /** 换一份登记簿，其余依赖不变。 */
    LocalExecutor withWrittenLog(WrittenLog log) {
        return new LocalExecutor(generators, sinks, dictBase, log);
    }

    /** 字典等相对路径按当前目录解析。 */
    public LocalExecutor(GeneratorRegistry generators, SinkRegistry sinks) {
        this(generators, sinks, Path.of("."));
    }

    @Override
    public TaskResult execute(Task task) {
        try {
            return run(task);
        } catch (RuntimeException e) {
            // 失败也要给「哪个产物 + 病因」，别让上层只剩一个光秃秃的异常
            return TaskResult.failed(String.valueOf(task.target()), e.getMessage());
        }
    }

    private TaskResult run(Task task) {
        EntityDef entity = task.entityDef();
        Engine engine = new Engine(generators, task.params(), task.seed(), task.script().entities(),
                DictLoader.load(task.script().dicts(), dictBaseOf(task), charsetOf(task)),
                POOL_CAPACITY);
        Sink sink = sinks.create(task.output().sink());
        openSafely(sink, task);
        long rowsWritten = 0;
        try {
            Consumer<RowData> dispatch = row -> {
                if (row.rowIndex() >= task.rowStart() && row.rowIndex() < task.rowEnd()) {
                    sink.write(row);
                }
            };
            // 求值整个实体（引用要按行号惰性取，不能只求区间），但只落区间内的行。
            // 分片仍由 task.shards 控制线程级并行度；种子不变，故与串行逐字节一致。
            if (task.shards() > 1) {
                engine.generateSharded(entity, task.shards(), dispatch);
            } else {
                engine.generate(entity, dispatch);
            }
            sink.flush();
            rowsWritten = task.rowCount();
            if (written != null) {
                written.record(task.target());
            }
        } finally {
            sink.close();
        }
        return hasFile(task)
                ? TaskResult.ok(targetText(task), rowsWritten, Checksums.sha256(task.target()))
                : TaskResult.okNoArtifact(rowsWritten);
    }

    /** 目标目录预先建好：sink 只开文件，不负责建父目录（与 RunService 原行为一致）。 */
    private void openSafely(Sink sink, Task task) {
        Path parent = task.target().toAbsolutePath().getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建输出目录：" + parent, e);
        }
        Charset cs = charsetOf(task.output().options().get("encoding"));
        sink.open(new SinkContextImpl(task.target(), cs, task.output().options(),
                dictBaseOf(task)));
    }

    /**
     * 字典解析基准：必须是**绝对路径**，否则直接拒绝。
     *
     * <p>{@link Task} 的契约写明 {@code dictBase} 必须绝对——相对基准在**另一台机器**
     * 上会被解析成那个进程的当前目录，与控制节点的预期毫无关系，且错得悄无声息
     * （字典找不到才炸，或更糟：读到另一个目录下的同名文件）。
     *
     * <p>这里不试图把相对路径"归一"：{@code toAbsolutePath()} 也是拿**执行进程**的
     * CWD 去补，补出来的东西在执行节点上依然是随机的。拒绝比猜好。
     */
    private java.nio.file.Path dictBaseOf(Task task) {
        java.nio.file.Path base = task.dictBase() == null ? dictBase : task.dictBase();
        if (!base.isAbsolute()) {
            throw new IllegalArgumentException(
                    "Task.dictBase 必须是绝对路径，当前为相对路径：" + base
                            + "（相对基准在执行节点上会被解析成该进程的当前目录，"
                            + "控制节点应传 workspaceOf 得到的绝对路径）");
        }
        return base.normalize();
    }

    /**
     * 字典解码字符集取任务自带的；老调用方没带时按 UTF-8（与改造前一致）。
     *
     * <p>{@code Charset.forName} 抛的是未受检异常，名字写错会在这里炸而不是
     * 静默按别的编码解出乱码——乱码比报错难查得多。
     */
    private static Charset charsetOf(Task task) {
        return task.dictEncoding() == null || task.dictEncoding().isBlank()
                ? StandardCharsets.UTF_8
                : Charset.forName(task.dictEncoding().trim());
    }

    /** 产物是否真的落在 {@code target}：jdbc 等输出端不写文件（见 {@code Sink#artifacts()}）。 */
    private static boolean hasFile(Task task) {
        return Files.isRegularFile(task.target().toAbsolutePath().normalize());
    }

    private static Charset charsetOf(Object encoding) {
        return encoding == null ? StandardCharsets.UTF_8 : Charset.forName(String.valueOf(encoding));
    }

    private static String targetText(Task task) {
        return task.target().toAbsolutePath().normalize().toString();
    }
}
