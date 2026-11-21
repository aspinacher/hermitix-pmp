package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * 项目文档插件的公共小工具：**作用域判定**、文档类型白名单、树节点（父文档）校验。
 *
 * <p>文档分**三个作用域**（与便签墙同口径），由**路径**判定——路由层是唯一能对三者卡不同权限的抓手：</p>
 * <ul>
 *   <li>{@code /api/v1/me/docs…} → <b>个人</b>：只有本人（{@code doc_personal.user_id = 我}）；</li>
 *   <li>{@code …/project-docs…} → <b>当前项目</b>：本项目**各工作类型**的文档聚合，**只读**；</li>
 *   <li>其余 {@code …/docs…} → <b>当前工作类型</b>：当前项目 × 当前工作类型的团队文档。</li>
 * </ul>
 *
 * <p>个人文档**不写 {@code doc_scope}**，所以「当前项目」聚合天然看不到别人的个人文档；
 * 个人文档的 {@code doc_document.project_id} 存 <b>0</b>（个人无项目；主表该列是 not null，不改表）。</p>
 */
final class DocSupport {

    /** 支持的文档类型（与前端类型注册表一致）。 */
    static final Set<String> KINDS = Set.of("MARKDOWN", "TABLE", "MINDMAP", "SURVEY", "DRAW");

    /** 个人文档在 {@code doc_document.project_id} 上的哨兵值（个人无项目；该列 not null）。 */
    static final long NO_PROJECT = 0L;

    private DocSupport() {
    }

    /** 文档作用域。 */
    enum Scope { PERSONAL, TYPE, PROJECT }

    /** 本次请求的作用域（按路径判定）。 */
    static Scope scopeOf(ScriptContext ctx) {
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.contains("/project-docs")) {
            return Scope.PROJECT;
        }
        return path.contains("/me/docs") ? Scope.PERSONAL : Scope.TYPE;
    }

    /**
     * 作用域的**归属条件**：`from` 片段 + `where` 片段 + 参数。
     *
     * <p>返回的 `where` 里已含 {@code d.is_deleted = 0}，调用方在此基础上再拼关键词等条件。</p>
     */
    record Filter(String from, String where, List<Object> params) {

        /** 复制参数表（追加自己的条件前先拷一份，避免改到共享引用）。 */
        List<Object> newParams() {
            return new ArrayList<>(params);
        }
    }

    /** 按当前请求的作用域拼「文档 + 作用域 + 树节点 + 类型」的公共 from。 */
    static Filter filter(ScriptContext ctx) {
        Scope scope = scopeOf(ctx);
        String nodeJoin = ctx.sql("docs.nodeJoin");
        if (scope == Scope.PERSONAL) {
            long userId = currentUserId(ctx);
            return new Filter(
                    ctx.sql("docs.from.personal") + nodeJoin,
                    ctx.sql("docs.where.personal"),
                    Arrays.asList(userId));
        }
        // 个人文档不进工作类型 / 项目视图（它们没有 doc_scope 行，这里再显式排除一次，语义更直白）
        String personalExclusion = ctx.sql("docs.personalExclusion");
        if (scope == Scope.PROJECT) {
            return new Filter(
                    ctx.sql("docs.from.scope") + nodeJoin,
                    ctx.sql("docs.where.project") + personalExclusion,
                    Arrays.asList(ctx.requireProjectId()));
        }
        return new Filter(
                ctx.sql("docs.from.scope") + nodeJoin,
                ctx.sql("docs.where.type") + personalExclusion,
                Arrays.asList(ctx.requireProjectId(), ctx.requireWorkType()));
    }

    /** 文档类型：合法值白名单，非法回落 MARKDOWN。 */
    static String kind(Object raw) {
        String kind = raw == null ? null : raw.toString().trim().toUpperCase(java.util.Locale.ROOT);
        return kind != null && KINDS.contains(kind) ? kind : "MARKDOWN";
    }

    /** 数字或数字字符串转 Long，其它返回 null。 */
    static Long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.matches("-?\\d+") ? Long.parseLong(text) : null;
    }

    /** 当前登录用户 id；取不到返回 0。 */
    static long currentUserId(ScriptContext ctx) {
        Long userId = ctx.user == null ? null : asLong(ctx.user.get("userId"));
        return userId == null ? 0L : userId;
    }

    /**
     * 校验**父文档**：必须属于**本作用域**且未删，否则返回 null（视为顶层）。
     *
     * <p>作用域归属靠 {@link #belongsToScope}：个人看 owner，工作类型 / 项目看 `doc_scope`。
     * 个人文档不带 `doc_scope`，所以工作类型里挂不到个人文档下，反之亦然。</p>
     */
    static Long parentId(ScriptContext ctx, Object raw) {
        Long id = asLong(raw);
        if (id == null || id == 0L) {
            return null;
        }
        return belongsToScope(ctx, id) ? id : null;
    }

    /** 该文档是否属于**当前请求的作用域**（且未删）。 */
    static boolean belongsToScope(ScriptContext ctx, long docId) {
        Filter filter = filter(ctx);
        return ctx.db.one(ctx.sql("docs.select.idScope") + " " + filter.from() + " " + filter.where()
                + ctx.sql("docs.andId"), append(filter.params(), docId)) != null;
    }

    /** 在参数表末尾追加一个参数（不改原表）。 */
    static List<Object> append(List<Object> params, Object extra) {
        List<Object> next = new ArrayList<>(params);
        next.add(extra);
        return next;
    }

    /** 把父文档 id 挂进树表（新文档落位 / 移动用；已存在则重写一行）。同级取「当前最大序号 + 1」排在最后。 */
    static void linkNode(ScriptContext ctx, long documentId, Long parentId) {
        java.util.Map<String, Object> max = parentId == null
                ? ctx.db.one(ctx.sql("docs.node.maxOrderTop"))
                : ctx.db.one(ctx.sql("docs.node.maxOrder"), Arrays.asList(parentId));
        int order = max == null ? 0 : ((Number) max.get("next")).intValue();
        ctx.db.execute(ctx.sql("docs.node.deleteByDoc"), Arrays.asList(documentId));
        ctx.db.insert(ctx.sql("docs.node.insert"),
                Arrays.asList(documentId, parentId, order));
    }

    /**
     * 防止把文档挂到自己或自己的**后代**下（会成环、树渲染不出来）：沿 parent 链上溯判断。
     */
    static boolean isSelfOrDescendant(ScriptContext ctx, long ancestor, long candidate) {
        Long cursor = candidate;
        for (int guard = 0; cursor != null && guard < 200; guard++) {
            if (cursor == ancestor) {
                return true;
            }
            java.util.Map<String, Object> row = ctx.db.one(
                    ctx.sql("docs.node.parentOfDoc"), Arrays.asList(cursor));
            cursor = row == null ? null : asLong(row.get("parentId"));
        }
        return false;
    }
}
