package com.bb_docs.hermitix.seed.spi.model;

import java.util.List;

/**
 * 输出声明：把某实体的行写到某个 Sink（定长文件 / 数据库 / Excel / PDF / 图片 …）。
 *
 * @param name    输出名
 * @param sink    输出端标识，如 {@code "fixed-file"} / {@code "jdbc"}
 * @param path    命名模板（相对 outputRoot，占位符见 docs/24 §9）
 * @param options 输出端配置（编码、分片、布局等）
 */
public record OutputDef(String name, String sink, String path, java.util.Map<String, Object> options) {

    public OutputDef {
        options = options == null ? java.util.Map.of() : java.util.Map.copyOf(options);
    }
}
