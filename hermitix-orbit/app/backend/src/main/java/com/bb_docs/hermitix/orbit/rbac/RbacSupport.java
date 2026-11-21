package com.bb_docs.hermitix.orbit.rbac;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.List;

/** rbac 的公共小工具：布尔归一化与「角色归属整体替换」。 */
final class RbacSupport {

    private RbacSupport() {
    }

    /** 库里的 0/1、true/false 统一成布尔。 */
    static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        return value instanceof Boolean ? (Boolean) value : ((Number) value).intValue() != 0;
    }

    /** 角色归属写入内核表 sys_user_role（先清后插，整体替换）。 */
    static void assignRoles(ScriptContext ctx, long userId, Object roles) {
        List<?> codes = roles instanceof List ? (List<?>) roles : List.of();
        ctx.db.execute(ctx.sql("rbac.userRole.deleteByUserId"), List.of(userId));
        java.util.LinkedHashSet<String> unique = new java.util.LinkedHashSet<>();
        for (Object code : codes) {
            if (code != null && !code.toString().isEmpty()) {
                unique.add(code.toString());
            }
        }
        for (String code : unique) {
            ctx.db.insert(ctx.sql("rbac.rbacSupport.insert"),
                    java.util.Arrays.asList(userId, code));
        }
    }
}
