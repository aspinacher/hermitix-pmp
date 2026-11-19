package com.bb_docs.hermitix.orbit.spec.automation;

import java.util.ArrayList;
import java.util.List;

/** 自动化脚本的公共小工具：标签在库里是逗号分隔字符串、对外是数组。 */
final class ScriptSupport {

    private ScriptSupport() {
    }

    /** 数组 → 逗号分隔字符串（非数组原样/转字符串）。 */
    static String joinTags(Object tags) {
        if (tags instanceof List) {
            StringBuilder joined = new StringBuilder();
            for (Object tag : (List<?>) tags) {
                if (joined.length() > 0) {
                    joined.append(',');
                }
                joined.append(tag);
            }
            return joined.toString();
        }
        return tags == null ? null : tags.toString();
    }

    /** 逗号分隔字符串 → 数组。 */
    static List<String> tagsToList(Object tags) {
        List<String> result = new ArrayList<>();
        if (tags == null || tags.toString().isEmpty()) {
            return result;
        }
        for (String tag : tags.toString().split(",")) {
            result.add(tag);
        }
        return result;
    }
}
