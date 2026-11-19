package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.FileStore;
import com.bb_docs.hermitix.mock.server.contract.SessionStore;
import com.bb_docs.hermitix.mock.server.tools.ScriptTools;
import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovyObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 交易组：一组交易的集合，持有组独立 {@link GroovyClassLoader}
 * （组私有 jar 与类隔离，父级为应用类加载器）。
 *
 * <p>另持有**组级在途上限**（《平台公共/06》§2.2 的 {@code scriptMaxInflight}）：
 * 在全局业务池之上再加一道闸，只限本组同时在跑的脚本数。**超限时排队等**（不丢、不 503）——
 * 这是作者声明的**配额**，不是过载。
 */
public final class Group {
    public final String name;
    final GroovyClassLoader classLoader;
    private final Path unpackDir;
    /** 交易缓存：txName -> Transaction */
    public final Map<String, Transaction> transactions = new ConcurrentHashMap<>();
    /** 交易目录最后修改时间：txName -> lastModified */
    final Map<String, Long> lastModified = new ConcurrentHashMap<>();

    /** 组级在途上限（0 = 不限制，只受全局池约束）。 */
    private final AtomicInteger maxInflight = new AtomicInteger(0);
    /** 当前在途数（本组正在跑脚本的请求数）。 */
    private final AtomicInteger inFlight = new AtomicInteger(0);

    /** 会话 TTL（秒，<=0 = 不过期）：建组后、首次使用会话前由引擎设置一次。 */
    private volatile long sessionTtlSeconds = 1800;
    /** 组级会话存储（M04）：惰性创建，随组生命周期（重建/卸载即弃）。 */
    private volatile GroupSessionStore sessions;
    /** 文件存取（M01）：引擎建组时注入的**进程级共享**实例——各组引用同一实例（对账文件跨组流转）。 */
    private volatile FileStore fileStore;
    /** WS 会话注册表（M08 主动推送）：组内闭环，惰性创建；组卸载/重建时清表（连接不关）。 */
    private volatile WsSessionRegistry wsSessions;
    /** SSE 会话注册表（M14）：组级长连接集合。 */
    private volatile SseSessionRegistry sseSessions;
    /** 脚本工具库（《13》）：组级实例（缓存/数据库/Redis 句柄组内闭环）。 */
    private volatile ScriptTools tools;
    /** 参数化文件根目录（引擎建组时注入；null → 相对 CWD 的 files/）。 */
    private volatile Path toolsBaseDir;

    public Group(String name, GroovyClassLoader classLoader, Path unpackDir) {
        this.name = name;
        this.classLoader = classLoader;
        this.unpackDir = unpackDir;
    }

    /** 设组级在途上限（组重建时随 transaction.yaml 重新解析，故运行期可热改）。 */
    public void setMaxInflight(int n) {
        this.maxInflight.set(Math.max(0, n));
    }

    /** 组级在途上限（0 = 不限）。 */
    public int getMaxInflight() {
        return maxInflight.get();
    }

    /** 当前在途（排障/测试用）。 */
    public int getInFlight() {
        return inFlight.get();
    }

    /**
     * 设置会话 TTL（秒，<=0 = 不过期）。
     *
     * <p>时序契约：**建组后、任何脚本使用会话前**调用一次（引擎 {@code createGroup} 里做）——
     * 惰性创建后修改不生效（文档化，不做运行期热改；TTL 不是过载旋钮，无热改需求）。
     */
    public void setSessionTtlSeconds(long seconds) {
        this.sessionTtlSeconds = seconds;
    }

    /**
     * 组级会话存储（脚本经 {@code request.session} 访问）：惰性创建、全组共享一个实例
     * （跨请求共享的前提）；组重建/卸载即随实例丢弃——与 {@code scriptMaxInflight} 的
     * 「组重建即重置」语义一致。
     */
    public SessionStore sessions() {
        GroupSessionStore s = sessions;
        if (s == null) {
            synchronized (this) {
                if (sessions == null) {
                    sessions = new GroupSessionStore(sessionTtlSeconds, 10_000);
                }
                s = sessions;
            }
        }
        return s;
    }

    /** 注入文件存取（引擎建组时调用，传入**进程级共享**实例——M01）。 */
    public void setFileStore(FileStore fileStore) {
        this.fileStore = fileStore;
    }

    /** 文件存取（脚本经 {@code request.files} 访问）；未注入返回 null（测试替身）。 */
    public FileStore fileStore() {
        return fileStore;
    }

    /**
     * WS 会话注册表（脚本经 {@code request.wsBroadcast} 广播）：惰性创建、组内闭环。
     * 组重建/卸载即清表（{@link #close}）——既有连接不关闭，由连接自身生命周期管理。
     */
    public WsSessionRegistry wsSessions() {
        WsSessionRegistry s = wsSessions;
        if (s == null) {
            synchronized (this) {
                if (wsSessions == null) {
                    wsSessions = new WsSessionRegistry();
                }
                s = wsSessions;
            }
        }
        return s;
    }

    /**
     * SSE 会话注册表（M14）：组级长连接集合（推送经内部端点 /__sse/broadcast/{组}）。
     * 惰性创建、组内闭环；组重建/卸载即清表（{@link #close}）。
     */
    public SseSessionRegistry sseSessions() {
        SseSessionRegistry s = sseSessions;
        if (s == null) {
            synchronized (this) {
                if (sseSessions == null) {
                    sseSessions = new SseSessionRegistry();
                }
                s = sseSessions;
            }
        }
        return s;
    }

    /** 注入参数化文件根目录（引擎建组时调用，与 M01 文件根一致）。 */
    public void setToolsBaseDir(Path toolsBaseDir) {
        this.toolsBaseDir = toolsBaseDir;
    }

    /**
     * 脚本工具库（《13》，脚本经 {@code request.tools} 访问）：惰性创建、组内闭环。
     *
     * <p>组重建/卸载即 {@link #close()} 释放数据库/Redis 连接池——避免连接泄漏。
     */
    public ScriptTools tools() {
        ScriptTools t = tools;
        if (t == null) {
            synchronized (this) {
                if (tools == null) {
                    tools = new ScriptTools(toolsBaseDir, classLoader);
                }
                t = tools;
            }
        }
        return t;
    }

    /**
     * 取一个组级槽位：**配额内立即返回**；超限则**阻塞等待**（不丢、不 503，见类注释）。
     *
     * <p>用 `synchronized` + `wait/notify` 而非 `Semaphore`：`Semaphore` 的容量**不可运行期改**，
     * 而配额是要随组热加载变的。
     *
     * <p>**返回值表示"本次到底占没占槽"**，必须原样传给 {@link #release(boolean)}。
     * 不能各判一次 {@code limit<=0}：热改恰落在两次判断之间时，一边计数一边不计数 ⇒ 计数永久泄漏。
     */
    public boolean acquire() {
        int limit = maxInflight.get();
        if (limit <= 0) {
            return false;   // 不限：没占槽（与"没有这个键"逐字节同路）
        }
        synchronized (this) {
            while (inFlight.get() >= limit) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;   // 被中断：不占槽，交给调用方按中断处理
                }
            }
            inFlight.incrementAndGet();
            return true;
        }
    }

    /** 归还组级槽位（{@code held} 必须来自配对的 {@link #acquire()} 返回值；finally 里调）。 */
    public void release(boolean held) {
        if (!held) {
            return;
        }
        synchronized (this) {
            if (inFlight.get() > 0) {
                inFlight.decrementAndGet();
            }
            notifyAll();
        }
    }

    /** 在该组加载器内编译脚本（组内共享类，组间互不可见）；同组并发首次编译串行化。 */
    public synchronized GroovyObject compile(Path scriptPath, String displayName) throws Exception {
        String source = Files.readString(scriptPath);
        Class<?> scriptClass = classLoader.parseClass(source, displayName);
        return (GroovyObject) scriptClass.getDeclaredConstructor().newInstance();
    }

    /** 当前解压目录。 */
    public Path getUnpackDir() {
        return unpackDir;
    }

    /** 关闭类加载器（进程退出时调用，释放 jar 句柄）。 */
    public void close() throws IOException {
        GroupSessionStore s = sessions;
        if (s != null) {
            s.clear();
        }
        WsSessionRegistry ws = wsSessions;
        if (ws != null) {
            ws.close();   // 清 WS 注册表（连接不关——归连接自身生命周期）
        }
        SseSessionRegistry sse = sseSessions;
        if (sse != null) {
            sse.close();   // 清 SSE 注册表（同上）
        }
        ScriptTools t = tools;
        if (t != null) {
            t.close();   // 《13》：释放数据库/Redis 连接池（不关它俩会在组重建时泄漏）
        }
        classLoader.close();
    }
}