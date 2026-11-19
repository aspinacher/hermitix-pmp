package com.bb_docs.hermitix.mock.server.base;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 故障注入规格（M05，《12-模拟完备性与多领域扩展方案》）：transaction.yaml 的 {@code fault:} 节。
 *
 * <pre>{@code
 * fault:
 *   every: 2            # 每 N 次请求触发 1 次（1 = 每次；缺省 1；<=0 视为未配置）
 *   http:               # HTTP 挡板读（与 response: 节**同构**：status/text/json/headers/delayMs）
 *     status: 503
 *     json: {code: "DOWN"}
 *   tcp:                # TCP 挡板读
 *     mode: disconnect  # disconnect（直接断连）| garbage（等长脏字节）| partial（只回前半）
 * }</pre>
 *
 * <p>设计要点：
 * <ul>
 *   <li>触发判定是**确定性**的（每 N 次 1 次，按请求顺序），不是随机概率——联调方要能
 *       断言「这一步会失败」，**可复现性优先**；随机百分比后补</li>
 *   <li>计数器随交易实例走：组热加载重建 Transaction 即重置（与组级状态语义一致）</li>
 *   <li>{@code http} 节存**原始 Map**（base 不依赖 http 包）：由 HttpServerHandler 交给
 *       {@code FixedResponse.fromConfig} 渲染——故障响应与声明式响应走**同一条写路径**</li>
 *   <li>解析失败整体禁用（返回 null，按无故障处理）——fail-safe 到正常行为，不fail到更糟</li>
 * </ul>
 */
public final class FaultSpec {

    private static final Logger log = LoggerFactory.getLogger(FaultSpec.class);

    /** 每 N 次触发 1 次；<=0 = 禁用。 */
    private final int every;
    /** {@code fault.http} 原始映射（交给 FixedResponse.fromConfig）；null = 本交易未配 HTTP 故障。 */
    private final Map<String, Object> httpCfg;
    /** {@code fault.tcp.mode}；disconnect / garbage / partial；null = 未配 TCP 故障。 */
    private final String tcpMode;
    private final AtomicLong counter = new AtomicLong();

    private FaultSpec(int every, Map<String, Object> httpCfg, String tcpMode) {
        this.every = every;
        this.httpCfg = httpCfg;
        this.tcpMode = tcpMode;
    }

    /**
     * 解析 {@code fault:} 节；无效（非映射 / every 非法）返回 null 并告警——**禁用而非猜测**。
     */
    @SuppressWarnings("unchecked")
    public static FaultSpec fromConfig(Object raw, String txName) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> m)) {
            log.warn("fault 配置非法（应为映射），忽略: {}", txName);
            return null;
        }
        int every = 1;
        Object ev = m.get("every");
        if (ev instanceof Number n) {
            every = n.intValue();
        } else if (ev != null) {
            try {
                every = Integer.parseInt(ev.toString().trim());
            } catch (NumberFormatException e) {
                log.warn("fault.every 非法，故障注入整体禁用: {} ({})", txName, ev);
                return null;
            }
        }

        Map<String, Object> httpCfg = null;
        if (m.get("http") instanceof Map<?, ?> hm) {
            httpCfg = (Map<String, Object>) hm;
        } else if (m.containsKey("http")) {
            log.warn("fault.http 配置非法（应为映射），忽略该节: {}", txName);
        }

        String tcpMode = null;
        if (m.get("tcp") instanceof Map<?, ?> tm) {
            Object mode = tm.get("mode");
            if (mode != null) {
                String s = mode.toString().trim();
                if ("disconnect".equals(s) || "garbage".equals(s) || "partial".equals(s)) {
                    tcpMode = s;
                } else {
                    log.warn("fault.tcp.mode 非法（应为 disconnect/garbage/partial），忽略该节: {} ({})", txName, s);
                }
            } else {
                log.warn("fault.tcp 缺 mode，忽略该节: {}", txName);
            }
        } else if (m.containsKey("tcp")) {
            log.warn("fault.tcp 配置非法（应为映射），忽略该节: {}", txName);
        }

        if (httpCfg == null && tcpMode == null) {
            log.warn("fault 节无有效的 http/tcp 子配置，整体忽略: {}", txName);
            return null;
        }
        return new FaultSpec(every, httpCfg, tcpMode);
    }

    /**
     * 触发判定（每请求调**一次**，调用方持有结果传入后续阶段）：确定性每 N 次 1 次。
     * {@code every<=0} 恒 false（禁用）；{@code every=1} 恒 true（每次）。
     */
    public boolean shouldFire() {
        if (every <= 0) {
            return false;
        }
        return counter.incrementAndGet() % every == 0;
    }

    /** {@code fault.http} 原始映射（handler 交给 FixedResponse.fromConfig）；null = 未配。 */
    public Map<String, Object> httpCfg() {
        return httpCfg;
    }

    /** {@code fault.tcp.mode}；null = 未配。 */
    public String tcpMode() {
        return tcpMode;
    }

    /**
     * TCP 破坏型注入：对**正常执行得到的响应载荷**做破坏（脚本仍执行——破坏的是写回内容）。
     *
     * <ul>
     *   <li>{@code garbage}：等长**确定性**脏字节（{@code 0xDE ^ i} 循环）——长度对、内容坏，
     *       模拟「下游回了解析不了的报文」</li>
     *   <li>{@code partial}：只回前一半（模拟半包/截断；0 长度仍为 0）</li>
     *   <li>未知模式：原样返回（解析期已告警；fail-safe 到正常响应）</li>
     * </ul>
     */
    public byte[] applyTcpBreak(byte[] normalPayload) {
        byte[] normal = normalPayload != null ? normalPayload : new byte[0];
        return switch (tcpMode == null ? "" : tcpMode) {
            case "garbage" -> {
                byte[] junk = new byte[normal.length];
                for (int i = 0; i < junk.length; i++) {
                    junk[i] = (byte) (0xDE ^ i);
                }
                yield junk;
            }
            case "partial" -> java.util.Arrays.copyOf(normal, normal.length / 2);
            default -> normal;
        };
    }
}
