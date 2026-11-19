package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.ProjectConfigMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 项目级配置存取（`sys_project_config` 表：`project_id` + 键 → 值的字符串表）。
 *
 * <p>{@link SystemConfigStore} 的**项目维度**版本——同形，只是多一个 `project_id` 隔离。目前承载
 * 「项目级对象存储」（与全局共用 `storage.*` 键空间；**空值 = 该字段回落全局**）。
 * 加一项项目配置不必改表结构，因此项目存储页不需要为每个配置项改后端。</p>
 *
 * <p><b>P2 数据层迁移</b>：读写在 MyBatis mapper（`store/ProjectConfigMapper` + XML）之上。
 * 写入仍是「先 update、未命中再 insert」的 upsert；值为空串 / null 时**删除该项**（回到「未配置」）。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public class ProjectConfigStore {

    private final Database database;

    public ProjectConfigStore(Database database) {
        this.database = database;
    }

    /** 某项目的全部配置（键 → 值）。 */
    public Map<String, String> all(long projectId) {
        Map<String, String> result = new LinkedHashMap<>();
        try (SqlSession session = database.storeFactory().openSession(true)) {
            for (var entry : session.getMapper(ProjectConfigMapper.class).all(projectId)) {
                result.put(entry.key(), entry.value());
            }
        }
        return result;
    }

    /** 某项配置；不存在返回 null。 */
    public String get(long projectId, String key) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectConfigMapper.class).valueByKey(projectId, key);
        }
    }

    /** 写入单项（不存在则插入）；值为空串 / null 时**删除该项**。 */
    public void put(long projectId, String key, String value) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            ProjectConfigMapper mapper = session.getMapper(ProjectConfigMapper.class);
            if (value == null || value.isEmpty()) {
                mapper.delete(projectId, key);
                return;
            }
            if (mapper.updateValue(value, projectId, key) == 0) {
                mapper.insert(projectId, key, value);
            }
        }
    }

    /** 批量写入（只动传入的键）；空值即删除该项。 */
    public void putAll(long projectId, Map<String, String> values) {
        if (values == null) {
            return;
        }
        values.forEach((key, value) -> put(projectId, key, value));
    }
}
