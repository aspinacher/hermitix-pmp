package com.bb_docs.hermitix.orbit.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **跨源访问（CORS）**：前后端**分离部署**时的第一道坎（S-232 P1）。
 *
 * <p><b>为什么需要</b>：前端产物独立发布后（nginx / CDN），页面在**另一个源**，
 * 浏览器会把发往后端的 XHR 一律拦下（同源策略）。今天同源，所以全仓**没有一行** CORS 代码——
 * 但分离部署是既定方向（用户 2026-11-09：「前后端能够完全分离部署」），故要补。</p>
 *
 * <p><b>要放行什么</b>：
 * <ul>
 *   <li>{@code Access-Control-Allow-Origin}：允许的来源（**逐个回显**，不用 {@code *}——
 *       {@code *} 不能与 {@code Allow-Credentials: true} 并用，而本平台的令牌走
 *       {@code Authorization} 头（**不是 Cookie**），但回显具体来源更可控、便于审计）；</li>
 *   <li>{@code Access-Control-Allow-Headers}：至少 {@code Authorization} 与 {@code Content-Type}
 *       ——前者是令牌，后者是 JSON / multipart；</li>
 *   <li>{@code Access-Control-Allow-Methods}：GET / POST / PUT / PATCH / DELETE / OPTIONS；</li>
 *   <li>{@code Access-Control-Max-Age}：预检结果缓存秒数（默认 600，减少预检往返）。</li>
 * </ul>
 *
 * <p><b>「允许哪些来源」从哪来</b>：环境变量 {@code CORS_ORIGINS}（逗号分隔，{@code *} = 全放行）
 * + {@code sys_config} 的 {@code cors.origins}（管理员可在基础配置里改）——
 * **平台默认 + 管理员可改**，与既有配置项口径一致（不硬编码）。</p>
 *
 * <p><b>预检（OPTIONS）</b>：浏览器在跨源发实际请求**之前**先发一个 {@code OPTIONS} 探路
 * （不带业务语义、只问「这个方法/头允许吗」）。它**不能进业务管线**——路由表里没有这条路径，
 * *进管线只会得到 404*，浏览器于是报「CORS 策略缺失」。故本类在**管线最前面**拦下并直接应答。</p>
 *
 * <p><b>不拦同源</b>：没有 {@code Origin} 头的（同源请求、curl、服务端调用）一律放过，
 * 不加任何 CORS 头——加了反而会让某些客户端困惑。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
public class CorsPolicy {

    private static final Logger log = LoggerFactory.getLogger(CorsPolicy.class);

    /** 允许的方法：覆盖本平台用到的全部动词。 */
    private static final String ALLOWED_METHODS = "GET, POST, PUT, PATCH, DELETE, OPTIONS";

    /** 允许的请求头：**令牌走 Authorization**（不是 Cookie），multipart 要 Content-Type。 */
    private static final String ALLOWED_HEADERS =
            "Authorization, Content-Type, X-Request-Id, Accept, Origin, X-Requested-With";

    /** 预检结果缓存秒数（默认 10 分钟：够用又不至于让改了配置长时间不生效）。 */
    private static final String MAX_AGE = "600";

    /** 允许的来源（规范化后的小写，不含协议尾斜杠）；空 = 不放行任何跨源。 */
    private final List<String> allowed;

    /** 是否全放行（{@code *}）。 */
    private final boolean allowAll;

    /**
     * **按需读取来源**的函数（配置改了即时生效）；为 null 时用构造时固定的 {@link #allowed}。
     *
     * <p>见 {@link #CorsPolicy(java.util.function.Supplier)} 的说明。</p>
     */
    private final java.util.function.Supplier<String> supplier;

    /**
     * @param origins 允许的来源列表（逗号分隔）；{@code *} 表示全放行；空 = 不放行跨源
     */
    public CorsPolicy(String origins) {
        this.supplier = null;
        this.allowAll = origins != null && origins.trim().equals("*");
        List<String> list = new ArrayList<>();
        if (origins != null && !allowAll) {
            for (String item : origins.split("[,，]")) {
                String value = normalize(item);
                if (!value.isEmpty()) {
                    list.add(value);
                }
            }
        }
        this.allowed = List.copyOf(list);
    }

    /**
     * 多个来源来源的**并集**（环境变量 + {@code sys_config}）。
     *
     * <p><b>为什么取并集</b>：部署时用环境变量定初值、运行期用配置项加——
     * **都只能加、不能收**（收紧要改环境变量或改配置项本身）。这是有意为之：
     * 「配置的两种来源」最常见的坑是**互相覆盖**（后写的把先写的顶掉），
     * 取并集则不会意外收紧。</p>
     */
    public static CorsPolicy merged(String... originLists) {
        List<String> all = new ArrayList<>();
        for (String origins : originLists) {
            if (origins == null || origins.isBlank()) {
                continue;
            }
            if (origins.trim().equals("*")) {
                return new CorsPolicy("*");
            }
            for (String item : origins.split("[,，]")) {
                String value = normalize(item);
                if (!value.isEmpty() && !all.contains(value)) {
                    all.add(value);
                }
            }
        }
        return new CorsPolicy(String.join(",", all));
    }

    /**
     * 多个来源的**并集**，但**每次调用都重读**（配置改了即时生效）。
     *
     * @param suppliers 各来源的读取函数
     */
    public static CorsPolicy mergedLive(java.util.function.Supplier<String>... suppliers) {
        return new CorsPolicy(() -> {
            List<String> all = new ArrayList<>();
            for (java.util.function.Supplier<String> supplier : suppliers) {
                String origins = supplier.get();
                if (origins == null || origins.isBlank()) {
                    continue;
                }
                if (origins.trim().equals("*")) {
                    return "*";
                }
                for (String item : origins.split("[,，]")) {
                    String value = normalize(item);
                    if (!value.isEmpty() && !all.contains(value)) {
                        all.add(value);
                    }
                }
            }
            return String.join(",", all);
        });
    }

    /**
     * 规范化来源：小写、去尾斜杠。
     *
     * <p><b>为什么小写</b>：浏览器的 {@code Origin} 头里主机名大小写不定，
     * 而来源比对必须**大小写不敏感**（主机名部分）——统一小写是最省事的做法。</p>
     */
    private static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    /**
     * 处理一个请求：写上 CORS 响应头；若它是**预检**，直接 204 应答（不进业务管线）。
     *
     * @param request 当前请求
     * @param sink 引擎无关响应写出面（写头用；预检时写空应答）
     * @return 是否**已应答**（预检 ⇒ true，调用方直接返回）
     */
    public boolean handle(ServerRequest request, HttpResponseSink sink) {
        String origin = request.header("origin");
        for (Map.Entry<String, String> header : headersFor(request.method, origin).entrySet()) {
            sink.putHeader(header.getKey(), header.getValue());
        }
        if (isPreflight(request.method) && origin != null && !origin.isBlank() && allows(origin)) {
            sink.setStatus(204);
            sink.write(true, java.nio.ByteBuffer.allocate(0), null, null);
            return true;
        }
        return false;
    }

    /**
     * 构造一个**按需读取来源**的策略（配置改了即时生效）。
     *
     * <p><b>为什么不构造时固定</b>：平台多数配置是**即时生效**的（各接口实时读 `sys_config`），
     * 而 CORS 若在启动时固定，管理员改完配置要重启才生效——与既有口径不一致，
     * 且「加了来源却没生效、看不出原因」很难排查。</p>
     *
     * @param originsSupplier 来源列表的读取函数（每次调用都重新读）
     */
    public CorsPolicy(java.util.function.Supplier<String> originsSupplier) {
        this.supplier = originsSupplier;
        this.allowed = List.of();
        this.allowAll = false;
    }

    /** 当前的允许来源（每次调用都重读 ⇒ 配置改动即时生效）。 */
    private List<String> currentAllowed() {
        if (supplier != null) {
            CorsPolicy current = new CorsPolicy(supplier.get());
            return current.allowed;
        }
        return allowed;
    }

    /** 当前是否全放行。 */
    private boolean currentAllowAll() {
        if (supplier != null) {
            return supplier.get() != null && supplier.get().trim().equals("*");
        }
        return allowAll;
    }

    /**
     * 这个来源允许吗？
     *
     * @param origin 浏览器发来的 {@code Origin} 头（空 = 同源请求，不受此限）
     */
    public boolean allows(String origin) {
        if (origin == null || origin.isBlank()) {
            return true;
        }
        if (currentAllowAll()) {
            return true;
        }
        return currentAllowed().contains(normalize(origin));
    }

    /**
     * 处理一个请求：**算出要写哪些 CORS 响应头**。
     *
     * <p><b>为什么只算不写</b>：Jetty 的 {@code Response} 是抽象类、构造要一整套 handler 链，
     * 单测里造不出来。而 CORS 的判定是**纯逻辑**（来源比对 + 头的内容）——
     * 把它与「往响应上写头」分开，逻辑就能直接测（CLAUDE.md 第 3 条：近似替身说明不了问题时，
     * 更好的做法是**让被测的那部分没有环境依赖**）。</p>
     *
     * @param method 请求方法
     * @param origin 浏览器发来的 {@code Origin} 头（空 = 同源请求）
     * @return 要写的头（空 = 不写任何 CORS 头）；**预检请求的判定见 {@link #isPreflight}**
     */
    public Map<String, String> headersFor(String method, String origin) {
        if (origin == null || origin.isBlank() || !allows(origin)) {
            // 不允许的来源：**不加 CORS 头**——浏览器自己会拦，加了反而像「允许」
            return Map.of();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Access-Control-Allow-Origin", origin);
        headers.put("Access-Control-Allow-Methods", ALLOWED_METHODS);
        headers.put("Access-Control-Allow-Headers", ALLOWED_HEADERS);
        headers.put("Access-Control-Max-Age", MAX_AGE);
        // 暴露响应头：前端要读 TID（X-Request-Id）——它不在默认可见的响应头里
        headers.put("Access-Control-Expose-Headers", "X-Request-Id");
        return headers;
    }

    /**
     * 这是**预检**请求吗？（浏览器在跨源发实际请求**之前**先发一个 OPTIONS 探路，
     * 只问「这个方法/头允许吗」，不带业务语义。）
     */
    public static boolean isPreflight(String method) {
        return "OPTIONS".equalsIgnoreCase(method);
    }

    /** 当前放行的来源数（供「系统状态」页展示，便于运维确认配置生效）。 */
    public int allowedCount() {
        return allowAll ? -1 : allowed.size();
    }

    /** 是否全放行（供诊断页展示）。 */
    public boolean isAllowAll() {
        return allowAll;
    }
}
