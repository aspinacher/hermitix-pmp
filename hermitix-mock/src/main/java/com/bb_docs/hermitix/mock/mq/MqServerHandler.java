package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.ChannelUtil;
import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrame;
import com.bb_docs.hermitix.mock.server.mq.context.MqRequestContext;
import com.bb_docs.hermitix.mock.server.mq.context.MqResponseContext;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MQ（STOMP）请求处理器。
 *
 * <p>流程：
 * <ul>
 *   <li>CONNECT → 回 CONNECTED（握手）</li>
 *   <li>SUBSCRIBE/UNSUBSCRIBE → 记录/移除**本连接**的订阅</li>
 *   <li>SEND destination=... → 按 destination 匹配交易执行脚本：
 *     <ul>
 *       <li>有 reply-to 头 → MESSAGE 帧回发到 reply-to（请求-应答模式）</li>
 *       <li>无 reply-to → 投递给订阅该 destination 的连接（发布订阅模式）</li>
 *     </ul>
 *     未匹配交易 → ERROR 帧</li>
 *   <li>DISCONNECT → 关闭连接</li>
 * </ul>
 */
public class MqServerHandler extends SimpleChannelInboundHandler<StompFrame> {

    private static final Logger log = LoggerFactory.getLogger(MqServerHandler.class);

    /** 一条订阅：客户端可见的订阅 id + 所属连接。 */
    public record Sub(String id, Channel channel) {
    }

    /** 全局消息序列：message-id 用它而非毫秒时间戳，避免同毫秒内多条消息 id 相同。 */
    private static final AtomicLong MSG_SEQ = new AtomicLong();

    private final MqGroovyScriptEngine scriptEngine;
    private final ScriptExecutor scriptExecutor;
    /** 监控指标（进程级，按 (组, 交易) 记数）。 */
    private final Metrics metrics;
    /**
     * destination -> (订阅键 -> 订阅)。订阅键 = **连接标识 + '|' + 订阅 id**：
     * STOMP 的 id 只保证**单连接内**唯一，若直接以 id 为键，两连接用同一 id（客户端多从 0 起）
     * 会互相覆盖、退订也只按 id 会误删他人订阅。
     */
    private final Map<String, Map<String, Sub>> subscriptions;
    /** 全局响应延时（类 LoadRunner pacing）：基准 + 均匀抖动（ms）。0 = 不延时。见《04》。 */
    private final int responseDelayMs;
    private final int responseDelayJitterMs;

    public MqServerHandler(MqGroovyScriptEngine scriptEngine,
                           Map<String, Map<String, Sub>> subscriptions,
                           ScriptExecutor scriptExecutor,
                           Metrics metrics) {
        this(scriptEngine, subscriptions, scriptExecutor, metrics, 0, 0);
    }

    public MqServerHandler(MqGroovyScriptEngine scriptEngine,
                           Map<String, Map<String, Sub>> subscriptions,
                           ScriptExecutor scriptExecutor,
                           Metrics metrics, int responseDelayMs, int responseDelayJitterMs) {
        this.scriptEngine = scriptEngine;
        this.subscriptions = subscriptions;
        this.scriptExecutor = scriptExecutor;
        this.metrics = metrics;
        this.responseDelayMs = Math.max(0, responseDelayMs);
        this.responseDelayJitterMs = Math.max(0, responseDelayJitterMs);
    }

    /** 本次应答的全局延时（ms）：基准 + 均匀抖动（[0, jitter]）；两者皆 0 → 0。 */
    private long globalDelayMs() {
        if (responseDelayMs <= 0 && responseDelayJitterMs <= 0) {
            return 0;
        }
        long jitter = responseDelayJitterMs > 0
            ? java.util.concurrent.ThreadLocalRandom.current().nextLong(responseDelayJitterMs + 1L) : 0;
        return responseDelayMs + jitter;
    }

    /** 连接标识（每连接唯一）。 */
    private static String chanId(ChannelHandlerContext ctx) {
        return ctx.channel().id().asLongText();
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, StompFrame frame) {
        switch (frame.getCommand()) {
            case "CONNECT", "STOMP" -> {
                ctx.writeAndFlush(StompFrame.connected(frame.getHeader("accept-version")));
                log.debug("MQ 客户端已连接: {}", ctx.channel().remoteAddress());
            }
            case "SEND" -> handleSend(ctx, frame);
            case "SUBSCRIBE" -> handleSubscribe(ctx, frame);
            case "UNSUBSCRIBE" -> handleUnsubscribe(ctx, frame);
            case "DISCONNECT" -> {
                String receipt = frame.getHeader("receipt");
                if (receipt != null) {
                    ctx.writeAndFlush(StompFrame.receipt(receipt));
                }
                ctx.close();
            }
            case "BEGIN", "COMMIT", "ABORT", "ACK", "NACK" -> {
                // 事务/确认帧：仅当客户端带了 receipt 才回 RECEIPT（无 receipt 时按规范不应答）
                String receipt = frame.getHeader("receipt");
                if (receipt != null) {
                    ctx.writeAndFlush(StompFrame.receipt(receipt));
                }
            }
            default -> ctx.writeAndFlush(StompFrame.error("未知命令: " + frame.getCommand(), null));
        }
    }

    /** SEND：匹配交易执行脚本并回发。 */
    private void handleSend(ChannelHandlerContext ctx, StompFrame frame) {
        long t0 = metrics.begin();   // 埋点：一条 SEND 的开始
        String destination = frame.getHeader("destination");
        if (destination == null) {
            ctx.writeAndFlush(StompFrame.error("SEND 缺少 destination 头", frame.getBody()));
            metrics.end(t0, "", "", true);
            return;
        }

        // **try 从 begin 之后立刻开始**：matchTransaction / 上下文构造 / receipt 预发
        // 任何一步意外都必须配对 end——否则异常一路抛到 exceptionCaught（那里只 log+close、
        // **不 end**），inFlight 只增不减（静默泄漏，/metrics 的 gauge 越走越高）。
        // 这些早期出口自己 end 后 return，走不到下面的兜底；真出了意外才由兜底收口。
        // group/tx 提前声明：异常可能发生在"还不知道是哪个交易"时，兜底按空接口记（与
        // 其它 handler 的未匹配口径一致）。
        String group = "";
        String tx = "";
        try {
            var match = scriptEngine.matchTransaction(destination);
            if (match == null) {
                log.warn("未找到匹配交易，目的地: {}", destination);
                ctx.writeAndFlush(StompFrame.error("未找到匹配交易: " + destination, frame.getBody()));
                metrics.end(t0, "", "", true);
                return;
            }
            group = match.transaction().getGroup();
            tx = match.transaction().getName();
            // lambda 捕获用的最终副本（提交后由业务线程回发，见下方 submit）
            final String g = group;
            final String t = tx;

            // 透传 receipt 确认
            String receipt = frame.getHeader("receipt");
            if (receipt != null) {
                ctx.writeAndFlush(StompFrame.receipt(receipt));
            }

            String clientIp = ChannelUtil.clientIp(ctx);
            MqRequestContext request = new MqRequestContext(destination, frame.getBody(),
                frame.getHeaders(), clientIp);
            MqResponseContext response = new MqResponseContext();

            // 异步执行脚本（事件线程只提交；完成后在业务线程回发——writeAndFlush 线程安全）
            scriptExecutor.submit(match.transaction(), request, response, "mq " + destination,
                done -> {
                    metrics.end(t0, g, t, false);
                    // 全局延时（pacing）：调度到事件循环、延时后再回发（不在业务线程 sleep）
                    long d = globalDelayMs();
                    if (d > 0) {
                        ctx.executor().schedule(
                            () -> sendReply(ctx, frame, destination, (MqResponseContext) done), d,
                            java.util.concurrent.TimeUnit.MILLISECONDS);
                    } else {
                        sendReply(ctx, frame, destination, (MqResponseContext) done);
                    }
                },
                reason -> {
                    metrics.end(t0, g, t, true);
                    ctx.writeAndFlush(StompFrame.error("交易执行失败: " + reason, null));
                });
        } catch (RejectedExecutionException e) {
            log.warn("脚本执行队列已满，回 ERROR 帧: 目的地 {}", destination);
            metrics.end(t0, group, tx, true);
            ctx.writeAndFlush(StompFrame.error("服务繁忙（脚本执行队列已满）", null));
        } catch (Exception e) {
            // **兜底必须配对 end**：begin 之后任何出口的意外，都要在这里收口
            // （TCP handler 早有同样的兜底，此处对齐）。
            log.error("处理 SEND 帧异常: 目的地 {}", destination, e);
            metrics.end(t0, group, tx, true);
            ctx.writeAndFlush(StompFrame.error("内部错误: " + e.getMessage(), null));
        }
    }

    /** 脚本完成后的回发（请求-应答 或 发布订阅）。 */
    private void sendReply(ChannelHandlerContext ctx, StompFrame frame,
                           String destination, MqResponseContext response) {
        String replyTo = frame.getHeader("reply-to");
        if (replyTo != null) {
            StompFrame reply = StompFrame.message(replyTo, nextMessageId(), response.getResponseBytes());
            // 先铺脚本响应头，再**最后**回显 correlation-id —— 否则脚本设的 correlation-id 会覆盖回显值
            response.getHeaders().forEach(reply::setHeader);
            String correlationId = frame.getHeader("correlation-id");
            if (correlationId != null) {
                reply.setHeader("correlation-id", correlationId);
            }
            // STOMP 1.2 的 MESSAGE 须带 subscription：用**本连接**对 reply-to 目的地的订阅 id（若有）
            Map<String, Sub> replySubs = subscriptions.get(replyTo);
            if (replySubs != null) {
                replySubs.values().stream()
                    .filter(s -> s.channel() == ctx.channel())
                    .findFirst()
                    .ifPresent(s -> reply.setHeader("subscription", s.id()));
            }
            ctx.writeAndFlush(reply);
        } else {
            // 无 reply-to：**逐个订阅者**投递——STOMP 1.2 的 MESSAGE 须带**该订阅者自己的** subscription id，
            // 并带上脚本设的响应头（此前广播同一帧、既无 subscription 也少了逐订阅者语义）。
            // 精确订阅 + 通配订阅（M-1，如 /queue/*）合并投递；同一订阅不重复（按订阅键去重）。
            Map<String, Sub> subs = subscribersFor(destination);
            if (!subs.isEmpty()) {
                String messageId = nextMessageId();
                subs.values().forEach(sub -> {
                    if (!sub.channel().isActive()) {
                        return;
                    }
                    StompFrame pub = StompFrame.message(destination, messageId, response.getResponseBytes());
                    pub.setHeader("subscription", sub.id());
                    response.getHeaders().forEach(pub::setHeader);
                    sub.channel().writeAndFlush(pub);
                });
            }
        }
    }

    /** 命中 destination 的全部订阅：精确表直查 + Ant 通配模式（含 *、**）逐个匹配合并。
     *  订阅表键即 SUBSCRIBE 的 destination 原文，通配模式与精确键天然共存，退订/断连清理全自动复用。 */
    private Map<String, Sub> subscribersFor(String destination) {
        Map<String, Sub> exact = subscriptions.get(destination);
        if (!hasWildcardPattern()) {
            return exact != null ? exact : Map.of();
        }
        Map<String, Sub> merged = exact != null ? new LinkedHashMap<>(exact) : new LinkedHashMap<>();
        subscriptions.forEach((pattern, subs) -> {
            if (!isWildcardPattern(pattern) || !antMatch(pattern, destination)) {
                return;
            }
            subs.forEach(merged::putIfAbsent);   // 精确订阅优先，同键不覆盖
        });
        return merged;
    }

    /** 进程内是否存在任何通配订阅（无则走纯精确查表的快路径——大多数场景零通配）。 */
    private boolean hasWildcardPattern() {
        return subscriptions.keySet().stream().anyMatch(MqServerHandler::isWildcardPattern);
    }

    /** 是否 Ant 通配模式（含 * 或 **）。 */
    private static boolean isWildcardPattern(String s) {
        return s.indexOf('*') >= 0 || s.indexOf('?') >= 0;
    }

    /** Ant 风格匹配：* 单段、** 跨段、? 单字符（M-1，订阅端通配；SEND 交易路由仍精确匹配）。 */
    static boolean antMatch(String pattern, String dest) {
        String[] p = pattern.split("/");
        String[] d = dest.split("/");
        return antMatchSeg(p, 0, d, 0);
    }

    private static boolean antMatchSeg(String[] p, int pi, String[] d, int di) {
        while (pi < p.length) {
            String seg = p[pi];
            if ("**".equals(seg)) {
                // ** 在末尾：吃掉剩余所有段
                if (pi == p.length - 1) {
                    return true;
                }
                for (int k = di; k <= d.length; k++) {
                    if (antMatchSeg(p, pi + 1, d, k)) {
                        return true;
                    }
                }
                return false;
            }
            if (di >= d.length) {
                return false;
            }
            if (!segMatch(seg, d[di])) {
                return false;
            }
            pi++;
            di++;
        }
        return di == d.length;
    }

    /** 单段内匹配：* 任意字符序列、? 单字符（段已按 / 切好，不含 /）。 */
    private static final String REGEX_SPECIAL = "\\.[]{}()*+?^$|";

    private static boolean segMatch(String pattern, String s) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            switch (c) {
                case '*' -> regex.append("[^/]*");
                case '?' -> regex.append("[^/]");
                default -> {
                    if (REGEX_SPECIAL.indexOf(c) >= 0) {
                        regex.append('\\');
                    }
                    regex.append(c);
                }
            }
        }
        return s.matches(regex.toString());
    }

    private static String nextMessageId() {
        return "msg-" + MSG_SEQ.incrementAndGet();
    }

    private void handleSubscribe(ChannelHandlerContext ctx, StompFrame frame) {
        String destination = frame.getHeader("destination");
        if (destination == null) {
            // 缺 destination：回 ERROR（别静默返回——带 receipt 的客户端会一直等确认、挂住）
            ctx.writeAndFlush(StompFrame.error("SUBSCRIBE 缺少 destination 头", null));
            return;
        }
        // 订阅键 = 连接标识 + '|' + 订阅 id（id 缺省时按连接标识兜底）
        String id = frame.getHeader("id");
        final String subId = (id != null && !id.isBlank()) ? id : chanId(ctx);
        final String key = chanId(ctx) + "|" + subId;
        // **在 compute 内改内表**：与退订/断连的 computeIfPresent 落在同一外层 bin 上、互斥。
        // 否则「先取内层 map 再 put」会与「拷贝内表并替换外层引用」竞态 → 新订阅写进已被替换的旧表、丢失。
        subscriptions.compute(destination, (k, m) -> {
            Map<String, Sub> next = m != null ? new ConcurrentHashMap<>(m) : new ConcurrentHashMap<>();
            next.put(key, new Sub(subId, ctx.channel()));
            return next;
        });
        String receipt = frame.getHeader("receipt");
        if (receipt != null) {
            ctx.writeAndFlush(StompFrame.receipt(receipt));
        }
        Map<String, Sub> subs = subscriptions.get(destination);
        log.debug("订阅: {} (id={}, {} 个订阅)", destination, subId, subs == null ? 0 : subs.size());
    }

    private void handleUnsubscribe(ChannelHandlerContext ctx, StompFrame frame) {
        String destination = frame.getHeader("destination");
        String id = frame.getHeader("id");
        String chanId = chanId(ctx);
        if (destination != null) {
            subscriptions.computeIfPresent(destination, (k, m) -> {
                // 内层仍是 **ConcurrentHashMap**（多连接的事件线程并发读写同一 destination 的订阅表）
                Map<String, Sub> next = new ConcurrentHashMap<>(m);
                if (id != null && !id.isBlank()) {
                    next.remove(chanId + "|" + id);            // 按订阅 id 退订（**本连接**）
                } else {
                    next.values().removeIf(s -> s.channel() == ctx.channel());
                }
                return next.isEmpty() ? null : next;           // 空表删键，避免目的地条目无限累积
            });
        } else if (id != null && !id.isBlank()) {
            // STOMP 1.2：UNSUBSCRIBE 可只带 id（无 destination）——遍历目的地删**本连接**的同 id 订阅
            String key = chanId + "|" + id;
            for (String dest : subscriptions.keySet()) {
                subscriptions.computeIfPresent(dest, (k, m) -> {
                    if (!m.containsKey(key)) {
                        return m;
                    }
                    Map<String, Sub> next = new ConcurrentHashMap<>(m);
                    next.remove(key);
                    return next.isEmpty() ? null : next;
                });
            }
        }
        String receipt = frame.getHeader("receipt");
        if (receipt != null) {
            ctx.writeAndFlush(StompFrame.receipt(receipt));
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        // 清理该连接的全部订阅（空表删键，避免目的地条目无限累积）
        subscriptions.keySet().forEach(dest ->
            subscriptions.computeIfPresent(dest, (k, m) -> {
                Map<String, Sub> next = new ConcurrentHashMap<>(m);
                next.values().removeIf(s -> s.channel() == ctx.channel());
                return next.isEmpty() ? null : next;
            }));
        super.channelInactive(ctx);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("MQ 处理器异常", cause);
        ctx.close();
    }
}
