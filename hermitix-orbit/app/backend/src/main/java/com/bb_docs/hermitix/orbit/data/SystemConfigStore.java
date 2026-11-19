package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.SystemConfigMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 平台配置存取（`sys_config` 表：键 → 值的字符串表）。
 *
 * <p>加一项配置不必改表结构，因此「基础配置」页不需要为每个配置项改后端。</p>
 *
 * <p><b>P2 数据层迁移</b>：读写在 MyBatis mapper（`store/SystemConfigMapper` + XML，
 * record 走构造器映射）之上；写入仍是「先 update、未命中再 insert」的 upsert——
 * 两条语句各自自动提交，与迁移前同语义。{@link Database} 保留为池宿主与过渡期事务桥
 * （41 册 §3.2-3），构造签名不变、调用方零改动。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class SystemConfigStore {

    private final Database database;

    public SystemConfigStore(Database database) {
        this.database = database;
    }

    /** 全部配置（键 → 值）。 */
    public Map<String, String> all() {
        Map<String, String> result = new LinkedHashMap<>();
        try (SqlSession session = database.storeFactory().openSession(true)) {
            for (var entry : session.getMapper(SystemConfigMapper.class).all()) {
                result.put(entry.key(), entry.value());
            }
        }
        return result;
    }

    /** 单项配置；不存在返回 null。 */
    public String get(String key) {
        return get(key, null);
    }

    /** 单项配置；不存在返回 fallback。 */
    public String get(String key, String fallback) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            String value = session.getMapper(SystemConfigMapper.class).valueByKey(key);
            return value == null ? fallback : value;
        }
    }

    /** 写入单项（不存在则插入）。 */
    public void put(String key, String value) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            SystemConfigMapper mapper = session.getMapper(SystemConfigMapper.class);
            if (mapper.updateValue(value, key) == 0) {
                mapper.insert(key, value);
            }
        }
    }

    /** 批量写入（只动传入的键）。 */
    public void putAll(Map<String, String> values) {
        if (values == null) {
            return;
        }
        values.forEach(this::put);
    }
}
