package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.MenuConfigMapper;
import com.bb_docs.hermitix.orbit.store.MenuOverride;
import org.apache.ibatis.session.SqlSession;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 菜单配置（`sys_menu_config`）：对**清单贡献的菜单**做平台级微调——改名、换图标、调顺序、隐藏。
 *
 * <p>只存**覆盖值**：菜单本身仍在插件清单里（`menus`），因此删掉某行覆盖就回到清单默认，
 * 也不会出现「插件升级了菜单、库里还压着旧名字」的漂移。</p>
 *
 * <p><b>P2 数据层迁移</b>：读写在 MyBatis mapper（`store/MenuConfigMapper` + XML）之上；
 * 全量覆盖的「清空 + 写回」在一个 SqlSession 事务里手动 commit/rollback（规范 §5）。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class MenuConfigStore {

    private final Database database;

    public MenuConfigStore(Database database) {
        this.database = database;
    }

    /** 全部覆盖值：`菜单 key → {title, icon, orderIndex, visible}`。 */
    public Map<String, Map<String, Object>> all() {
        Map<String, Map<String, Object>> overrides = new LinkedHashMap<>();
        try (SqlSession session = database.storeFactory().openSession(true)) {
            for (MenuOverride row : session.getMapper(MenuConfigMapper.class).all()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", row.title());
                item.put("icon", row.icon());
                item.put("orderIndex", row.orderIndex());
                item.put("visible", row.visible());
                overrides.put(row.menuKey(), item);
            }
        }
        return overrides;
    }

    /**
     * 全量覆盖：先清空再按传入的菜单树写入（前端提交的就是整棵树）。
     *
     * <p>清空与写入必须在**同一事务**里，否则中途失败会留下「配置被清空但没写回」的状态
     * ——MyBatis 侧用 \`openSession(false) + commit/rollback\` 保证。</p>
     */
    public void replaceAll(List<Map<String, Object>> items) {
        List<Map<String, Object>> flat = flatten(items == null ? List.of() : items);
        try (SqlSession session = database.storeFactory().openSession(false)) {
            try {
                MenuConfigMapper mapper = session.getMapper(MenuConfigMapper.class);
                mapper.clear();
                for (Map<String, Object> item : flat) {
                    String key = (String) item.get("key");
                    if (key == null || key.isEmpty()) {
                        continue;
                    }
                    mapper.insert(key, (String) item.get("title"), (String) item.get("icon"),
                            asInt(item.get("order")), truthy(item.get("visible")) ? 1 : 0);
                }
                session.commit();
            } catch (RuntimeException ex) {
                session.rollback();
                throw ex;
            }
        }
    }

    /** 恢复默认：清掉全部覆盖值。 */
    public void reset() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(MenuConfigMapper.class).clear();
        }
    }

    /** 把菜单树摊平成一行一项（子菜单同样要能单独配置）。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> flatten(List<Map<String, Object>> items) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> item : items) {
            result.add(item);
            Object children = item.get("children");
            if (children instanceof List) {
                result.addAll(flatten((List<Map<String, Object>>) children));
            }
        }
        return result;
    }

    private static Integer asInt(Object value) {
        if (value == null) {
            return null;
        }
        return value instanceof Number ? ((Number) value).intValue() : Integer.parseInt(value.toString());
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return true;
        }
        return value instanceof Boolean ? (Boolean) value : ((Number) value).intValue() != 0;
    }
}
