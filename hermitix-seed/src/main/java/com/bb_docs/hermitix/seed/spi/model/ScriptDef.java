package com.bb_docs.hermitix.seed.spi.model;

import java.util.List;

/** 造数脚本的声明部分（结构化，可供 GUI/Web 读取与微调）。 */
public record ScriptDef(String name, List<DictDef> dicts, List<EntityDef> entities) {

    public ScriptDef {
        dicts = List.copyOf(dicts);
        entities = List.copyOf(entities);
    }

    /** 无字典的便捷构造。 */
    public ScriptDef(String name, List<EntityDef> entities) {
        this(name, List.of(), entities);
    }
}
