package com.bb_docs.hermitix.orbit.defect;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 转缺陷真 H2 测试：真来源表、真上传记录、真 SQL 目录和真事务。 */
class DefectConvertTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;
    private static final List<Published> PUBLISHED = new ArrayList<>();

    private record Published(String event, Map<String, Object> payload) {
    }

    @BeforeAll
    static void openDatabase() throws Exception {
        loadSql("defect", "defect.create.insert", "app/modules/defect/sql/defect/defect.sql");
        loadSql("kernel", "kernel.config.all", "app/backend/src/main/resources/db/sql/kernel.sql");
        loadSql("policy", "policy.profile.list", "app/backend/src/main/resources/modules/policy/sql/policy.sql");
        Path root = TestTemp.dir("defect-convert-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("defect.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        runScript("app/modules/defect/db/migration/V1__defect_init.sql");
        runScript("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql");
        runScript("app/backend/src/main/resources/modules/policy/db/migration/V1__init.sql");
        runScript("app/modules/delivery/db/migration/V204__testcase_init.sql");
        runScript("app/modules/lifecycle/db/migration/V3__lc_requirement.sql");
    }

    private static void loadSql(String plugin, String key, String path) throws Exception {
        if (!SqlCatalog.keys().contains(key)) {
            SqlCatalog.loadText(plugin, Files.readString(Path.of(path), StandardCharsets.UTF_8));
        }
    }

    private static void runScript(String path) throws Exception {
        database.runScript(Files.readString(Path.of(path), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        PUBLISHED.clear();
        db.execute("delete from m11_defect_attachment");
        db.execute("delete from m11_defect_link");
        db.execute("delete from m11_defect");
        db.execute("delete from test_case");
        db.execute("delete from lc_requirement");
        db.execute("delete from sys_upload");
    }

    @Test
    void caseConversionPrefillsAndPersistsLinkAndTokenAttachment() {
        long caseId = testCase("登录失败", "登录后返回 500", PROJECT, TYPE, 0);
        upload("tok-case", "error.log", "text/plain", 42L);

        Map<String, Object> created = data(convert("cases", caseId, new LinkedHashMap<>(Map.of(
                "assignee", "bob", "severity", "严重", "steps", "重新登录",
                "attachments", List.of("tok-case")))));
        long defectId = ((Number) created.get("id")).longValue();
        assertEquals("NEW", created.get("status"));

        Map<String, Object> defect = db.one("select title, description, assignee, severity, reporter"
                + " from m11_defect where id = ?", List.of(defectId));
        assertEquals("登录失败", defect.get("title"));
        assertEquals("登录后返回 500", defect.get("description"));
        assertEquals("bob", defect.get("assignee"));
        assertEquals("严重", defect.get("severity"));
        assertEquals("alice", defect.get("reporter"));

        Map<String, Object> link = db.one("select ref_type, ref_id from m11_defect_link where defect_id = ?",
                List.of(defectId));
        assertEquals("CASE", link.get("ref_type"));
        assertEquals(caseId, ((Number) link.get("ref_id")).longValue());
        Map<String, Object> attachment = db.one("select token, filename, content_type, size, uploader"
                + " from m11_defect_attachment where defect_id = ?", List.of(defectId));
        assertEquals("tok-case", attachment.get("token"));
        assertEquals("error.log", attachment.get("filename"));
        assertEquals("text/plain", attachment.get("content_type"));
        assertEquals(42L, ((Number) attachment.get("size")).longValue());
        assertEquals("alice", attachment.get("uploader"));
        assertTrue(PUBLISHED.stream().anyMatch(p -> p.event().equals("defect.changed")
                && p.payload().get("eventType").equals("CREATED")
                && ((Number) p.payload().get("defectId")).longValue() == defectId));
    }

    @Test
    void requirementConversionHonorsExplicitFieldsAndObjectAttachments() {
        long requirementId = requirement("REQ-1", "来源标题", "来源说明");
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("token", "legacy-token");
        attachment.put("filename", "legacy.txt");
        attachment.put("contentType", "text/plain");
        attachment.put("size", 8);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "显式标题");
        body.put("description", "显式说明");
        body.put("priority", "HIGH");
        body.put("attachments", List.of(attachment));

        long defectId = ((Number) data(convert("requirements", requirementId, body)).get("id")).longValue();
        Map<String, Object> defect = db.one("select title, description, priority from m11_defect where id = ?",
                List.of(defectId));
        assertEquals("显式标题", defect.get("title"));
        assertEquals("显式说明", defect.get("description"));
        assertEquals("HIGH", defect.get("priority"));
        Map<String, Object> link = db.one("select ref_type, ref_id from m11_defect_link where defect_id = ?",
                List.of(defectId));
        assertEquals("REQUIREMENT", link.get("ref_type"));
        assertEquals(requirementId, ((Number) link.get("ref_id")).longValue());
        assertEquals(1, db.count("select count(*) from m11_defect_attachment where defect_id = ? and token = 'legacy-token'",
                List.of(defectId)));
    }

    @Test
    void missingOrOutOfScopeSourcesReturnNotFoundWithoutWrites() {
        assertEquals(1004, code(convert("cases", 999999L, Map.of())));
        assertEquals(1004, code(convert("requirements", 999999L, Map.of())));
        long otherProjectCase = testCase("越界", "不可见", 2L, TYPE, 0);
        assertEquals(1004, code(convert("cases", otherProjectCase, Map.of())));
        long deletedCase = testCase("已删除", "不可见", PROJECT, TYPE, 1);
        assertEquals(1004, code(convert("cases", deletedCase, Map.of())));
        assertEquals(0, db.count("select count(*) from m11_defect"));
        assertEquals(0, db.count("select count(*) from m11_defect_link"));
    }

    @Test
    void missingUploadTokenReturnsNotFoundWithoutCreatingDefect() {
        long caseId = testCase("附件校验", "说明", PROJECT, TYPE, 0);
        assertEquals(1004, code(convert("cases", caseId, Map.of("attachments", List.of("not-uploaded")))));
        assertEquals(0, db.count("select count(*) from m11_defect"));
    }

    @Test
    void attachmentFailureRollsBackDefectAndLink() {
        long caseId = testCase("事务回滚", "附件列超长", PROJECT, TYPE, 0);
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("token", "x".repeat(65));
        attachment.put("filename", "too-long.txt");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("attachments", List.of(attachment));

        assertThrows(RuntimeException.class, () -> convert("cases", caseId, body));
        assertEquals(0, db.count("select count(*) from m11_defect"), "缺陷必须回滚");
        assertEquals(0, db.count("select count(*) from m11_defect_link"), "关联必须回滚");
        assertEquals(0, db.count("select count(*) from m11_defect_attachment"));
        assertNotNull(db.one("select id from test_case where id = ?", List.of(caseId)), "来源表只读且不受影响");
    }

    private static long testCase(String title, String description, long projectId, String workType, int deleted) {
        return db.insert("insert into test_case (project_id, work_type, name, description, is_deleted)"
                        + " values (?, ?, ?, ?, ?)",
                Arrays.asList(projectId, workType, title, description, deleted));
    }

    private static long requirement(String code, String title, String description) {
        return db.insert("insert into lc_requirement (project_id, code, title, description) values (?, ?, ?, ?)",
                Arrays.asList(PROJECT, code, title, description));
    }

    private static void upload(String token, String filename, String contentType, long size) {
        db.execute("insert into sys_upload (token, stored_key, filename, content_type, size, creator)"
                        + " values (?, ?, ?, ?, ?, 'alice')",
                Arrays.asList(token, "uploads/" + token, filename, contentType, size));
    }

    private static Object convert(String source, long sourceId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.project = new LinkedHashMap<>(Map.of("id", PROJECT));
        ctx.workType = TYPE;
        ctx.user = new LinkedHashMap<>(Map.of("userId", 9, "username", "alice"));
        ctx.events = (event, payload) -> PUBLISHED.add(new Published(event, payload));
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.path = "/api/v1/projects/pay/" + TYPE + "/" + source + "/" + sourceId + "/defects";
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(sourceId)));
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return new DefectConvert().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        return ((Number) ((Map<?, ?>) raw).get("code")).intValue();
    }
}
