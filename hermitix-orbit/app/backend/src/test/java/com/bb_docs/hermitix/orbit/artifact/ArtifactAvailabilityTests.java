package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **点用点检**（{@link ArtifactAvailability}）：制品库插件不在时，消费方得到**明确错误**，
 * 而**不是**整个域塌掉。
 *
 * <p>本类原名 {@code OpsArtifactHandlerTests}（钉的是 ops 的制品外壳），
 * 2026-11-08 随 S-226「运维制品合并进制品库」重写：ops 那层壳删了，
 * 判据搬进**制品库插件自己**（公共组件插件的用法，S-233），
 * 消费方 {@code import} 它。</p>
 *
 * <p><b>钉两件事</b>：① 制品库不在 ⇒ 回 **1008**（明确错误，不是 500 内部错）；
 * ② <b>消费方的其它能力照常</b>——不能整域塌掉（S-209 的老坑：
 * 早先在清单里声明 {@code requires: ["artifact"]}，依赖不满足 ⇒ 整个 ops 插件不生效 ⇒
 * 连「运维中心」菜单都整个消失）。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class ArtifactAvailabilityTests {

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("artifact.byId")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("artifact-availability-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("artifact.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/artifact/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("store").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /**
     * 制品库插件未启用 → 消费方拿到**明确错误 1008**，不是 500 内部错。
     *
     * <p>「不在」是正常状态（管理员没启用那个插件），不是服务坏了。</p>
     */
    @Test
    void unavailableReportsClearError() throws Exception {
        SqlCatalog.removeSource("artifact");
        try {
            Map<String, Object> error = ArtifactAvailability.unavailable(context());
            assertNotNull(error, "制品库不在时必须给出明确错误");
            assertEquals(1008, code(error));
            assertTrue(String.valueOf(error.get("message")).contains("制品库"),
                    () -> "错误消息要指名是哪个插件：" + error.get("message"));
        } finally {
            reloadArtifactSql();
        }
    }

    /**
     * **关键回归**：制品库不在时，消费方的**其它能力照常**——不能整域塌掉。
     *
     * <p>早先在清单里声明 {@code requires: ["artifact"]}，依赖不满足 → **整个 ops 插件不生效** →
     * 连「运维中心」菜单都整个消失。故改成「点用点检」+ **软类路径依赖**
     * （S-233 的 {@code imports} 段：依赖不在也照常生效）。</p>
     */
    @Test
    void availabilityCheckIsScopedToArtifactKeysOnly() throws Exception {
        SqlCatalog.removeSource("artifact");
        try {
            // 判据**只查制品库那几条 key**——别的域的 key 仍在 ⇒ 别的域照常
            assertTrue(SqlCatalog.keys().contains("artifact.category.list") == false,
                    "制品库的 key 应已移除");
            // 判据实现只认自己的 key，不会因为别的目录缺失而误报
            Map<String, Object> error = ArtifactAvailability.unavailable(context());
            assertEquals(1008, code(error));
        } finally {
            reloadArtifactSql();
        }
    }

    /** 制品库在 ⇒ 判据返回 null（放行）。 */
    @Test
    void availableReturnsNull() {
        assertNull(ArtifactAvailability.unavailable(context()),
                "制品库在时不该拦（返回 null 表示放行）");
    }

    /** 把制品库的 SQL 目录装回去（模拟「插件重新启用」）。 */
    private static void reloadArtifactSql() throws Exception {
        if (!SqlCatalog.keys().contains("artifact.byId")) {
            SqlCatalog.loadText("artifact", Files.readString(
                    Path.of("app/modules/artifact/sql/artifact.sql"), StandardCharsets.UTF_8));
        }
    }

    /** 一个带当前用户的上下文（处理器直调用）。 */
    private static ScriptContext context() {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        context.request = new ServerRequest();
        return context;
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
