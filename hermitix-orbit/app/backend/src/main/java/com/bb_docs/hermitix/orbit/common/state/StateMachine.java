package com.bb_docs.hermitix.orbit.common.state;

import java.util.List;

/** 通用有限状态机：只描述状态出边与动作文案，不绑定具体领域。 */
public sealed interface StateMachine<S> permits MapStateMachine {

    List<Transition<S>> transitionsFrom(S state);

    default boolean canTransition(S from, S target) {
        return transitionsFrom(from).stream().anyMatch(transition -> transition.target().equals(target));
    }

    record Transition<S>(S target, String label) {
    }
}
