package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 项目文档 CRUD 家族（{@link DocCreate} / {@link DocUpdate} / {@link DocDelete} / {@link DocDetail} /
 * {@link DocList} / {@link DocTree}）：真 SQLite（插件 `doc_document` / `doc_scope` / `doc_personal` /
 * `doc_node` / `doc_meta`）+ 真 SQL 目录，直调 handler。
 *
 * <p>钉四件在数据库层看不出来的口径：作用域**由路径判定**——`/me/docs` 是个人（只有本人、无 doc_scope 行）、
 * `/project-docs` 是只读聚合（新建 / 改 / 删一律 1003）；树用 `doc_node` 表达（父文档 + 同级序号）；
 * 删文档要**把子文档上提一级**（否则父子都没了会「消失」）；移动**不能挂到自己或后代下**（成环）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DocsCrudTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static final long USER_ID = 7L;
    private static final String TYPE_PATH = "/api/v1/projects/1/docs";
    private static final String ME_PATH = "/api/v1/me/docs";
    private static final String PROJ_PATH = "/api/v1/projects/1/project-docs";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("docs.document.insert")) {
            SqlCatalog.loadText("docs", Files.readString(
                    Path.of("app/plugins/delivery/sql/docs/docs.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("docs-crud-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("docs.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V206__docs_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from doc_node");
        db.execute("delete from doc_meta");
        db.execute("delete from doc_scope");
        db.execute("delete from doc_personal");
        db.execute("delete from doc_share");
        db.execute("delete from doc_document");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createRejectsBlankTitleAndProjectReadonly() {
        assertEquals(1001, code(createIn(TYPE_PATH, "   ", null, null)), "空标题");
        assertEquals(1003, code(createIn(PROJ_PATH, "甲", null, null)), "只读聚合不许新建");
    }

    @Test
    void createInTypeScopeDefaultsKindAndWritesScope() {
        long id = create("甲", null, null);
        assertEquals("MARKDOWN", db.one("select kind from doc_meta where document_id = ?", List.of(id)).get("kind"),
                "类型缺省 MARKDOWN");
        assertEquals(TYPE, db.one("select work_type as w from doc_scope where document_id = ?", List.of(id)).get("w"),
                "工作类型归属");
        assertNull(db.one("select document_id from doc_personal where document_id = ?", List.of(id)),
                "团队文档不写个人归属");

        assertEquals("TABLE", db.one("select kind from doc_meta where document_id = ?",
                List.of(create("乙", "TABLE", null))).get("kind"), "显式类型");
        assertEquals("MARKDOWN", db.one("select kind from doc_meta where document_id = ?",
                List.of(create("丙", "NOPE", null))).get("kind"), "非法类型回落 MARKDOWN");
    }

    @Test
    void createPersonalDocOwnedByUserAndWithoutScope() {
        long id = createOk(ME_PATH, "我的笔记", "MINDMAP", null);
        assertEquals(USER_ID, ((Number) db.one("select user_id as u from doc_personal where document_id = ?",
                List.of(id)).get("u")).longValue(), "个人归属");
        assertEquals(0, ((Number) db.one("select project_id as p from doc_document where id = ?",
                List.of(id)).get("p")).intValue(), "个人文档 project_id 存 0");
        assertNull(db.one("select document_id from doc_scope where document_id = ?", List.of(id)),
                "个人文档不写 doc_scope");
    }

    // ── 详情与隔离 ───────────────────────────────────────────────────────

    @Test
    void detailIsScopedAndCarriesKindAndParent() {
        long parent = create("父", null, null);
        long child = create("子", "DRAW", parent);

        Map<String, Object> out = data(detail(TYPE_PATH, child));
        assertEquals("子", out.get("title"));
        assertEquals("DRAW", out.get("kind"));
        assertEquals(parent, ((Number) out.get("parentId")).longValue(), "带出父文档");

        assertEquals(1004, code(detail(ME_PATH, child)), "个人作用域取不到团队文档");
    }

    // ── 更新与移动 ───────────────────────────────────────────────────────

    @Test
    void updateChangesTitleKindAndMovesNode() {
        long a = create("甲", null, null);
        long b = create("乙", null, null);

        assertEquals(1004, code(update(TYPE_PATH, 999999L, body("改", null, null))), "改不存在的");
        assertEquals(1001, code(update(TYPE_PATH, a, body("  ", null, null))), "空标题");

        update(TYPE_PATH, a, body("甲改名", "SURVEY", b));
        Map<String, Object> row = db.one("select d.title, m.kind, n.parent_doc_id as p from doc_document d"
                + " join doc_meta m on m.document_id = d.id join doc_node n on n.document_id = d.id where d.id = ?",
                List.of(a));
        assertEquals("甲改名", row.get("title"));
        assertEquals("SURVEY", row.get("kind"));
        assertEquals(b, ((Number) row.get("p")).longValue(), "移到父文档下");
    }

    @Test
    void updateRejectsMoveIntoOwnDescendant() {
        long parent = create("父", null, null);
        long child = create("子", null, parent);

        assertEquals(1001, code(update(TYPE_PATH, parent, body("父", null, child))), "父挂到子下会成环");
        assertEquals(1001, code(update(TYPE_PATH, parent, body("父", null, parent))), "挂到自己下");
    }

    // ── 删除（子文档上提一级）────────────────────────────────────────────

    @Test
    void deleteSoftDeletesAndRehomesChildren() {
        long p = create("父", null, null);
        long c = create("子", null, p);
        long g = create("孙", null, c);

        assertEquals(1004, code(delete(TYPE_PATH, 999999L)), "删不存在的");
        assertEquals(true, data(delete(TYPE_PATH, c)).get("deleted"));

        assertEquals(1, ((Number) db.one("select is_deleted as d from doc_document where id = ?", List.of(c))
                .get("d")).intValue(), "软删");
        assertEquals(p, ((Number) db.one("select parent_doc_id as p from doc_node where document_id = ?",
                List.of(g)).get("p")).longValue(), "子文档上提到被删文档的父下");
        assertNull(db.one("select document_id from doc_node where document_id = ?", List.of(c)), "树节点行删掉");
    }

    // ── 列表 / 树 ───────────────────────────────────────────────────────

    @Test
    void listIsScopedWithKeywordAndKind() {
        create("登录文档", null, null);
        create("下单文档", null, null);
        create("表格式", "TABLE", null);
        createOk(ME_PATH, "个人文档", null, null);

        assertEquals(3, total(collect(TYPE_PATH, null, null)), "只本工作类型");
        assertEquals(1, total(collect(TYPE_PATH, Map.of("keyword", "登录"), null)), "按标题命中");
        assertEquals(1, total(collect(TYPE_PATH, Map.of("kind", "TABLE"), null)), "按类型过滤");
    }

    @Test
    void treeReturnsFlatRowsOrderedByNodeOrder() {
        long a = create("甲", null, null);
        long b = create("乙", null, null);
        long child = create("甲子", null, a);

        List<Map<String, Object>> rows = rows(tree(TYPE_PATH));
        assertEquals(3, rows.size());
        assertEquals(a, ((Number) rows.get(0).get("id")).longValue(), "按同级 order_index 排：顶层先建的在前");
        assertNull(find(rows, a).get("parentId"), "顶层无父");
        assertNull(find(rows, b).get("parentId"));
        assertEquals(a, ((Number) find(rows, child).get("parentId")).longValue(), "子带父 id");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> body(String title, String kind, Long parentId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        if (kind != null) {
            body.put("kind", kind);
        }
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        return body;
    }

    private static long create(String title, String kind, Long parentId) {
        return createOk(TYPE_PATH, title, kind, parentId);
    }

    private static long createOk(String path, String title, String kind, Long parentId) {
        return ((Number) data(createIn(path, title, kind, parentId)).get("id")).longValue();
    }

    private static Object createIn(String path, String title, String kind, Long parentId) {
        return new DocCreate().handle(ctx(path, "POST", null, null, body(title, kind, parentId)));
    }

    private static Object detail(String path, long id) {
        return new DocDetail().handle(ctx(path, "GET", idPath(id), null, null));
    }

    private static Object update(String path, long id, Map<String, Object> body) {
        return new DocUpdate().handle(ctx(path, "PUT", idPath(id), null, body));
    }

    private static Object delete(String path, long id) {
        return new DocDelete().handle(ctx(path, "DELETE", idPath(id), null, null));
    }

    private static Object collect(String path, Map<String, String> params, Map<String, Object> body) {
        return new DocList().handle(ctx(path, "GET", null, params, body));
    }

    private static Object tree(String path) {
        return new DocTree().handle(ctx(path, "GET", null, null, null));
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new HashMap<>();
        pathVars.put("id", String.valueOf(id));
        return pathVars;
    }

    private static ScriptContext ctx(String path, String method, Map<String, String> pathVars,
                                     Map<String, String> params, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", USER_ID);
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.params = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static Map<String, Object> find(List<Map<String, Object>> rows, long id) {
        for (Map<String, Object> row : rows) {
            if (((Number) row.get("id")).longValue() == id) {
                return row;
            }
        }
        throw new AssertionError("树里没有文档：" + id);
    }

    private static int total(Object raw) {
        return ((Number) data(raw).get("total")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) ((Map<String, Object>) raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
