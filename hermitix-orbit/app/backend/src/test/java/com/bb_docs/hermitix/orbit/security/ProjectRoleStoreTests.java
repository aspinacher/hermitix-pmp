package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目角色 → 权限点 {@link ProjectRoleStore}：真 SQLite（内核 schema）+ 真 SQL 目录，直调 store。
 *
 * <p>钉四件事：空 / null 角色码**短路**；某角色的权限点**去重保序**、只取该角色；表缺失（老库还没跑到建表）
 * **按无授权处理**、不抛错；表里没行且没有清单兜底（registry 为 null）时也是空集。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ProjectRoleStoreTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.projectRolePermission.byRole")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("project-role-store-test");
        database = open(root);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_project_role_permission");
    }

    @Test
    void emptyOrNullCodeShortCircuits() {
        ProjectRoleStore store = new ProjectRoleStore(db);
        assertTrue(store.permissionsOf(null).isEmpty());
        assertTrue(store.permissionsOf("").isEmpty());
    }

    @Test
    void permissionsOfRoleAreScopedToThatRole() {
        grant("DEV", "board:view");
        grant("DEV", "board:edit");
        grant("QA", "board:view");

        ProjectRoleStore store = new ProjectRoleStore(db);
        assertEquals(Set.of("board:view", "board:edit"), store.permissionsOf("DEV"), "只取该角色的权限点");
        assertEquals(Set.of("board:view"), store.permissionsOf("QA"));
        assertTrue(store.permissionsOf("NOBODY").isEmpty(), "未知角色无授权");
    }

    @Test
    void emptyTableWithoutFallbackIsEmpty() {
        ProjectRoleStore store = new ProjectRoleStore(db);
        assertTrue(store.permissionsOf("DEV").isEmpty(), "表无行且无清单兜底 → 空");
    }

    @Test
    void missingTableYieldsEmptyWithoutThrowing() throws Exception {
        Database bare = open(TestTemp.dir("project-role-bare")); // 不跑内核 schema：没这张表
        try {
            ProjectRoleStore store = new ProjectRoleStore(new DataAccess(bare));
            assertTrue(store.permissionsOf("DEV").isEmpty(), "缺表按无授权处理，不抛错");
        } finally {
            bare.close();
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void grant(String role, String permission) {
        db.execute("insert into sys_project_role_permission (role_code, permission_code) values (?, ?)",
                List.of(role, permission));
    }

    private static Database open(Path root) {
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("db.sqlite").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        return new Database(config);
    }
}
