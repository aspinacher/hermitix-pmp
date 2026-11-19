package com.bb_docs.hermitix.seed.kernel;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 命名模板的取值上下文（见 docs/05 §2、docs/24 §9）。
 *
 * @param script 脚本名
 * @param entity 实体名
 * @param runId  运行标识
 * @param batch  批次名
 * @param now    运行时刻（冻结，保证同批一致）
 * @param seq    文件序号（分片时使用）
 * @param params 外部参数
 */
public record NamingVars(String script, String entity, String runId, String batch,
                         LocalDateTime now, long seq, Map<String, String> params,
                         Map<String, String> rowValues) {

    public NamingVars {
        params = params == null ? Map.of() : Map.copyOf(params);
        rowValues = rowValues == null ? Map.of() : Map.copyOf(rowValues);
    }

    /** 不含行内字段值的便捷构造（文件级命名）。 */
    public NamingVars(String script, String entity, String runId, String batch,
                      LocalDateTime now, long seq, Map<String, String> params) {
        this(script, entity, runId, batch, now, seq, params, Map.of());
    }
}
