package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.ProjectMemberStore;
import com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /api/v1/me/projects} 的**筛选与排序**（S-48）。
 *
 * <p>钉住四件事，各自都是「不做就会静默给错结果」的点：</p>
 * <ul>
 *   <li><b>关键词四路匹配</b>：项目名 / slug / <b>系统名</b> / <b>系统 code</b>。切换器下拉显示
 *       「项目名（系统名）」，用户按系统名搜却搜不到，就是原来只匹配了前两路（真 bug）；</li>
 *   <li><b>状态过滤</b>：`status` 原来后端不认——传了也返回全量；</li>
 *   <li><b>排序白名单</b>：`sort` 只映射到固定 SQL 片段，<b>绝不把用户串拼进 order by</b>
 *       （那是注入口子）。故专门断言「不认识的 sort 回落默认，且不炸」；</li>
 *   <li><b>默认排序不变</b>：不传 `sort` 时与从前逐字一致（按系统、再按项目）——免得改一处坏一路。</li>
 * </ul>
 *
 * <p>为什么这条能纯单测：筛选全落在 SQL 上，给个内存 SQLite + 几行种子数据即可判定，
 * 不必起容器。`myProjects` 由 private 放宽为**包可见**（仅此一处、不改行为），供本测试直接调用。</p>
 *
 * @author aspinacher
 * @since 2026-11-04
 */
class MyProjectsFilterTests {

    private static Database database;
    private static DataAccess db;
    private static ProjectMemberRoutes ROUTES;

    @BeforeAll
    static void openDatabase() throws Exception {
        ROUTES = new ProjectMemberRoutes(new ProjectMemberStore(database));
        // 只在缺新键时加载（避免清掉别的测试已加载的目录，也顺带证明新键确实在 kernel.sql 里）
        if (!SqlCatalog.keys().contains("kernel.project.where.status")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("my-projects-filter-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("me.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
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

    /**
     * 两个系统 + 三个项目。系统名/系统 code 用中文与连字符，专为验「按系统名 / 系统 code 搜」；
     * 项目名用 ASCII，好让 order by name 的期望**不依赖中文的字节序**（那会随 collation 飘）。
     */
    @BeforeEach
    void seed() {
        db.execute("delete from sys_project");
        db.execute("delete from sys_system");
        db.execute("insert into sys_system (id, name, code, status) values (1, 'R3系统', 'R3', 'ACTIVE')");
        db.execute("insert into sys_system (id, name, code, status) values (2, 'E2E平台', 'E2E-SYS', 'ACTIVE')");
        project(1, 1, "alpha", "alpha-slug", "ACTIVE", "2026-01-01");
        project(2, 2, "bravo", "bravo-slug", "ARCHIVED", "2026-03-01");
        project(3, 1, "charlie", "charlie-slug", "ACTIVE", "2026-02-01");
    }

    private static void project(long id, long systemId, String name, String slug,
                                String status, String updateTime) {
        db.execute("insert into sys_project (id, system_id, name, slug, visibility, status, update_time) "
                        + "values (?, ?, ?, ?, 'PUBLIC', ?, ?)",
                List.of(id, systemId, name, slug, status, updateTime));
    }

    /** 平台管理员上下文（isAdmin=true → 不做可见性收敛，只看筛选本身）。 */
    private static ScriptContext ctx(String... kv) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", 1L);
        user.put("username", "admin");
        user.put("roles", List.of("ADMIN"));
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.path = "/api/v1/me/projects";
        for (int i = 0; i + 1 < kv.length; i += 2) {
            request.params.put(kv[i], kv[i + 1]);
        }
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static List<String> names(ScriptContext context) {
        Map<String, Object> envelope = (Map<String, Object>) ROUTES.myProjects(context);
        Map<String, Object> data = (Map<String, Object>) envelope.get("data");
        List<String> out = new ArrayList<>();
        for (Object row : (List<Object>) data.get("list")) {
            out.add(String.valueOf(((Map<String, Object>) row).get("name")));
        }
        return out;
    }

    private static Object total(ScriptContext context) {
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ((Map<String, Object>) ROUTES.myProjects(context)).get("data");
        return data.get("total");
    }

    // ---------- 关键词四路匹配 ----------

    @Test
    void keywordMatchesProjectNameAndSlug() {
        assertTrue(names(ctx("keyword", "alpha")).contains("alpha"), "按项目名搜应命中");
        assertEquals(List.of("bravo"), names(ctx("keyword", "bravo-slug")), "按 slug 搜应命中 bravo");
    }

    /** **真 bug 的那一路**：按系统名搜——原来后端不匹配系统名，用户按「下拉里显示的系统名」搜必然空。 */
    @Test
    void keywordMatchesSystemName() {
        assertEquals(List.of("alpha", "charlie"), names(ctx("keyword", "R3系统")),
                "按系统名搜应命中该系统下的两个项目（按默认序）");
        assertEquals(List.of("bravo"), names(ctx("keyword", "E2E平台")));
    }

    /** 「缺 code 检索」：系统 code 也要能搜到（改名后老用户按旧 code 仍找得到）。 */
    @Test
    void keywordMatchesSystemCode() {
        assertEquals(List.of("bravo"), names(ctx("keyword", "E2E-SYS")), "按系统 code 搜应命中");
    }

    @Test
    void keywordNoMatchReturnsEmpty() {
        assertEquals(List.of(), names(ctx("keyword", "查无此物")));
        assertEquals(0, ((Number) total(ctx("keyword", "查无此物"))).intValue(), "计数也要归零");
    }

    // ---------- 状态过滤 ----------

    @Test
    void statusFilterApplies() {
        assertEquals(List.of("alpha", "charlie"), names(ctx("status", "ACTIVE")), "只看 ACTIVE 应剩两个");
        assertEquals(List.of("bravo"), names(ctx("status", "ARCHIVED")));
        // 计数与列表同口径（用同一个 where），不是各算各的
        assertEquals(2, ((Number) total(ctx("status", "ACTIVE"))).intValue());
    }

    /** 关键词与状态**叠加**（AND）：关键词 `a` 三个项目名都含 → 命中 3 个，再叠 ARCHIVED 只剩 bravo。 */
    @Test
    void keywordAndStatusCombine() {
        assertEquals(List.of("alpha", "bravo", "charlie"), names(ctx("keyword", "a", "sort", "name")),
                "关键词 a 命中全部三个（按名排序）");
        assertEquals(List.of("bravo"), names(ctx("keyword", "a", "status", "ARCHIVED")),
                "叠加状态后只应剩 ARCHIVED 的 bravo——证明两条件是 AND 而非 OR");
    }

    // ---------- 排序白名单 ----------

    @Test
    void sortByName() {
        assertEquals(List.of("alpha", "bravo", "charlie"), names(ctx("sort", "name")));
    }

    @Test
    void sortByUpdatedDesc() {
        assertEquals(List.of("bravo", "charlie", "alpha"), names(ctx("sort", "updated")),
                "update_time 倒序：bravo(03) > charlie(02) > alpha(01)");
    }

    @Test
    void sortCreatedUsesCreateTime() {
        // create_time 未显式给 → 三行的 create_time 相同（默认序作为并列时的次序）；这里只验「认这个键、不炸」
        assertEquals(3, names(ctx("sort", "created")).size(), "sort=created 是白名单键（映射到固定片段）");
    }

    // ---------- 按系统过滤 ----------

    @Test
    void systemIdFilterApplies() {
        assertEquals(List.of("alpha", "charlie"), names(ctx("systemId", "1")), "只看系统 1 下的项目");
        assertEquals(List.of("bravo"), names(ctx("systemId", "2")));
        assertEquals(3, names(ctx()).size(), "不传 systemId → 不限系统");
        assertEquals(List.of(), names(ctx("systemId", "999")), "不存在的系统 → 空（不报错）");
    }

    /** **注入口子**：不认识的 sort 既不认、也不炸——回落默认序（按系统、再按项目）。 */
    @Test
    void unknownSortFallsBackToDefaultWithoutError() {
        assertEquals(List.of("alpha", "charlie", "bravo"), names(ctx("sort", "p.name; drop table")),
                "非法 sort 一律回落默认序（不得拼进 order by）");
        assertEquals(List.of("alpha", "charlie", "bravo"), names(ctx("sort", "1 DESC")),
                "数字注入同样被白名单挡下");
    }

    /** 不传 sort → 与旧行为逐字一致：按系统 id、再按项目 id（sys1 的 alpha/charlie 在前）。 */
    @Test
    void defaultOrderUnchanged() {
        assertEquals(List.of("alpha", "charlie", "bravo"), names(ctx()));
    }
}
