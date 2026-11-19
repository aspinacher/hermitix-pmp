package com.bb_docs.hermitix.load.agent;

import java.io.File;
import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.reporter.TerminalReport;
import com.bb_docs.hermitix.load.scenario.Scenario;
import com.bb_docs.hermitix.load.sink.Buffered;
import com.bb_docs.hermitix.load.sink.Buckets;
import com.bb_docs.hermitix.load.sink.ControllerSink;
import com.bb_docs.hermitix.load.sink.HtmlSink;
import com.bb_docs.hermitix.load.sink.JsonSink;
import com.bb_docs.hermitix.load.sink.JsonlSink;
import com.bb_docs.hermitix.load.sink.PrometheusSink;
import com.bb_docs.hermitix.load.sink.Sink;
import com.bb_docs.hermitix.load.sink.TermSink;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 引擎侧的 sink 装配 + 每秒增量推送。
 *
 * <p>与 Go 侧 {@code internal/agent} 的 buildSinks 对应：场景声明
 * {@code sinks: [term, json, {type: jsonl, dir: ...}]}，按类型建实例。
 * 已知类型之外一律报错——静默忽略一个配错的 sink 比不给配更糟
 * （用户以为在收数据，其实什么也没落）。
 *
 * <p>推送节奏：每秒一次<b>增量桶</b>（累计快照与上一秒的差），
 * 与 Go 侧"每轮小桶经 sink 按秒合并"的 jsonl 行语义一致
 * （见 {@link Buckets#diff} 的说明）。已实现 term/json/jsonl/html/
 * prometheus/controller 六个；otlp 待 protobuf 依赖评估（thirdparty 无
 * 该 jar，引依赖超出"不随意新增"纪律，已记录在 docs/20）。
 */
final class SinkHub {

    private final List<Sink> sinks = new ArrayList<>();

    /**
     * 实时报表刷新间隔(毫秒)。默认 1000——与 Go 侧 reporter 的
     * RefreshSec 默认 1s 一致;0 表示不渲染(测试与"安静模式")。
     */
    private int liveIntervalMs = 1000;

    private SinkHub(List<Sink> sinks) {
        this.sinks.addAll(sinks);
    }

    /** 设置实时刷新间隔;返回自身以便链式调用。 */
    SinkHub liveEvery(int intervalMs) {
        this.liveIntervalMs = Math.max(0, intervalMs);
        return this;
    }

    /**
     * 按场景装配。dir 解析基准是场景所在目录（与 Go 的 ScenarioPath
     * 同规则，不按进程工作目录）。
     *
     * @param name 场景名（json 终局快照的 scenario 字段）
     */
    /** 运行时间戳(产物目录用):yyyyMMdd-HHmmss。 */
    private static String runStamp() {
        return java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    }

    /** 场景名转安全目录名(去掉路径分隔符与 Windows 非法字符)。 */
    private static String safeDirName(String name) {
        if (name == null || name.isBlank()) {
            return "scenario";
        }
        String s = name.replaceAll("[^A-Za-z0-9._\\-\u4e00-\u9fa5]", "_").trim();
        return s.isEmpty() ? "scenario" : s;
    }

    static SinkHub build(Scenario sc, Path scenarioDir, String name) {
        List<Sink> out = new ArrayList<>();
        for (com.bb_docs.hermitix.load.scenario.Sink d : sc.sinks) {
            if (d == null || d.type == null || d.type.isEmpty()) {
                continue;
            }
            // **每次运行一个独立目录**(多项目多次迭代的硬要求):
            // 产物名 = 场景名,同名场景再跑会覆盖上一次的结果——
            // 迭代对比(这次比上次快了多少/错误率降了吗)就无从谈起。
            // 改为 dir/<场景名>/<时间戳>/:场景名目录便于按场景聚合,
            // 时间戳子目录留住每一次迭代。
            String baseDir = d.dir == null || d.dir.isEmpty()
                    ? String.valueOf(scenarioDir) : d.dir;
            String dir = baseDir + File.separator + safeDirName(name)
                    + File.separator + runStamp();
            switch (d.type) {
                case "term":
                    out.add(new Buffered(new TermSink(), Buffered.Level.RELIABLE, 128));
                    break;
                case "jsonl":
                    out.add(new Buffered(new JsonlSink(dir, name), Buffered.Level.RELIABLE, 256));
                    break;
                case "json":
                    out.add(new JsonSink(dir, name)); // 终局快照,不经队列
                    break;
                case "html":
                    out.add(new HtmlSink(dir, name)); // 终局报表,不经队列
                    break;
                case "prometheus":
                    // 尽力级:Pushgateway 挂了不该让压测停摆。
                    out.add(new Buffered(new PrometheusSink(d.url, name, "local"),
                            Buffered.Level.BEST_EFFORT, 64));
                    break;
                case "controller":
                    // 分布式推送:单机最小引擎没有 Controller 客户端可推
                    // (与 Go 侧 MetricPush 为 nil 时的语义一致:"配了也不会
                    // 真的推,因为无处可推")。no-op push + 类型认得,比静默
                    // 忽略好——用户在报表/日志里能看到它存在。
                    ControllerSink.Push noop = batch -> {
                    };
                    out.add(new Buffered(new ControllerSink(noop, "local", 32),
                            Buffered.Level.BEST_EFFORT, 64));
                    break;
                default:
                    throw new IllegalArgumentException(
                            "不支持的 sink 类型: " + d.type
                                    + "（已实现 term/json/jsonl/html/prometheus/controller；"
                                    + "otlp 待 protobuf 依赖评估——thirdparty 暂无该 jar）");
            }
        }
        return new SinkHub(out);
    }

    /**
     * 每秒推一次增量桶 + 打一行实时报表。total 是引擎累计桶；hub 自己记录
     * 上一秒快照。
     *
     * <p>实时行与 sink 推送是两件事(与 Go 的 reporter.Tick 和 sink.Write
     * 分工一致):实时行显示<b>累计</b>快照(reporter 的语义——"到目前为止
     * 跑得怎么样"),sink 收到的是<b>增量</b>桶(jsonl 的语义——"这一秒
     * 发生了什么)。实时行是引擎默认行为,不依赖场景配 term sink:
     * 没有它,压测进行中屏幕只有两行启动日志,而"要不要现在就停"这类
     * 判断正需要它(docs/05 §1.2)。
     *
     * @param start 压测起点(实时行的 elapsed 以它为准)
     */
    /** 上次已发射的累计快照(差分基准;循环与收尾 flush 共用)。 */
    private volatile Bucket lastEmitted = new Bucket();
    /** 收尾标志:flush 之后发射循环不再步进(防双发)。 */
    private volatile boolean emitterDone = false;
    private volatile java.time.Instant emitterStart;

    /**
     * 文件型产物路径(json/html 的终局报告落点)。
     * 结果页的"产物: … [打开所在目录]"数据源;其余 sink(推送型)无产物。
     */
    java.util.List<String> artifactPaths() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Sink s : sinks) {
            if (s instanceof JsonSink js) {
                out.add(js.path().toAbsolutePath().toString());
            } else if (s instanceof HtmlSink hs) {
                out.add(hs.path().toAbsolutePath().toString());
            }
        }
        return out;
    }

    void startSecondEmitter(Bucket total, java.time.Instant start) {
        emitterStart = start;
        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                stepOnce(total);

                // 实时报表行(累计快照;有数据才刷,避免空窗口刷屏)
                Bucket cur = lastEmitted;
                if (liveIntervalMs > 0 && cur.iterations.get() > 0) {
                    TerminalReport.Snapshot snap = TerminalReport.snapshotOf(cur,
                            Duration.between(emitterStart, Instant.now()), 0, 0);
                    // 实时报表行是报表输出(stdout),不走日志(与 TermSink 同一决策)。
                    System.out.println(TerminalReport.renderLive(snap));
                }

                try {
                    Thread.sleep(liveIntervalMs > 0 ? liveIntervalMs : 1000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "sink-emitter");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 一次秒步进:差分 → sink → tap。发射循环与收尾 flush 共用——
     * <b>必须互斥</b>(两边同时算 diff 会双发同一批)。
     */
    private synchronized void stepOnce(Bucket total) {
        if (emitterDone) {
            return;
        }
        Bucket cur = total.snapshot();
        // 1) sink 增量推送(累计 - 上次)
        Bucket inc = Buckets.diff(cur, lastEmitted);
        inc.ts = cur.ts;
        if (inc.ts == 0) {
            inc.ts = System.currentTimeMillis() / 1000;
        }
        if (inc.iterations.get() > 0 || inc.vusers.get() > 0) {
            for (Sink s : sinks) {
                s.write(inc);
            }
            // SSE 订阅者:同一秒的增量与累计(与 sink/live 行同源,
            // 三处看到的数据不可能不同步)
            MetricsTap.get().emit(inc, cur);
        }
        lastEmitted = cur;
    }

    /**
     * 收尾 flush:把<b>最后不满一秒</b>的量发出去。
     *
     * <p>为什么必须有:秒桶发射器只发完整秒——运行结束前最后那截
     * (实测 200~300 次迭代)进了总量桶却从未成为秒桶,分布式汇聚
     * 永远比引擎本地少一截。flush 之后发射循环停步(emitterDone)。
     */
    void flush(Bucket total) {
        emitterDone = true;
        stepOnce(total);
    }

    /** 收尾：终局快照 + 关闭全部 sink。slaResults 供 html 的 SLA 段渲染。 */
    void finish(JsonSink.Summary summary,
                List<com.bb_docs.hermitix.load.sla.Evaluator.Result> slaResults) {
        for (Sink s : sinks) {
            if (s instanceof JsonSink js) {
                js.setSummary(summary);
            }
            if (s instanceof HtmlSink hs) {
                hs.setReport(summary.scenario, summary.total, summary.tps,
                        summary.elapsedSec, summary.dropped, summary.ringWrapped,
                        HtmlSink.slaRowsOf(slaResults));
            }
        }
        for (Sink s : sinks) {
            s.close();
        }
    }
}