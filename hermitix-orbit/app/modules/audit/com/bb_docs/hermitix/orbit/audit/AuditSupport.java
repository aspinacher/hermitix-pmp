package com.bb_docs.hermitix.orbit.audit;

import java.util.List;

/** 审计插件的公共小工具。 */
final class AuditSupport {

    private AuditSupport() {
    }

    /** 库里的 0/1、true/false 统一成布尔。 */
    static boolean truthy(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return value instanceof Number && ((Number) value).intValue() != 0;
    }

    /** 模块：路径里 `/api/v1/<模块>/...` 的那一段（如 `/api/v1/audit-logs` → `audit-logs`）。 */
    static String moduleOf(String path) {
        List<String> parts = new java.util.ArrayList<>();
        for (String segment : (path == null ? "" : path).split("/")) {
            if (!segment.isEmpty()) {
                parts.add(segment);
            }
        }
        if (parts.size() >= 3) {
            return parts.get(2);
        }
        return parts.size() >= 2 ? parts.get(1) : null;
    }

    /** 动作：按 HTTP 方法给一个人话说法，便于在列表里一眼扫过。 */
    static String actionOf(String method) {
        if (method == null) {
            return null;
        }
        switch (method) {
            case "GET":
                return "查询";
            case "POST":
                return "新增";
            case "PUT":
            case "PATCH":
                return "修改";
            case "DELETE":
                return "删除";
            default:
                return method;
        }
    }
}
