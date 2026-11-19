package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_config} 行对象（record，读方向构造器映射——record 无 setter，
 * 写方向见 XML 的 {@code insert} 用 @Param 散参）。
 */
public record SystemConfigEntry(String key, String value) {
}
