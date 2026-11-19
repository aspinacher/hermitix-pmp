package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import groovy.lang.Closure;
import groovy.lang.Script;

/** 造数脚本基类：向脚本暴露 {@code dataset(...)} / {@code dict(...)} 声明方法（见 docs/24）。 */
public abstract class HermitScript extends Script {

    private final ScriptBuilder builder = new ScriptBuilder();
    private String scriptName = "未命名脚本";

    public void dict(String name, Closure<?> body) {
        builder.dict(name, body);
    }

    public void dataset(String name, Closure<?> body) {
        builder.dataset(name, body);
    }

    public void setScriptName(String scriptName) {
        this.scriptName = scriptName;
    }

    public ScriptDef toScriptDef() {
        return builder.build(scriptName);
    }
}
