package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.LinkedHashMap;
import java.util.Map;

/** 单条规则求值结果：哪条规则、严格度、是否通过。 */
public final class Violation {

    public final String ruleCode;
    public final String type;
    public final String target;
    public final String predicate;
    public final String strictness; // WARN | BLOCK
    public final String message;
    public final String docUrl;
    public final boolean passed;

    public Violation(String ruleCode, String type, String target, String predicate,
                     String strictness, String message, String docUrl, boolean passed) {
        this.ruleCode = ruleCode;
        this.type = type;
        this.target = target;
        this.predicate = predicate;
        this.strictness = strictness;
        this.message = message;
        this.docUrl = docUrl;
        this.passed = passed;
    }

    /** 是否构成「阻断」：严格度为 BLOCK 且未通过。 */
    public boolean isBlock() {
        return "BLOCK".equalsIgnoreCase(strictness) && !passed;
    }

    /** 是否构成「告警」：严格度为 WARN 且未通过。 */
    public boolean isWarn() {
        return "WARN".equalsIgnoreCase(strictness) && !passed;
    }

    @Override
    public String toString() {
        return "Violation{ruleCode='" + ruleCode + "', type='" + type + "', target='" + target +
                "', predicate='" + predicate + "', strictness='" + strictness + "', passed=" + passed + "}";
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ruleCode", ruleCode);
        m.put("type", type);
        m.put("target", target);
        m.put("predicate", predicate);
        m.put("strictness", strictness);
        m.put("message", message);
        m.put("docUrl", docUrl);
        m.put("passed", passed);
        return m;
    }
}
