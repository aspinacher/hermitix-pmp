package com.bb_docs.hermitix.load.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 压测停止机制：轮询 {@code control.yaml} 里的 {@code stop} 指令。
 *
 * <p><b>与 Go 侧同一契约</b>：Go 的 {@code cmdRun} 传的是
 * {@code context.Background()}——它<b>没有注册 SIGINT</b>，停止方式是
 * 用户（或 GUI）往场景目录写 {@code control.yaml} 的一行 {@code stop}
 * （docs/03 §6.1，Go 侧实现在 internal/cli 的 watchControlFile）。
 *
 * <p>所以 Java 侧按同一形状做，而不是自造信号处理：两版契约要一致，
 * 否则"同一条停止路径在两版一个生效一个不生效"比没有停止更糟。
 *
 * <p><b>为什么轮询而不是 inotify/fsnotify</b>（照抄 Go 的注释）：
 * 控制文件极小、变更不频繁，轮询足够且<b>跨平台</b>——不引依赖。
 * 间隔 1 秒与分桶节拍一致。
 *
 * <p>停止是<b>协作式</b>的：vuser 线程每轮开始前检查一次标志，
 * emitter 线程同理。所以"最长多跑完当前迭代"而不是即时中断——
 * 这与 Go 的 ctx 取消语义一致（Go 侧也是每轮迭代开头检查）。
 */
public final class StopFlag {

    private static final Logger LOG = LoggerFactory.getLogger(StopFlag.class);
    /** 停止标志。volatile：vuser 线程每轮读一次，不用锁。 */
    private volatile boolean stopped;

    /** 收到的停止原因（写进终局报表的一行）。 */
    private volatile String reason = "";

    /** 控制文件轮询线程。 */
    private Thread watcher;

    /** 控制文件路径（场景同目录）。 */
    private final Path controlPath;

    public StopFlag(Path scenarioPath) {
        // null 安全:没有场景路径就没有控制文件可轮询(程序内触发停止仍可用)。
        // 测试里直接 new StopFlag(null) 太自然了,为它抛 NPE 没意义。
        this.controlPath = scenarioPath == null
                ? null
                : scenarioPath.toAbsolutePath().resolveSibling("control.yaml");
    }

    /** 是否已收到停止指令。 */
    public boolean isStopped() {
        return stopped;
    }

    /**
     * 控制指令回调（每秒轮询到 control.yaml 的合法指令时调用）。
     *
     * <p>回调里做"作用到引擎"的事：改 deadline、改 TPS。
     * 与停止共享同一条轮询线程——一个文件、一个轮询器，
     * 两类指令（stop 与运行中修改）天然不并发。
     */
    public interface ControlListener {
        void onActions(List<ControlPlane.Action> actions);
    }

    private volatile ControlListener controlListener;

    public void setControlListener(ControlListener l) {
        this.controlListener = l;
    }

    public String reason() {
        return reason;
    }

    /** 请求停止（程序内触发：CLI 层或测试）。 */
    public void requestStop(String why) {
        if (!stopped) {
            stopped = true;
            reason = why == null || why.isEmpty() ? "外部请求" : why;
        }
    }

    /**
     * 启动控制文件轮询（守护线程）。
     *
     * <p>启动即读一次：用户可能已经在压测开始前放了 stop——
     * 那不该让压测先跑起来再停（现象是"明明写了 stop 还是跑了一会"）。
     */
    public void startWatching() {
        watcher = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                pollOnce();
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "stop-watcher");
        watcher.setDaemon(true);
        watcher.start();
    }

    /** 读一次控制文件。文件不存在/不可读都当"没有指令"——压测不该因此停。 */
    void pollOnce() {
        if (stopped || controlPath == null) {
            return;
        }
        try {
            if (!Files.isRegularFile(controlPath)) {
                return;
            }
            // 同一份文件两类指令:stop 走本类;其它(extend/setDuration/setTPS)
            // 经 ControlPlane 解析后回调给引擎(改 deadline/TPS)。
            // 按文件 mtime 判断有没有变化——没有变化就不重复发指令
            // (否则同一条 extendSeconds 每秒都会被再执行一次)。
            long mtime = Files.getLastModifiedTime(controlPath).toMillis();
            if (mtime == lastMtime) {
                // 文件没变,但 stop 仍要认(idempotent)
                return;
            }
            lastMtime = mtime;
            ControlPlane.ParseResult r = ControlPlane.parse(
                    Files.readString(controlPath, StandardCharsets.UTF_8));
            for (ControlPlane.Action a : r.actions()) {
                if (ControlPlane.ACTION_STOP.equals(a.action())) {
                    requestStop("control.yaml 的 stop 指令");
                    return;
                }
            }
            if (!r.actions().isEmpty() && controlListener != null) {
                controlListener.onActions(r.actions());
            }
            // 拒收的指令逐条报出来:静默跳过会让"改了没生效"无法定位。
            for (String err : r.errors()) {
                LOG.warn("控制指令被拒: {}", err);
            }
        } catch (Exception ignored) {
            // 读控制文件失败不该影响压测
        }
    }

    /** 上次见到的控制文件 mtime(变化检测;0=还没见过)。 */
    private volatile long lastMtime;

    /** 停止轮询（压测收尾时调）。 */
    public void stopWatching() {
        if (watcher != null) {
            watcher.interrupt();
        }
    }

    /** 控制文件路径（诊断与测试用）。 */
    public Path controlPath() {
        return controlPath;
    }
}