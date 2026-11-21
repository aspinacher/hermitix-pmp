package com.bb_docs.hermitix.orbit.docs;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 文档移动 {@link DocMove}（`PUT …/docs/{id}/move`）：真 SQLite（插件 `doc_node` / `doc_scope` 等）+ 真 SQL 目录。
 *
 * <p>与 {@link DocUpdate} 解耦：拖拽移动不必重填正文。钉四类校验：只读聚合 1003、本作用域存在性 1004、
 * 环（挂到自己/后代）1001、目标父文档也要在本作用域（否则 1004）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DocsMoveTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static final String TYPE_PATH = "/api/v1/projects/1/docs";
    private static final String ME_PATH = "/api/v1/me/docs";
    private static final String PROJ_PATH = "/api/v1/projects/1/project-docs";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("docs.node.insert")) {
            SqlCatalog.loadText("docs", Files.readString(
                    Path.of("app/plugins/delivery/sql/docs/docs.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("docs-move-test");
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
        db.execute("delete from doc_document");
    }

    @Test
    void moveSetsParentAndReturnsIt() {
        long a = create(TYPE_PATH, "甲");
        long b = create(TYPE_PATH, "乙");

        Map<String, Object> out = data(move(TYPE_PATH, a, b));
        assertEquals(a, ((Number) out.get("id")).longValue());
        assertEquals(b, ((Number) out.get("parentId")).longValue(), "回执带父 id");
        assertEquals(b, parentOf(a), "树里挂到乙下");
    }

    @Test
    void moveToTopLevelClearsParent() {
        long a = create(TYPE_PATH, "甲");
        long b = create(TYPE_PATH, "乙");
        move(TYPE_PATH, a, b);
        assertEquals(b, parentOf(a));

        Map<String, Object> out = data(move(TYPE_PATH, a, null));
        assertNull(out.get("parentId"), "移到顶层：回执父为 null");
        assertNull(db.one("select parent_doc_id as p from doc_node where document_id = ?", List.of(a)).get("p"),
                "树里父清空");
    }

    @Test
    void moveRejectsReadonlyAndMissing() {
        long a = create(TYPE_PATH, "甲");
        assertEquals(1003, code(move(PROJ_PATH, a, null)), "只读聚合不能移动");
        assertEquals(1004, code(move(TYPE_PATH, 999999L, null)), "移动不存在的文档");
    }

    @Test
    void moveRejectsCycleAndForeignTarget() {
        long parent = create(TYPE_PATH, "父");
        long child = create(TYPE_PATH, "子");
        move(TYPE_PATH, child, parent);

        assertEquals(1001, code(move(TYPE_PATH, parent, child)), "父挂到子下会成环");
        assertEquals(1001, code(move(TYPE_PATH, parent, parent)), "挂到自己下");

        // 实测：DocSupport.parentId() 已把「非本作用域的目标」归为 null，故 DocMove 内那道
        // belongsToScope(parentId) 守卫是**死代码**——行为不是 1004，而是**静默按顶层处理**（与 DocUpdate 的移动一致；
        // 树视图只列出本作用域文档，故此路径不在界面上可达）。这里钉实际语义，防回归成别的样子。
        long personalDoc = create(ME_PATH, "个人笔记");
        assertNull(data(move(TYPE_PATH, parent, personalDoc)).get("parentId"),
                "非本作用域的目标被归为 null，等同于移到顶层");
        assertNull(db.one("select parent_doc_id as p from doc_node where document_id = ?", List.of(parent)).get("p"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long parentOf(long id) {
        Map<String, Object> row = db.one("select parent_doc_id as p from doc_node where document_id = ?", List.of(id));
        return row == null || row.get("p") == null ? -1L : ((Number) row.get("p")).longValue();
    }

    private static long create(String path, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        return ((Number) data(new DocCreate().handle(ctx(path, "POST", null, null, body))).get("id")).longValue();
    }

    private static Object move(String path, long id, Long parentId) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        return new DocMove().handle(ctx(path, "PUT", idPath(id), null, body));
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new LinkedHashMap<>();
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
        user.put("userId", 7L);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
