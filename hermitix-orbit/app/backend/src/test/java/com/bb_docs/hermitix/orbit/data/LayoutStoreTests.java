package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link LayoutStore} 的**作用域回落与默认切换**（TD-1）：
 * `resolveActive` 的 PROJECT / ROLE 两档此前未覆盖（09 §三：USER > PROJECT > ROLE > PLATFORM）、
 * `clearDefault`、`seedBuiltinDefault` 的**已存在刷新**分支（出厂方案随版本演进要覆盖）
 * 与 `payloadOf(null)`。
 *
 * <p>真 SQLite + 真内核 SQL 目录（与 LayoutRoutes 测试同一套库形状，但只测 store 本身）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class LayoutStoreTests {

    private static Database database;
    private static LayoutStore store;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.layoutScheme.byId")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("layout-store-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("layout.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        store = new LayoutStore(database);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    private long insert(String code, String scope, String owner, String client, boolean isDefault) {
        return store.insert(code, "方案-" + code, client, scope, owner,
                "{\"kind\":\"" + code + "\"}", isDefault, false, "2026-11-12 00:00:00");
    }

    @Test
    void resolveActiveFallsBackProjectThenRoleThenPlatform() {
        // 四档各造一个 pc 默认
        insert("sch-user", LayoutStore.SCOPE_USER, "user:1", "pc", true);
        long projScheme = insert("sch-proj", LayoutStore.SCOPE_PROJECT, "project:7", "pc", true);
        insert("sch-role", LayoutStore.SCOPE_ROLE, "role:ADMIN", "pc", true);
        insert("sch-platform", LayoutStore.SCOPE_PLATFORM, null, "pc", true);
        // USER 最高
        assertEquals("sch-user", store.resolveActive(1L, List.of("ADMIN"), 7L, "pc").get("code"),
                "USER > 一切");
        // 无 USER ⇒ PROJECT（此前未覆盖的两档之一）
        assertEquals("sch-proj", store.resolveActive(null, List.of("ADMIN"), 7L, "pc").get("code"),
                "PROJECT 优先于 ROLE（09 §三：正在做的项目比岗位更贴近上下文）");
        // PROJECT 不命中 ⇒ 落到 ROLE（未覆盖分支）
        assertEquals("sch-role", store.resolveActive(null, List.of("ADMIN"), 8L, "pc").get("code"),
                "PROJECT 无默认 → ROLE");
        // 全不命中 ⇒ PLATFORM（兜底档）
        assertEquals("sch-platform", store.resolveActive(null, List.of("VIEWER"), null, "pc").get("code"),
                "ROLE 无默认 → PLATFORM");
        // 一档都没有（client 不存在）⇒ null
        assertNull(store.resolveActive(null, null, null, "mobile"), "client 无任何方案 → null");
    }

    @Test
    void clearDefaultRemovesScopeDefault() {
        long a = insert("def-a", LayoutStore.SCOPE_PROJECT, "project:9", "pc", true);
        store.setDefault(a, LayoutStore.SCOPE_PROJECT, "pc", "project:9", "2026-11-12 00:00:01");
        assertEquals("def-a", store.defaultOf(LayoutStore.SCOPE_PROJECT, "pc", "project:9").get("code"));
        store.clearDefault(a, "2026-11-12 00:00:02");
        assertNull(store.defaultOf(LayoutStore.SCOPE_PROJECT, "pc", "project:9"),
                "取消默认后取不到（S-248：byOwner 此前不过滤 is_default，非默认行也会被当生效方案——修前必红留档于本用例）");
        // 再设回来：清旧置新在同一事务
        long b = insert("def-b", LayoutStore.SCOPE_PROJECT, "project:9", "pc", false);
        store.setDefault(b, LayoutStore.SCOPE_PROJECT, "pc", "project:9", "2026-11-12 00:00:03");
        assertEquals("def-b", store.defaultOf(LayoutStore.SCOPE_PROJECT, "pc", "project:9").get("code"),
                "setDefault 清旧置新：每档有且只有一个默认");
    }

    @Test
    void seedBuiltinDefaultRefreshesPayloadWhenChanged() {
        String v1 = "{\"kind\":\"v1\"}";
        store.seedBuiltinDefault(v1, "2026-11-12 00:00:04");
        assertEquals(v1, store.payloadOf(store.byCode(LayoutStore.BUILTIN_DEFAULT_CODE)));
        // 同 payload 再种 ⇒ 不动（幂等，不产生第二行）
        store.seedBuiltinDefault(v1, "2026-11-12 00:00:05");
        assertEquals(1, store.all().stream().filter(r -> LayoutStore.BUILTIN_DEFAULT_CODE.equals(r.get("code"))).count());
        // payload 变了 ⇒ 刷新编排内容（出厂方案随版本演进）
        String v2 = "{\"kind\":\"v2\"}";
        store.seedBuiltinDefault(v2, "2026-11-12 00:00:06");
        assertEquals(v2, store.payloadOf(store.byCode(LayoutStore.BUILTIN_DEFAULT_CODE)),
                "已存在且 payload 不同 ⇒ 刷新");
    }

    @Test
    void payloadOfNullSafe() {
        assertNull(store.payloadOf(null), "null 方案 → null payload");
    }
}
