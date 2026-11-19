package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_project_config} 行对象（record，读方向构造器映射）；
 * {@code project_id} 是隔离键，走 mapper 参数不进行对象。
 */
public record ProjectConfigEntry(String key, String value) {
}
