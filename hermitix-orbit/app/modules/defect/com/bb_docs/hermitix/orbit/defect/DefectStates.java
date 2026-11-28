package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.common.state.MapStateMachine;
import com.bb_docs.hermitix.orbit.common.state.StateMachine;
import com.bb_docs.hermitix.orbit.common.state.StateMachine.Transition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 缺陷状态机：当前状态 → 可流转目标（含按钮文案）。服务端唯一一份。 */
final class DefectStates {

    private static final StateMachine<String> MACHINE = new MapStateMachine<>(Map.of(
            "NEW", List.of(new Transition<>("ASSIGNED", "指派")),
            "ASSIGNED", List.of(new Transition<>("FIXING", "开始修复")),
            "FIXING", List.of(new Transition<>("VERIFIED", "提交验证")),
            "VERIFIED", List.of(new Transition<>("CLOSED", "关闭"), new Transition<>("REOPENED", "重新打开")),
            "REOPENED", List.of(new Transition<>("ASSIGNED", "重新指派"))));

    private DefectStates() {
    }

    static List<Map<String, String>> transitionsOf(String status) {
        return MACHINE.transitionsFrom(status).stream()
                .map(DefectStates::transition)
                .toList();
    }

    static boolean canTransition(String fromStatus, String targetStatus) {
        return MACHINE.canTransition(fromStatus, targetStatus);
    }

    private static Map<String, String> transition(Transition<String> transition) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("targetStatus", transition.target());
        item.put("label", transition.label());
        return item;
    }
}
