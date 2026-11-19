package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 布局方案的**权限判定与取参**（从 {@link LayoutRoutes} 拆出，后者超出行数上限）。
 *
 * <p>这一族只回答两件事：「当前用户能不能读 / 写这个方案」与「请求里说的是哪个用户、哪个项目、
 * 哪个端」。判定口径集中在这一处，路由只管编排（catalog / active / 方案 CRUD）。</p>
 *
 * @author aspinacher
 * @since 2026-10-24
 */
final class LayoutSupport {

    private LayoutSupport() {
    }

    /** 读权限：方案只对**其归属方**与管理员可见（个人方案仅本人可见）。 */
    static void requireReadable(ScriptContext ctx, DataAccess data, Map<String, Object> scheme) {
        if (isAdmin(ctx)) {
            return;
        }
        String scope = String.valueOf(scheme.get("scope"));
        String owner = ownerOf(scheme);
        if (LayoutStore.SCOPE_USER.equals(scope) && owner != null && owner.equals("user:" + userId(ctx))) {
            return;
        }
        // 项目档：项目的维护者可读（他们能改，自然要能看）
        if (LayoutStore.SCOPE_PROJECT.equals(scope) && isProjectMaintainer(ctx, data, owner)) {
            return;
        }
        throw ApiException.forbidden("无权查看该布局方案");
    }

    /** 写权限：平台档与角色档要管理员；项目档要项目维护者；个人档仅本人。 */
    static void requireWritable(ScriptContext ctx, DataAccess data, String scope, String owner) {
        switch (scope) {
            case LayoutStore.SCOPE_PLATFORM, LayoutStore.SCOPE_ROLE -> {
                if (!isAdmin(ctx)) {
                    throw ApiException.forbidden("只有平台管理员可以维护平台级 / 角色级布局方案");
                }
            }
            case LayoutStore.SCOPE_PROJECT -> {
                // 判定对象是**方案归属的那个项目**，不是「当前上下文的项目」——
                // 布局端点不在 /projects/{slug}/… 路径下，ctx.project 恒为 null，
                // 沿用它会让项目档的方案谁也维护不了（09 §三 四档里最贴近上下文的一档成了死的）。
                if (!isAdmin(ctx) && !isProjectMaintainer(ctx, data, owner)) {
                    throw ApiException.forbidden("只有该项目的维护者或平台管理员可以维护项目级布局方案");
                }
            }
            default -> {
                if (!isAdmin(ctx) && (owner == null || !owner.equals("user:" + userId(ctx)))) {
                    throw ApiException.forbidden("个人布局方案只有本人可以修改");
                }
            }
        }
    }

    /** 方案归属标识（USER=本人、PROJECT=当前项目、ROLE=角色 code）。 */
    static String ownerOf(Map<String, Object> scheme) {
        return scheme.get("owner") == null ? null : scheme.get("owner").toString();
    }

    /**
     * 该用户是不是方案归属项目的维护者。
     *
     * @param owner 归属标识，形如 {@code project:3}
     */
    static boolean isProjectMaintainer(ScriptContext ctx, DataAccess data, String owner) {
        if (owner == null || !owner.startsWith("project:")) {
            return false;
        }
        Long projectId;
        try {
            projectId = Long.valueOf(owner.substring("project:".length()));
        } catch (NumberFormatException ex) {
            return false;
        }
        Object userId = ctx.user == null ? null : ctx.user.get("userId");
        if (!(userId instanceof Number)) {
            return false;
        }
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.ProjectMemberStore(data.database())
                .role(projectId, ((Number) userId).longValue());
        return row != null && "MAINTAINER".equals(row.get("role"));
    }

    static boolean isAdmin(ScriptContext ctx) {
        Object roles = ctx.user == null ? null : ctx.user.get("roles");
        return roles instanceof List && ((List<?>) roles).contains(com.bb_docs.hermitix.orbit.security.Authenticator.ADMIN_ROLE);
    }

    static Long userId(ScriptContext ctx) {
        if (ctx.user == null) {
            return null;
        }
        Object id = ctx.user.get("userId");
        return id instanceof Number ? ((Number) id).longValue() : null;
    }

    @SuppressWarnings("unchecked")
    static List<String> rolesOf(ScriptContext ctx) {
        Object roles = ctx.user == null ? null : ctx.user.get("roles");
        return roles instanceof List ? (List<String>) roles : List.of();
    }

    /**
     * 当前项目 id：取自**请求上下文**的项目，或请求参数 {@code ?project=slug} 指定的项目。
     *
     * <p><b>为什么要有 {@code ?project=}</b>：请求上下文里的项目只在 URL 形如
     * {@code /api/v1/projects/{slug}/…} 时才解析得出来，而布局端点是 {@code /api/v1/layout/…}
     * ——不带 slug，于是 {@code ctx.project} 永远是 null，**PROJECT 档的方案永远命中不了**。
     * 前端把当前工作空间的项目 slug 作为查询参数带上即可。</p>
     */
    static Long projectId(ScriptContext ctx, DataAccess data) {
        if (ctx.project != null) {
            Object id = ctx.project.get("id");
            if (id instanceof Number) {
                return ((Number) id).longValue();
            }
        }
        String slug = ctx.request.param("project");
        if (slug == null || slug.isEmpty()) {
            return null;
        }
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.ProjectStore(data.database()).bySlug(slug);
        if (row == null) {
            return null;
        }
        Object id = row.get("id");
        return id instanceof Number ? ((Number) id).longValue() : null;
    }

    /**
     * 当前项目里该用户的**项目角色**：取不到成员身份时回落——平台管理员视为项目维护者
     * （与 {@code ProjectResolver} 的口径一致）。
     */
    static String projectRoleOf(ScriptContext ctx, DataAccess data) {
        Long projectId = projectId(ctx, data);
        if (projectId == null) {
            return null;
        }
        Object userId = ctx.user == null ? null : ctx.user.get("userId");
        if (userId instanceof Number) {
            Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.ProjectMemberStore(data.database())
                    .role(projectId, ((Number) userId).longValue());
            if (row != null && row.get("role") != null) {
                return row.get("role").toString();
            }
        }
        return isAdmin(ctx) ? "MAINTAINER" : null;
    }
}
