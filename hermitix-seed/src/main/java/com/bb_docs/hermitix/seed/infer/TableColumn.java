package com.bb_docs.hermitix.seed.infer;

/**
 * 表格型样例（分隔文件 / Excel）的一列推断结果。
 *
 * @param name       字段名（有表头时取自表头，否则按语义命名）
 * @param semantic   语义猜测：日期 / 数字 / 小数 / 文本
 * @param confidence 置信度 0..1
 * @param generator  建议的生成器类型
 * @param params     建议的生成器参数片段（直接拼进草稿脚本）
 */
public record TableColumn(String name, String semantic, double confidence,
                          String generator, String params) {
}
