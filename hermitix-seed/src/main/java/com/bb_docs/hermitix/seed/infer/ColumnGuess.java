package com.bb_docs.hermitix.seed.infer;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

/**
 * 单列的推断结果（见 docs/03 §5）：物理列 + 语义猜测 + 置信度 + 建议的生成器。
 *
 * @param semantic   语义猜测：日期 / 证件号 / 手机号 / 数字 / 文本
 * @param confidence 置信度 0..1（低置信度项应人工确认）
 * @param generator  建议的生成器类型（对应已实现的生成器）
 * @param params     建议的生成器参数片段（直接拼进草稿脚本）
 * @param note       备注（待人工确认项）
 */
public record ColumnGuess(ColumnSpec column, String semantic, double confidence,
                          String generator, String params, String note) {
}
