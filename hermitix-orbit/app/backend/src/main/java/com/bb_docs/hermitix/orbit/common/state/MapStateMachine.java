package com.bb_docs.hermitix.orbit.common.state;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 以不可变邻接表实现的通用状态机；未知状态和终态均没有出边。 */
public final class MapStateMachine<S> implements StateMachine<S> {

    private final Map<S, List<Transition<S>>> transitions;

    public MapStateMachine(Map<S, List<Transition<S>>> transitions) {
        Map<S, List<Transition<S>>> copy = new LinkedHashMap<>();
        transitions.forEach((state, edges) -> copy.put(state, List.copyOf(edges)));
        this.transitions = Map.copyOf(copy);
    }

    @Override
    public List<Transition<S>> transitionsFrom(S state) {
        return state == null ? List.of() : transitions.getOrDefault(state, List.of());
    }
}
