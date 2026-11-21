package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 用户列表（`GET /api/v1/users`，需 `system:user:manage`）：分页 + 关键词；角色批量补齐。 */
public class UserList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("rbac.userList.where");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("rbac.userList.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("rbac.userList.list") + where + ctx.sql("rbac.userList.listOrder"),
                ctx.sql("rbac.userList.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> users = (List<Map<String, Object>>) page.get("list");
        attachRoles(ctx, users);
        return ctx.ok(page);
    }

    /** 给本页用户批量补上角色码与角色名（左连 sys_role，取不到名字时退回编码）。 */
    @SuppressWarnings("unchecked")
    private static void attachRoles(ScriptContext ctx, List<Map<String, Object>> users) {
        if (users == null || users.isEmpty()) {
            return;
        }
        List<Object> ids = new ArrayList<>();
        StringBuilder marks = new StringBuilder();
        for (Map<String, Object> user : users) {
            ids.add(user.get("id"));
            if (marks.length() > 0) {
                marks.append(", ");
            }
            marks.append('?');
        }
        List<Map<String, Object>> links = ctx.db.list(
                ctx.sql("rbac.userList.roles") + marks + ctx.sql("rbac.userList.rolesTail"),
                ids);
        Map<Object, List<Map<String, Object>>> byUser = new LinkedHashMap<>();
        for (Map<String, Object> link : links) {
            byUser.computeIfAbsent(link.get("userId"), ignored -> new ArrayList<>()).add(link);
        }
        for (Map<String, Object> row : users) {
            List<Map<String, Object>> mine = byUser.getOrDefault(row.get("id"), List.of());
            row.put("enabled", RbacSupport.truthy(row.get("enabled")));
            List<Object> roleCodes = new ArrayList<>();
            List<Object> roleNames = new ArrayList<>();
            for (Map<String, Object> link : mine) {
                roleCodes.add(link.get("roleCode"));
                roleNames.add(link.get("roleName") == null ? link.get("roleCode") : link.get("roleName"));
            }
            row.put("roles", roleCodes);
            row.put("roleNames", roleNames);
        }
    }
}
