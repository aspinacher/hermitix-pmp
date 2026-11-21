package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MemoryCacheStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 角色 → 权限点 {@link RolePermissionStore}：真 SQLite（rbac schema）+ 真 SQL 目录 + 真进程内缓存。
 *
 * <p>钉四件事：空 / null 角色**短路**（不读库也不回填）；多角色取**并集并去重、保序**；
 * 成功后**回填缓存**、未失效时不再读库；**读失败（多半没装 rbac）不缓存**——免得一次瞬时错误
 * 被缓存成两分钟的「无授权」。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class RolePermissionStoreTests {

    private static Database database;
    private static DataAccess db;
    private static MemoryCacheStore cache;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.rolePermission.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        database = open(newTempPath("role-permission-test"));
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/rbac/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        cache = new MemoryCacheStore();
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_role_permission");
        cache.evict(CacheStore.ROLE_PERMISSIONS_KEY);
    }

    @Test
    void emptyOrNullRolesShortCircuit() {
        RolePermissionStore store = store(db);
        assertTrue(store.permissionsOfRoles(null).isEmpty());
        assertTrue(store.permissionsOfRoles(List.of()).isEmpty());
        assertNull(cache.get(CacheStore.ROLE_PERMISSIONS_KEY), "空角色不读库也不回填缓存");
    }

    @Test
    void unionAcrossRolesDedupAndPreserveOrder() {
        grant("ROLE_A", "p1");
        grant("ROLE_A", "p2");
        grant("ROLE_B", "p2");
        grant("ROLE_B", "p3");

        Set<String> perms = store(db).permissionsOfRoles(List.of("ROLE_A", "ROLE_B", "ROLE_X"));
        assertEquals(List.of("p1", "p2", "p3"), new ArrayList<>(perms), "并集去重、保序、未知角色忽略");
        assertNotNull(cache.get(CacheStore.ROLE_PERMISSIONS_KEY), "读成功后回填缓存");
    }

    @Test
    void cacheServedUntilEvicted() {
        grant("ROLE_A", "p1");
        RolePermissionStore store = store(db);
        assertEquals(Set.of("p1"), store.permissionsOfRoles(List.of("ROLE_A")));

        grant("ROLE_A", "p2"); // 直接改库但未失效 → 仍读缓存
        assertEquals(Set.of("p1"), store.permissionsOfRoles(List.of("ROLE_A")), "未失效读到缓存旧值");

        cache.evict(CacheStore.ROLE_PERMISSIONS_KEY);
        assertEquals(Set.of("p1", "p2"), store.permissionsOfRoles(List.of("ROLE_A")), "失效后读到最新");
    }

    @Test
    void missingTableYieldsEmptyAndDoesNotCache() throws Exception {
        Database bare = open(newTempPath("role-permission-bare")); // 不跑 rbac schema：没有这张表
        try {
            RolePermissionStore store = store(new DataAccess(bare));
            assertTrue(store.permissionsOfRoles(List.of("ADMIN")).isEmpty(), "缺表按无授权处理");
            assertNull(cache.get(CacheStore.ROLE_PERMISSIONS_KEY), "读失败不缓存");
        } finally {
            bare.close();
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static RolePermissionStore store(DataAccess access) {
        return new RolePermissionStore(access, new ObjectMapper(), cache);
    }

    private static void grant(String role, String permission) {
        db.execute("insert into sys_role_permission (role_code, permission_code) values (?, ?)",
                List.of(role, permission));
    }

    private static Path newTempPath(String prefix) throws Exception {
        return TestTemp.dir(prefix);
    }

    private static Database open(Path root) {
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("db.sqlite").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        return new Database(config);
    }
}
