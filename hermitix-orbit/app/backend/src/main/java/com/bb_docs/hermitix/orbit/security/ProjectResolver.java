package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「当前工作空间」解析：把请求 URL 里的**项目**与**工作类型**解析进请求上下文。
 *
 * <p>工作空间 = 被测系统 + 项目 + 工作类型。URL 形如
 * `/api/v1/projects/{projectSlug}/{workType}/cases`（只到项目级的接口则是
 * `/api/v1/projects/{projectSlug}/members`）。本类负责：</p>
 * <ol>
 *   <li>按 slug 取项目（`sys_project`，已软删的视为不存在）；</li>
 *   <li>校验**可见性**：PUBLIC 项目任意登录用户可访问；PRIVATE 项目必须是成员；ADMIN 不受限；</li>
 *   <li>识别第三段是否为**已知工作类型**（functional / performance / automation / security），是则作为 `workType`。</li>
 * </ol>
 *
 * <p>项目级接口一律要求登录，因此匿名访问直接按未认证拒绝。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public class ProjectResolver {

    /** 支持的工作类型（工作空间第三维的取值） */
    public static final List<String> WORK_TYPES =
            List.of("functional", "performance", "automation", "security", "frontend", "chaos", "replay", "precise");

    /** 非成员访问公开项目时的角色 */
    public static final String GUEST_ROLE = "GUEST";

    /** 项目路径前缀：`/api/v1/projects/{slug}` 之后可能再跟一段（工作类型或子资源） */
    private static final Pattern PREFIX = Pattern.compile("^/api/v1/projects/([^/]+)(?:/([^/]+))?");

    private final DataAccess data;

    public ProjectResolver(DataAccess data) {
        this.data = data;
    }

    /** 解析结果：`project` 非空即表示这是一次项目级请求。 */
    public static class Resolved {
        public Map<String, Object> project;
        public String workType;
    }

    /**
     * 解析路径中的项目 / 工作类型。
     *
     * @param path 请求路径
     * @param user 当前用户（项目级接口要求登录，null 视为未认证）
     * @return 解析结果；路径不属于项目级接口时返回 null
     * @throws ApiException 项目不存在（1004）/ 无权访问（1003）/ 未认证（1002）
     */
    public Resolved resolve(String path, Map<String, Object> user) {
        Matcher matcher = PREFIX.matcher(path == null ? "" : path);
        if (!matcher.find()) {
            return null;
        }
        String slug = matcher.group(1);
        if (slug == null || slug.isEmpty() || isWorkType(slug) || isWorkTypeFromTable(slug)) {
            return null;
        }
        if (user == null) {
            throw ApiException.unauthorized();
        }

        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.ProjectStore(data.database()).bySlug(slug);
        if (row == null) {
            throw ApiException.notFound("项目不存在：" + slug);
        }
        long projectId = ((Number) row.get("id")).longValue();

        boolean admin = user.get("roles") instanceof List
                && ((List<?>) user.get("roles")).contains(Authenticator.ADMIN_ROLE);
        String role = memberRole(projectId, user);
        if (role == null) {
            if (!admin && !"PUBLIC".equals(row.get("visibility"))) {
                throw ApiException.forbidden("无权访问该项目");
            }
            role = admin ? "MAINTAINER" : GUEST_ROLE;
        }
        row.put("role", role);

        Resolved resolved = new Resolved();
        resolved.project = row;
        resolved.workType = isWorkType(matcher.group(2)) || isWorkTypeFromTable(matcher.group(2))
                ? matcher.group(2) : null;
        return resolved;
    }

    /** 是否已知工作类型。 */
    public static boolean isWorkType(String value) {
        return value != null && WORK_TYPES.contains(value);
    }

    /**
     * 是否已知工作类型——**真源查表**（S-86 P0：sys_work_type 存在且 enabled）；
     * 表不可用（key 未装载 / 库异常）回落静态常量。兜底常量保持逐字一致，故两答案在 P0 恒等。
     */
    private boolean isWorkTypeFromTable(String value) {
        if (value == null) {
            return false;
        }
        try {
            Boolean enabled = com.bb_docs.hermitix.orbit.web.WorkTypes.isEnabled(data, value);
            return enabled != null ? enabled : isWorkType(value);
        } catch (RuntimeException unavailable) {
            return isWorkType(value);
        }
    }

    /** 用户在该项目的角色；不是成员返回 null。 */
    private String memberRole(long projectId, Map<String, Object> user) {
        Object userId = user.get("userId");
        if (userId == null) {
            return null;
        }
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.ProjectMemberStore(data.database())
                .role(projectId, ((Number) userId).longValue());
        return row == null ? null : (String) row.get("role");
    }
}
