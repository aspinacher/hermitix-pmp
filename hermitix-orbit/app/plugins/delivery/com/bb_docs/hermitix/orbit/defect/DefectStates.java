package com.bb_docs.hermitix.orbit.defect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 缺陷状态机：当前状态 → 可流转目标（含按钮文案）。服务端唯一一份。 */
final class DefectStates {

    private DefectStates() {
    }

    static List<Map<String, String>> transitionsOf(String status) {
        List<Map<String, String>> result = new ArrayList<>();
        if ("NEW".equals(status)) {
            result.add(transition("ASSIGNED", "指派"));
        } else if ("ASSIGNED".equals(status)) {
            result.add(transition("FIXING", "开始修复"));
        } else if ("FIXING".equals(status)) {
            result.add(transition("VERIFIED", "提交验证"));
        } else if ("VERIFIED".equals(status)) {
            result.add(transition("CLOSED", "关闭"));
            result.add(transition("REOPENED", "重新打开"));
        } else if ("REOPENED".equals(status)) {
            result.add(transition("ASSIGNED", "重新指派"));
        }
        return result;
    }

    private static Map<String, String> transition(String targetStatus, String label) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("targetStatus", targetStatus);
        item.put("label", label);
        return item;
    }
}
