package com.bb_docs.hermitix.orbit.store;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Param;

/**
 * sys_layout_scheme 映射；SQL 一律在 XML（同包 LayoutMapper.xml）。
 *
 * <p>读方向沿用 {@code data/LayoutStore} 的 Map 行形态（列别名与原 catalog 一致，
 * 调用方零改动）；insert 走可变载体 {@link LayoutSchemeInsert} 回填自增 id。</p>
 */
public interface LayoutMapper {

    List<Map<String, Object>> all();

    Map<String, Object> byId(long id);

    Map<String, Object> byCode(@Param("code") String code);

    Map<String, Object> defaultOf(@Param("scope") String scope, @Param("client") String client);

    Map<String, Object> defaultOfOwner(@Param("scope") String scope, @Param("client") String client,
                                       @Param("owner") String owner);

    int insert(LayoutSchemeInsert row);

    int update(@Param("id") long id, @Param("name") String name, @Param("payload") String payload,
               @Param("now") String now);

    int setDefault(@Param("flag") int flag, @Param("now") String now, @Param("id") long id);

    int clearDefaults(@Param("now") String now, @Param("scope") String scope,
                      @Param("client") String client, @Param("owner") String owner);

    int delete(long id);
}
