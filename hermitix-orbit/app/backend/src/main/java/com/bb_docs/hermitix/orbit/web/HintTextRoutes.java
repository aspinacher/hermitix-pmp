package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **提示文本覆盖**（S-129，22 册）：管理员把界面提示语换成自己的话——键留代码、覆盖值进数据。
 *
 * <p>覆盖存独立表 {@code sys_text_override}（键×语言一行，22 册 §四），接口注册在内核
 * {@code /api/v1/system/hint-texts} 家族（22 册 §五）：写接口 {@code requireAdmin()}
 * （内核锚定 ADMIN 角色、不引权限码，对齐 {@code PUT /api/v1/system/config} 口径）；
 * bundle 读口**登录即可**——前端启动 / 路由切换拉全量覆盖包（带 version，供 If-None-Match 304 免载）。</p>
 *
 * <p>处理器做成**静态方法**（{@code SystemRoutes#dbCheck} 同款）：只依赖 {@code ctx}
 * （SQL 目录 / 数据访问 / 管理员判定），单测可不经宿主装配直接驱动（真 H2 范式）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
public final class HintTextRoutes {

    /** 覆盖文案长度上限（22 册 §二：防注入与误粘贴，纯文本 string）。 */
    static final int MAX_LENGTH = 5000;

    /** P1 语言恒 zh-CN（22 册 §六：S-87-P2 缺席照常）；locale 缺省用它，列一次到位。 */
    static final String DEFAULT_LOCALE = "zh-CN";

    private HintTextRoutes() {
    }

    /**
     * GET /api/v1/system/hint-texts：全量覆盖行（配置页列表）。
     *
     * <p>按方案（22 册 §三/§五）**回全量行**：页面 / 类别 / 关键词 / 仅看已覆盖的检索都在
     * 配置页前端过滤（选项由键目录聚合，键即元数据）——后端无键目录副本，拼不出「页面」维度。</p>
     */
    public static Map<String, Object> list(ScriptContext ctx) {
        ctx.requireAdmin();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", rows(ctx));
        return ctx.ok(payload);
    }

    /**
     * PUT /api/v1/system/hint-texts/{key}：行级覆盖保存（body {@code {locale, value}}）。
     *
     * <p>**空串禁存**（value 空 = 1001 拒绝，恢复默认走 DELETE）；超长（&gt;5000）同样拒绝。错误码按平台统一约定走信封 1001（ApiException.invalid），不另设 HTTP 400。
     * 同键同语言二次保存 = 更新不重复行（upsert 幂等）。</p>
     */
    public static Map<String, Object> upsert(ScriptContext ctx) {
        ctx.requireAdmin();
        String key = ctx.request.pathVar("key");
        if (key == null || key.isBlank()) {
            throw ApiException.invalid("文案键不能为空");
        }
        String locale = str(ctx.request.body().get("locale"));
        if (locale == null || locale.isBlank()) {
            locale = DEFAULT_LOCALE;
        }
        String value = str(ctx.request.body().get("value"));
        if (value == null || value.isBlank()) {
            throw ApiException.invalid("覆盖文案不能为空（恢复默认请用 DELETE）");
        }
        if (value.length() > MAX_LENGTH) {
            throw ApiException.invalid("覆盖文案超长（上限 " + MAX_LENGTH + " 字）");
        }
        String now = Timestamps.now();
        String by = ctx.user == null ? null : str(ctx.user.get("username"));
        ctx.db.execute(ctx.sql("kernel.textOverride.upsert"), List.of(key, locale, value, by, now));
        return ctx.ok(canonical(ctx.db.one(ctx.sql("kernel.textOverride.get"), List.of(key, locale))));
    }

    /**
     * DELETE /api/v1/system/hint-texts/{key}?locale=：恢复默认（= 删覆盖行）。
     *
     * <p>带 locale 精确删该语言；缺 locale 删该键**全部语言**（22 册 §五）。</p>
     */
    public static Map<String, Object> deleteByKey(ScriptContext ctx) {
        ctx.requireAdmin();
        String key = ctx.request.pathVar("key");
        if (key == null || key.isBlank()) {
            throw ApiException.invalid("文案键不能为空");
        }
        String locale = ctx.request.param("locale");
        int deleted = locale == null || locale.isBlank()
                ? ctx.db.execute(ctx.sql("kernel.textOverride.deleteByKey"), List.of(key))
                : ctx.db.execute(ctx.sql("kernel.textOverride.deleteByKeyAndLocale"), List.of(key, locale));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("deleted", deleted);
        return ctx.ok(payload);
    }

    /**
     * GET /api/v1/system/hint-texts/bundle：全量覆盖包（**登录即可**——前端启动 / 路由切换拉取）。
     *
     * <p>{@code {version, overrides:{键:{语言:值}}}}；{@code version} = {@code count@max(updated_at)}
     * （SQL 派生，不维护计数器，22 册 §三）。请求带 {@code If-None-Match} 且与当前 version 一致时回
     * **304**（无正文）——其他在线会话路由切换惰性 revalidate 免载。bundle 接口不可用时前端回落
     * 内置文案（失效模式，22 册 §六）。</p>
     */
    public static Object bundle(ScriptContext ctx) {
        String version = versionOf(ctx);
        String ifNoneMatch = ctx.request.header("If-None-Match");
        if (ifNoneMatch != null && ifNoneMatch.equals(version)) {
            return RawResponse.json(304, "");
        }
        Map<String, Object> overrides = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("kernel.textOverride.bundle"))) {
            String key = str(row.get("text_key"));
            String locale = str(row.get("locale"));
            @SuppressWarnings("unchecked")
            Map<String, Object> perKey = (Map<String, Object>) overrides.computeIfAbsent(key,
                    k -> new LinkedHashMap<String, Object>());
            perKey.put(locale, str(row.get("text_value")));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", version);
        payload.put("overrides", overrides);
        return ctx.ok(payload);
    }

    /**
     * GET /api/v1/system/hint-texts/export：全部覆盖行 + 导出时间戳（配置页「导出」= JSON 备份 / 评审物）。
     *
     * <p>按方案最简形态回**信封 JSON**（前端取 {@code data} 落盘成文件）——附件下载由前端完成，
     * 后端不再额外设响应头（{@code RawResponse} 不支持自定义头，22 册 §五「JSON 附件」的最简等价物）。</p>
     */
    public static Map<String, Object> exportRows(ScriptContext ctx) {
        ctx.requireAdmin();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rows", rows(ctx));
        payload.put("exportedAt", Timestamps.now());
        return ctx.ok(payload);
    }

    /** 当前覆盖包版本：{@code count@max(updated_at)}（kernel.textOverride.version 派生）。 */
    public static String versionOf(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("kernel.textOverride.version"));
        long count = row == null || row.get("count") == null ? 0 : ((Number) row.get("count")).longValue();
        Object max = row == null ? null : row.get("maxUpdatedAt");
        return count + "@" + Timestamps.canonical(max);
    }

    /**
     * 全量覆盖行（形状与 22 册 §五响应同构：key/locale/value/updatedBy/updatedAt）。
     *
     * <p>{@code updatedAt} 经 {@link Timestamps#canonical} 规范成平台时间格式
     * （datetime 列经 JDBC 回来是 LocalDateTime，直接序列化会带「T」——与全站展示口径不一致）。</p>
     */
    private static List<Map<String, Object>> rows(ScriptContext ctx) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("kernel.textOverride.list"));
        rows.forEach(HintTextRoutes::canonical);
        return rows;
    }

    /** 把行里的 updatedAt 规范成平台时间格式（就地改写；null 行按 null 返回）。 */
    private static Map<String, Object> canonical(Map<String, Object> row) {
        if (row != null) {
            row.put("updatedAt", Timestamps.canonical(row.get("updatedAt")));
        }
        return row;
    }

    /** 对象 → 字符串（null 安全）。 */
    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}