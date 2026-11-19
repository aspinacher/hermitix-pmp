package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **压测引擎清单**的增删改查（`/api/v1/perf-engines/catalog`，`engine:view` 读、
 * `engine:manage:platform` 写，S-222）。
 *
 * <p><b>它管什么</b>：一个**引擎类型**（jmeter / k6 / gatling / locust / 自定义）——
 * 「跑脚本用**哪种**压测工具」。与 {@code perf_engine_pack}（安装包）的分工：
 * 引擎是**类型**，包是**它的某个版本**（一个引擎多个包）。</p>
 *
 * <p><b>为什么从配置项变成表</b>：此前清单是 {@code sys_config} 的 {@code perf.engines}
 * 一串文本（{@code id|名称|格式|语言|扩展名|能力}，分号分隔）。用户要的是
 * 「**一个页面可以自定义添加压测引擎**」——配置键只能改文本，
 * <b>不能增删改</b>、不能带元数据（说明 / 排序）、也不能被外键引用。</p>
 *
 * <p><b>配置键怎么办</b>（S-285）：种子机制已移除——目录零预置（表空即空清单，用户自建），
 * 有就<b>不动</b>（用户的增删改优先）。这样老配置不失效，新引擎有地方存，
 * 而<b>真源只有一处</b>（表）。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
public class PerfEngineCatalog implements ApiHandler {


    /** 引擎 id（code）的合法形态：小写字母 / 数字 / 下划线 / 连字符。 */
    private static final java.util.regex.Pattern CODE_PATTERN =
            java.util.regex.Pattern.compile("\\A[a-z0-9][a-z0-9_-]{0,31}\\z");

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);

        if ("GET".equals(method)) {
            // 39 册 §三：清单按域过滤（?domain=PERF）；缺省＝全域（兼容旧调用与冒烟脚本）
            String domain = ctx.request.param("domain");
            return ctx.ok(ctx.db.list(ctx.sql("spec-performance.engine.registry.list"),
                    Arrays.asList(domain, domain)));
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return save(ctx);
    }

    /**
     * 增 / 改（按 id 有无分）。
     *
     * <p><b>为什么 code 改了要连带处理</b>：code 是<b>稳定键</b>——
     * {@code engine_pack.engine_code} 与场景的 {@code engine} 列都按它引用（S-306 起包在 engine_pack）。
     * 改 code 会让那些引用<b>静默失效</b>（引用的地方找不到引擎了）。
     * 故：<b>已有 id 时不允许改 code</b>（要换 code 就删了重建），改其它字段随意。</p>
     */
    private Object save(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        Long id = idOf(body.get("id"));
        String code = text(body.get("code"));
        String name = text(body.get("name"));
        String scriptFormat = text(body.get("scriptFormat"));
        String language = text(body.get("language"));
        String extension = text(body.get("extension"));
        String capabilities = text(body.get("capabilities"));
        String description = text(body.get("description"));
        Integer sortOrder = body.get("sortOrder") instanceof Number
                ? ((Number) body.get("sortOrder")).intValue() : 0;
        // 39 册 §三：域维度（开放词汇）；缺省 PERF——引擎管理页域选择器的默认域
        String domain = text(body.get("domain"));
        if (domain == null || domain.isBlank()) {
            domain = "PERF";
        }
        if (code == null || !CODE_PATTERN.matcher(code).matches()) {
            return ctx.error(1001, "引擎 id 只能是小写字母 / 数字 / 下划线 / 连字符（如 jmeter、k6、gatling-x）");
        }
        if (name == null) {
            return ctx.error(1001, "引擎名称不能为空");
        }
        if (scriptFormat == null) {
            return ctx.error(1001, "脚本格式不能为空（如 jmx、k6、js）——它决定编辑器按什么形态打开脚本");
        }
        // S-106：引擎对「测试单元」的自称（空 = 通用「测试单元」，前端回落）
        String unitNameRaw = text(body.get("unitName"));
        String unitName = unitNameRaw == null || unitNameRaw.isBlank() ? null : unitNameRaw;

        if (id != null) {
            Map<String, Object> existing = ctx.db.one(ctx.sql("spec-performance.engine.registry.get"),
                    Arrays.asList(id));
            if (existing == null) {
                return ctx.error(1004, "引擎不存在");
            }
            String existingCode = String.valueOf(existing.get("code"));
            if (!existingCode.equals(code)) {
                return ctx.error(1001, "引擎 id（" + existingCode + "）不能改——它已被安装包与场景引用；"
                        + "要换 id 请删了重建");
            }
            ctx.db.execute(ctx.sql("spec-performance.engine.registry.update"), Arrays.asList(
                    name, scriptFormat,
                    language == null ? "plaintext" : language,
                    extension == null ? "txt" : extension,
                    unitName, capabilities, description, sortOrder, ctx.now(), id));
            return ctx.ok(ctx.db.one(ctx.sql("spec-performance.engine.registry.get"), Arrays.asList(id)));
        }

        // 查重：同 code 已存在（未删） → 1005（**不静默覆盖**）
        if (ctx.db.one(ctx.sql("spec-performance.engine.registry.countCode"),
                Arrays.asList(domain, code, 0L)) != null) {
            return ctx.error(1005, "引擎 id 已存在：" + code);
        }
        // 引擎形态（39 册 §二）：不声明时回落 code 本身（与回填口径一致：kind=code）
        String kind = text(body.get("kind"));
        if (kind == null) {
            kind = code;
        }
        long newId = ctx.db.insert(ctx.sql("spec-performance.engine.registry.insert"), Arrays.asList(
                domain, code, name, kind, scriptFormat,
                language == null ? "plaintext" : language,
                extension == null ? "txt" : extension,
                unitName, capabilities, description, 0, sortOrder, ctx.now(), ctx.now()));
        return ctx.ok(ctx.db.one(ctx.sql("spec-performance.engine.registry.get"), Arrays.asList(newId)));
    }

    /**
     * 删一个引擎。
     *
     * <p><b>删除约束</b>（S-285 起无「内置不可删」）：名下有安装包时不可删——
     * 场景里引用 jmeter 的脚本就<b>静默失去引擎</b>。</p>
     *
     * <p><b>还有安装包在用也不许删</b>——那些包会变成「没有归属引擎」的孤儿，
     * 界面上再也筛不出来（用户以为删的是个空引擎，实际把一摞包变成了孤儿）。</p>
     */
    private Object remove(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> existing = ctx.db.one(ctx.sql("spec-performance.engine.registry.get"),
                Arrays.asList(id));
        if (existing == null) {
            return ctx.error(1004, "引擎不存在");
        }
        String code = String.valueOf(existing.get("code"));
        String domainCode = existing.get("domainCode") == null ? "PERF" : String.valueOf(existing.get("domainCode"));
        Map<String, Object> packs = ctx.db.one(ctx.sql("spec-performance.engine.registry.countPacks"),
                Arrays.asList(domainCode, code));
        if (packs != null && packs.get("c") instanceof Number n && n.longValue() > 0) {
            return ctx.error(1005, "还有安装包挂在该引擎下，先把包改挂到别的引擎或删掉：" + code);
        }
        ctx.db.execute(ctx.sql("spec-performance.engine.registry.delete"), Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("deleted", true, "id", id));
    }

    /** 能力列表 → 逗号分隔串。 */
    private static String joinCapabilities(List<?> list) {
        List<String> parts = new ArrayList<>();
        for (Object item : list) {
            parts.add(String.valueOf(item));
        }
        return String.join(",", parts);
    }

    private static Long idOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }
}
