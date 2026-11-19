package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.LinkedHashMap;
import java.util.Map;

/** 一行求值过程中的共享状态：已求值字段对本行后续字段可见（见 docs/11 §2）。 */
final class RowState {

    final String entity;
    final long rowIndex;
    final long globalIndex;
    final LinkedHashMap<String, Value> evaluated = new LinkedHashMap<>();
    final Map<String, String> params;
    final long runSeed;
    final RefResolver refResolver;
    final DictResolver dictResolver;
    final int depth;

    RowState(String entity, long rowIndex, long globalIndex, Map<String, String> params,
             long runSeed, RefResolver refResolver, DictResolver dictResolver, int depth) {
        this.entity = entity;
        this.rowIndex = rowIndex;
        this.globalIndex = globalIndex;
        this.params = params;
        this.runSeed = runSeed;
        this.refResolver = refResolver;
        this.dictResolver = dictResolver;
        this.depth = depth;
    }
}
