package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.DictDef;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import groovy.lang.Closure;

import java.util.ArrayList;
import java.util.List;

/** DSL 脚本构建器：收集脚本里声明的字典与实体。 */
public final class ScriptBuilder {

    private final List<DictDef> dicts = new ArrayList<>();
    private final List<EntityDef> entities = new ArrayList<>();

    public void dict(String name, Closure<?> body) {
        DictBuilder builder = new DictBuilder(name);
        body.setDelegate(builder);
        body.setResolveStrategy(Closure.DELEGATE_FIRST);
        body.call();
        dicts.add(builder.build());
    }

    public void dataset(String name, Closure<?> body) {
        EntityBuilder entity = new EntityBuilder(name);
        body.setDelegate(entity);
        body.setResolveStrategy(Closure.DELEGATE_FIRST);
        body.call();
        entities.add(entity.build());
    }

    public ScriptDef build(String scriptName) {
        return new ScriptDef(scriptName, dicts, entities);
    }
}
