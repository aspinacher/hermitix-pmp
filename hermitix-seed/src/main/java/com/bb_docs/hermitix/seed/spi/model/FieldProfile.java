package com.bb_docs.hermitix.seed.spi.model;

/**
 * 反推得到的单字段画像（见 docs/03 §5）。
 *
 * @param confidence 置信度 0..1，低置信度项需人工确认
 */
public record FieldProfile(
        String name,
        FieldType type,
        int length,
        int scale,
        char pad,
        boolean rightAlign,
        String format,
        double confidence) {
}
