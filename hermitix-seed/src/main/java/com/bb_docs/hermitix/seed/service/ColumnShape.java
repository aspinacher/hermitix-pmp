package com.bb_docs.hermitix.seed.service;

/**
 * 列的**字符类别**——形态判定的共同口径：空 / 纯数字 / 含高位字节 / 混合。
 *
 * <p>定长那条路按字节判（{@link DiffService}），分隔与表格两条路按字符判——
 * 后两者共用这一份，免得同一个词在两条路上算出两个答案，
 * 让用户怀疑「工具坏了」而不是「这两条路口径不同」。
 */
final class ColumnShape {

    static final int NONE = 0;
    static final int DIGITS = 1;
    static final int HIGH = 2;
    static final int MIXED = 3;

    private ColumnShape() {
    }

    /**
     * 整列形态（按整格判定而非逐字符：文本列里恰好有数字时不该判成数字列）。
     *
     * <p>空格与制表符不算内容（定长文件里的填充位不算形态）。
     */
    static int of(String cell) {
        if (cell == null || cell.isBlank()) {
            return NONE;
        }
        boolean anyHigh = false;
        boolean allDigits = true;
        for (int i = 0; i < cell.length(); i++) {
            char c = cell.charAt(i);
            if (c == ' ' || c == '\t') {
                continue;
            }
            if (c >= 0x80) {
                anyHigh = true;
                allDigits = false;
            } else if (c < '0' || c > '9') {
                allDigits = false;
            }
        }
        if (anyHigh) {
            return HIGH;
        }
        return allDigits ? DIGITS : MIXED;
    }
}
