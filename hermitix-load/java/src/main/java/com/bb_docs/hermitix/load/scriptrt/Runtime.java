package com.bb_docs.hermitix.load.scriptrt;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.Transaction;
import com.bb_docs.hermitix.load.metrics.Bucket;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 脚本运行时的能力实现：把 {@link Api} 接口的每个方法落到真实的
 * HTTP 驱动、指标桶与钩子上。
 *
 * <p>与 Go 版 {@code pkg/scriptrt.API} 逐方法对应。三段耗时的采样机制
 * 是这里最要紧的部分，机制照搬 Go 版：
 *
 * <ul>
 *   <li><b>composeMs</b>：本轮**第一个**请求发出前，记"迭代开始至今"。
 *       之后每轮只记一次——它量的是"脚本组装报文花了多久"。</li>
 *   <li><b>netMs</b>：每次请求的往返耗时。</li>
 *   <li><b>processMs</b>：上一次响应返回 → 本次请求发出 的间隔，
 *       即"关联与检查点处理"的近似值。</li>
 * </ul>
 *
 * <p><b>已知局限（照抄 Go 版的说明，别当成精确值）</b>：
 * processMs 只在"同一轮内还有下一次请求"时才被采样。一轮只发一个请求的
 * 脚本每轮最多贡献一个样本；think 放在最后一个请求之后就根本不计入。
 * 所以它是"处理段的下界"，不是完整处理耗时。
 */
public final class Runtime implements Api {

    /** 指标桶。可以为 null（测试与部分场景不需要）。 */
    private final Bucket bucket;

    /** 参数取值：由引擎注入（本地 .dat 或 TDM 通道）。 */
    private java.util.function.BiFunction<String, String, String> paramValue;

    /** 预取：引擎注入。 */
    private PrefetchFn prefetchFn;

    /** 检查点回调：引擎注入（记进指标）。 */
    private CheckFn checkFn;

    /** 集合点回调：引擎注入。 */
    private RendezvousFn rendezvousFn;

    /** 脚本日志回调：引擎注入（采样后输出）。 */
    private LogFn logFn;

    /** 请求发送：由引擎注入（走 httpdriver 或协议插件）。 */
    private Sender sender;

    /** 本轮迭代开始的时刻。 */
    private Instant iterStart;
    private boolean hasIterStart;

    /** 本轮已发出的请求数——用于"只记第一个请求的 compose"。 */
    private int iterRequests;

    /** 上次响应返回的时刻——用于 processMs 的采样。 */
    private Instant lastReturnedAt;
    private boolean hasLastReturn;

    /** 本用户的关联缓存（不跨用户共享）。 */
    private final Map<String, Object> sessionStore = new ConcurrentHashMap<>();

    /** 回调接口。用函数式接口而不是直接依赖引擎，是为了不产生包循环。 */
    public interface Sender {
        Result send(String step, Object msg);
    }

    public interface PrefetchFn {
        void prefetch(String name, int count) throws Exception;
    }

    public interface CheckFn {
        void check(String name, boolean ok, List<String> detail);
    }

    public interface RendezvousFn {
        void rendezvous(int expected) throws Exception;
    }

    public interface LogFn {
        void log(String msg);
    }

    public Runtime(Bucket bucket) {
        this.bucket = bucket;
    }

    // ---- 注入 ----

    public void setSender(Sender s) {
        this.sender = s;
    }

    public void setParamFunc(java.util.function.BiFunction<String, String, String> f) {
        this.paramValue = f;
    }

    public void setPrefetchFunc(PrefetchFn f) {
        this.prefetchFn = f;
    }

    public void setCheckFunc(CheckFn f) {
        this.checkFn = f;
    }

    public void setRendezvousFunc(RendezvousFn f) {
        this.rendezvousFn = f;
    }

    public void setLogFunc(LogFn f) {
        this.logFn = f;
    }

    public Bucket bucket() {
        return bucket;
    }

    // ---- 迭代边界 ----

    /**
     * 开始一轮迭代。
     *
     * <p>由引擎在每轮迭代开头调用。composeMs 的计时基准就是它。
     */
    public void beginIteration() {
        this.iterStart = Instant.now();
        this.hasIterStart = true;
        this.iterRequests = 0;
    }

    // ---- Api 实现 ----
    //
    // 下面另有 param/prefetch/set/get/all 五个方法——它们属于 **Context**
    // 而不是 Api（见 com.bb_docs.hermitix.load.api.Context）。Runtime 仍实现它们，
    // 由 UserContext 转发：脚本拿到的是 Context，拿不到 Runtime。


    @Override
    public Result http(String step, HttpRequest req) {
        // 离上一次响应过去多久，就是"处理段"的近似值。
        recordProcess();
        // 本轮第一次请求发出前，记下"迭代开始至今"作为 compose 段。
        recordCompose();
        iterRequests++;

        Result res = sendInternal(step, req);

        lastReturnedAt = Instant.now();
        hasLastReturn = true;

        if (bucket != null) {
            bucket.addError(res.errKind == null ? ErrKind.OK : res.errKind);
            if (res.err != null) {
                bucket.addErrorDetail(normalizeErr(res.err));
            }
            // 记进 netMs：这是"发送段耗时"的观测点。
            // 缺失它会让报表里三段恒为 0——hermititron 相对其他压测工具的
            // 核心能力（composeMs/netMs/processMs 分离）就名存实亡。
            bucket.netMs.add(durationMs(res.duration));
        }
        return res;
    }

    @Override
    public Result send(String step, Object msg) {
        recordProcess();
        recordCompose();
        iterRequests++;

        Result res = sendInternal(step, msg);

        lastReturnedAt = Instant.now();
        hasLastReturn = true;

        if (bucket != null) {
            bucket.addError(res.errKind == null ? ErrKind.OK : res.errKind);
            if (res.err != null) {
                bucket.addErrorDetail(normalizeErr(res.err));
            }
            bucket.netMs.add(durationMs(res.duration));
        }
        return res;
    }

    private Result sendInternal(String step, Object msg) {
        if (sender == null) {
            // 没装配发送方：归脚本错误（引擎装配漏了），且 Duration 必须填。
            return new Result(step, 0, "", null,
                    new IllegalStateException("未装配请求发送方"),
                    ErrKind.SCRIPT_ERROR, Duration.ZERO);
        }
        return sender.send(step, msg);
    }

    @Override
    public Transaction transaction(String name) {
        return new Transaction(name, Instant.now());
    }

    @Override
    public void transactionEnd(Transaction tx) {
        if (tx == null || !tx.began()) {
            return;
        }
        if (bucket != null) {
            bucket.addTransaction(tx.name, durationMs(tx.elapsed(Instant.now())),
                    ErrKind.OK);
        }
    }

    @Override
    public void check(String name, boolean ok, String... detail) {
        List<String> d = new ArrayList<>();
        if (detail != null) {
            for (String s : detail) {
                d.add(s);
            }
        }
        if (checkFn != null) {
            checkFn.check(name, ok, d);
            return;
        }
        // 没装配回调时自行记账：检查点失败独立分类，不计入 error 率。
        if (bucket != null) {
            bucket.addError(ok ? ErrKind.OK : ErrKind.CHECK_FAILED);
        }
    }

    @Override
    public String correlation(String name, String rule, String src) {
        String value = extract(rule, src == null ? "" : src);
        sessionSet(name, value);
        return value;
    }

    /**
     * 按规则从文本里取值。三种形态（与 Go 版 extract 逐条对应）：
     *
     * <ul>
     *   <li>{@code re:<正则>}：按正则取第一个捕获组</li>
     *   <li>{@code <左边界>=><右边界>}：取两端之间的内容</li>
     *   <li>无分隔符：整段当值（"响应体本身就是我要的东西"一行写完）</li>
     * </ul>
     *
     * <p>分隔符是 {@code =>}（两个字符），不是 {@code :}——
     * 我第一版按 {@code :} 切，于是规则 {@code "token": "=>"} 切成了
     * 左边界 {@code "token"}、右边界 {@code "}，提取必然落空。
     * 这类"分隔符写错一个字符"的东西，看代码比看测试难发现，
     * 所以规则形态要与 Go 版逐条对齐。
     */
    static String extract(String rule, String src) {
        if (rule == null) {
            throw new IllegalArgumentException("关联规则为空");
        }
        if (rule.startsWith("re:")) {
            return extractRegex(rule.substring(3), src);
        }
        int arrow = rule.indexOf("=>");
        if (arrow >= 0) {
            return extractBoundary(rule.substring(0, arrow), rule.substring(arrow + 2), src);
        }
        // 无分隔符：整段当值。
        return src;
    }

    /** 按正则取第一个捕获组；没有捕获组则取整个匹配。 */
    static String extractRegex(String pattern, String src) {
        java.util.regex.Matcher m;
        try {
            m = java.util.regex.Pattern.compile(pattern).matcher(src);
        } catch (java.util.regex.PatternSyntaxException e) {
            throw new IllegalArgumentException("关联正则无效: " + pattern, e);
        }
        if (!m.find()) {
            throw new IllegalArgumentException("关联未命中: " + pattern);
        }
        return m.groupCount() >= 1 ? m.group(1) : m.group();
    }

    /** 按左右边界提取。只给左边界时取到末尾。 */
    static String extractBoundary(String left, String right, String src) {
        int li = src.indexOf(left);
        if (li < 0) {
            throw new IllegalArgumentException("关联未命中左边界: " + left);
        }
        String rest = src.substring(li + left.length());
        if (right.isEmpty()) {
            // 只给左边界：取到末尾，适合"后面全是我的值"。
            return rest;
        }
        int ri = rest.indexOf(right);
        if (ri < 0) {
            throw new IllegalArgumentException("关联未命中右边界: " + right);
        }
        return rest.substring(0, ri);
    }

    @Override
    public void think(int ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void rendezvous(int expected, Duration timeout) {
        if (rendezvousFn == null) {
            // 未装配集合点时**透视为成功**——与 Go 版逐字一致
            // (Go: pkg/scriptrt/scriptrt.go:407 与它的
            // TestRendezvousNilIsTransparent)。
            //
            // 理由(照抄 Go 的注释):单人压测场景没有等待对象,
            // 报错只会让脚本无谓失败。
            //
            // 我一度把它改成抛错(理由是"静默 no-op 是假绿"),但那样同一
            // 脚本在两版行为就分叉了——而两版共享的是 docs 里的契约。
            // 引擎侧的正确做法不是在这里报错,而是**总是装配**(见
            // Runner:run 里无条件建 Group 并注入),让这条路走不到。
            return;
        }
        try {
            rendezvousFn.rendezvous(expected);
        } catch (Exception e) {
            throw new RuntimeException("集合点失败", e);
        }
        // 说明:超时/停止的抛错在 Group 侧完成——Runtime 只负责把
        // "集合点没能满足"变成会让本轮判失败的异常,与 Go 的
        // luaRendezvous(L.RaiseError) 同一效果:本轮记 script_error。
    }

    @Override
    public void log(String format, Object... args) {
        String msg = (args == null || args.length == 0)
                ? format
                : String.format(format, args);
        if (logFn != null) {
            logFn.log(msg);
        }
        // 没装配回调时静默丢弃。
        //
        // 理由（Go 版实测踩过）：脚本日志是每用户每迭代都可能执行的高频路径，
        // 默认往 stdout 打印，一个 1500 次循环 × 50 用户的脚本能写出 8.5GB 日志，
        // 撑爆磁盘，而且当时 fmt.Printf 绕过 logx，--debug 都拦不住。
    }

    public String param(String name) {
        if (paramValue == null) {
            throw new IllegalStateException("参数化未装配，无法取 " + name);
        }
        return paramValue.apply(name, "");
    }

    public void prefetch(String name, int count) {
        if (prefetchFn == null) {
            throw new IllegalStateException("参数化未装配，无法预取");
        }
        try {
            prefetchFn.prefetch(name, count);
        } catch (Exception e) {
            throw new RuntimeException("预取失败: " + name, e);
        }
    }

    public void set(String key, Object value) {
        sessionSet(key, value);
    }

    public Object get(String key) {
        return sessionGet(key);
    }

    public Map<String, Object> all() {
        return new HashMap<>(sessionStore);
    }

    // ---- 内部 ----

    private void sessionSet(String key, Object value) {
        sessionStore.put(key, value);
    }

    private Object sessionGet(String key) {
        return sessionStore.get(key);
    }

    /**
     * 把本轮"迭代开始 → 现在"记进 composeMs。
     *
     * <p>只记本轮**第一个**请求：之后的请求里已含网络时间，
     * 再记一次就重复计算了。
     */
    private void recordCompose() {
        if (!hasIterStart || iterRequests > 0 || bucket == null) {
            return;
        }
        bucket.composeMs.add(durationMs(Duration.between(iterStart, Instant.now())));
    }

    /**
     * 把"上次响应返回 → 本次请求发出"的间隔记进 processMs。
     *
     * <p>已知局限见类注释：只有同一轮内还有下一次请求时才被采样。
     */
    private void recordProcess() {
        if (!hasLastReturn || bucket == null) {
            return;
        }
        bucket.processMs.add(durationMs(Duration.between(lastReturnedAt, Instant.now())));
        hasLastReturn = false;
    }

    /** 把 Duration 转成浮点毫秒。 */
    static double durationMs(Duration d) {
        return d == null ? 0 : d.toNanos() / 1e6;
    }

    /**
     * 把错误归一成一句短消息，供错误明细聚合。
     *
     * <p>不直接用 err.Error()：里面含完整 URL 与超时时长，
     * 每个请求都是唯一字符串，错误明细 map 会无限增长。
     */
    static String normalizeErr(Throwable e) {
        String msg = e.getMessage();
        if (msg == null) {
            msg = e.getClass().getSimpleName();
        }
        int http = msg.indexOf("http");
        if (http > 0) {
            int colon = msg.lastIndexOf(':');
            if (colon > http) {
                msg = msg.substring(0, http) + msg.substring(colon + 1);
            }
        }
        if (msg.length() > 120) {
            msg = msg.substring(0, 120);
        }
        return msg.trim();
    }
}
