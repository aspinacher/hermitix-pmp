package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_menu_config} 覆盖行（record，读方向构造器映射）；
 * 菜单本体在插件清单里，这里只有平台级覆盖值。
 */
public record MenuOverride(String menuKey, String title, String icon, Integer orderIndex, Integer visible) {
}
