package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **制品分类目录**的增删改查（`/api/v1/artifact-categories`，S-224）。
 *
 * <p><b>为什么从配置项变成表</b>：此前合法分类由 {@code sys_config} 的
 * 此前合法分类由 {@code sys_config} 的 {@code artifact.categories} 裁定（历史），能<b>加</b>（改配置文本）却<b>不能管</b>：
 * 增删改没有界面、排序与说明没有载体、「这一类允许什么扩展名」无处可配。
 * 用户要的是「分类需要支持自定义」⇒ 数据化成表并给它一个管理界面。</p>
 *
 * <p><b>code 是稳定键</b>：{@code artifact.category} 存它、{@code PerfEngineHandler} 写
 * {@code ENGINE}、挡板表单比较 {@code MOCK}——它<b>不该随显示名变化而变</b>。
 * 故：改显示名随意，<b>改 code 要连带改引用方</b>（故直接拒绝，要换 code 请删了重建）。</p>
 *
 * <p><b>删除的约束</b>：① 内置分类不可删；② <b>还有制品在用时不可删</b>——
 * 那些制品会变成「没有归属分类」的孤儿（界面上归到哪都不对）。
 * 比外键的「置空 / 级联」更合业务语义。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
public class ArtifactCategoryHandler implements ApiHandler {


    /** 分类 code 的合法形态：大写字母 / 数字 / 下划线 / 连字符。 */
    private static final java.util.regex.Pattern CODE_PATTERN =
            java.util.regex.Pattern.compile("\\A[A-Z][A-Z0-9_-]{0,31}\\z");

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        // **幂等种子**：表里没有内置四类时按配置键补种（配置取不到就用内置默认）。
        // 放在读路径上——这样**第一次打开页面就有数据**，不必先做别的动作。

        if ("GET".equals(method)) {
            return ctx.ok(ctx.db.list(ctx.sql("artifact.category.list"), List.of()));
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return save(ctx);
    }

    /**
     * 增 / 改（按 id 有无分）。
     *
     * <p><b>code 改了要连带处理</b>：它是稳定键，被制品与其它域引用着。
     * 改 code 会让那些引用<b>静默失效</b>（引用的地方找不到分类了）——
     * 故：<b>已有 id 时不允许改 code</b>（要换 code 就删了重建），改其它字段随意。</p>
     */
    private Object save(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        Long id = idOf(body.get("id"));
        String code = text(body.get("code"));
        String name = text(body.get("name"));
        String description = text(body.get("description"));
        String icon = text(body.get("icon"));
        String extensions = text(body.get("extensions"));
        boolean downloadable = body.get("downloadable") == null
                || truthy(body.get("downloadable"));
        Integer sortOrder = body.get("sortOrder") instanceof Number
                ? ((Number) body.get("sortOrder")).intValue() : 0;

        if (code == null || !CODE_PATTERN.matcher(code).matches()) {
            return ctx.error(1001, "分类 id 只能是大写字母 / 数字 / 下划线 / 连字符（如 ENGINE、MOCK、DB-SCRIPT）");
        }
        if (name == null) {
            return ctx.error(1001, "分类名称不能为空");
        }

        if (id != null) {
            Map<String, Object> existing = ctx.db.one(ctx.sql("artifact.category.get"), Arrays.asList(id));
            if (existing == null) {
                return ctx.error(1004, "分类不存在");
            }
            String existingCode = String.valueOf(existing.get("code"));
            if (!existingCode.equals(code)) {
                return ctx.error(1001, "分类 id（" + existingCode + "）不能改——它被制品与其它域引用着；"
                        + "要换 id 请删了重建");
            }
            ctx.db.execute(ctx.sql("artifact.category.update"), Arrays.asList(
                    name, description, icon, extensions, downloadable ? 1 : 0, sortOrder, ctx.now(), id));
            return ctx.ok(ctx.db.one(ctx.sql("artifact.category.get"), Arrays.asList(id)));
        }

        // 查重：同 code 已存在（未删） → 1005（**不静默覆盖**）
        if (ctx.db.one(ctx.sql("artifact.category.countCode"), Arrays.asList(code, 0L)) != null) {
            return ctx.error(1005, "分类 id 已存在：" + code);
        }
        long newId = ctx.db.insert(ctx.sql("artifact.category.insert"), Arrays.asList(
                code, name, description, icon, extensions, downloadable ? 1 : 0, 0, sortOrder,
                ctx.now(), ctx.now()));
        return ctx.ok(ctx.db.one(ctx.sql("artifact.category.get"), Arrays.asList(newId)));
    }

    /**
     * 删一个分类。
     *
     * <p><b>还有制品在用也不许删</b>（S-275 起无「内置不可删」——所有分类用户可自主增删）——
     * 那些制品会变成「没有归属分类」的孤儿。</p>
     */
    private Object remove(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> existing = ctx.db.one(ctx.sql("artifact.category.get"), Arrays.asList(id));
        if (existing == null) {
            return ctx.error(1004, "分类不存在");
        }
        String code = String.valueOf(existing.get("code"));
        Map<String, Object> used = ctx.db.one(ctx.sql("artifact.category.countArtifacts"),
                Arrays.asList(code));
        if (used != null && used.get("c") instanceof Number n && n.longValue() > 0) {
            return ctx.error(1005, "还有 " + n.longValue() + " 个制品在这个分类下，"
                    + "先把它们移到别的分类或删掉：" + code);
        }
        ctx.db.execute(ctx.sql("artifact.category.delete"), Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("deleted", true, "id", id));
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

    private static boolean truthy(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        return value != null && ("1".equals(value.toString())
                || "true".equalsIgnoreCase(value.toString()));
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }
}
