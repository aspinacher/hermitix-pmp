package com.bb_docs.hermitix.orbit.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 计划的公共小工具：关联用例在库里是逗号分隔字符串、对外是数组 + 计数。 */
final class PlanSupport {

    private PlanSupport() {
    }

    /** 布尔归一化：布尔 / 数字（非 0）/ `"true"` / `"1"` 为真。 */
    static boolean truthy(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        return value != null && ("true".equalsIgnoreCase(value.toString()) || "1".equals(value.toString()));
    }

    /** 数组 → 逗号分隔字符串（非数组原样/转字符串）。 */
    static String joinCaseIds(Object ids) {
        if (ids instanceof List) {
            StringBuilder joined = new StringBuilder();
            for (Object id : (List<?>) ids) {
                if (joined.length() > 0) {
                    joined.append(',');
                }
                joined.append(id);
            }
            return joined.toString();
        }
        return ids == null ? null : ids.toString();
    }

    /** 把库里逗号分隔的 case_ids 还原成前端要的 caseIds 数组与 caseCount。 */
    static void decorate(Map<String, Object> row) {
        List<Long> ids = new ArrayList<>();
        Object raw = row.get("caseIds");
        if (raw != null && !raw.toString().isEmpty()) {
            for (String part : raw.toString().split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    ids.add(Long.parseLong(trimmed));
                }
            }
        }
        row.put("caseIds", ids);
        row.put("caseCount", ids.size());
    }

    /**
     * 排期缺省（甘特图/WBS 用）：`startDate` 缺省取创建日期，`endDate` 缺省取 `startDate + 7 天`。
     *
     * <p>只有列表查询会 join `plan_schedule` 并带上 `startDate`/`endDate`；未设过排期时才填缺省。</p>
     */
    static void fillSchedule(Map<String, Object> row) {
        Object start = row.get("startDate");
        if (start == null || start.toString().isEmpty()) {
            Object create = row.get("createTime");
            String date = create != null && create.toString().length() >= 10
                    ? create.toString().substring(0, 10) : java.time.LocalDate.now().toString();
            row.put("startDate", date);
            start = date;
        }
        Object end = row.get("endDate");
        if (end == null || end.toString().isEmpty()) {
            try {
                row.put("endDate", java.time.LocalDate.parse(start.toString()).plusDays(7).toString());
            } catch (Exception ex) {
                row.put("endDate", start.toString());
            }
        }
    }
}
