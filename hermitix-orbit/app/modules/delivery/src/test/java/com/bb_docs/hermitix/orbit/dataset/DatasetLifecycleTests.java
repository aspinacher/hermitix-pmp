package com.bb_docs.hermitix.orbit.dataset;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.FileStore;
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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 领用 / 归还生命周期（16 册 §七 P1-2/3/4/5/6）：顺序领用 · 耗尽明确空 · 归还回 free ·
 * dirty 拒领 · UNIQUE 不重发 · BY_FIELD 匹配 · CAS 防双发 · 重导入升版清状态。
 *
 * @author aspinacher
 * @since 2026-11-13
 */
class DatasetLifecycleTests {

    private static final long PROJECT = 51L;
    private static final String WT = "performance";

    private static Database database;
    private static DataAccess db;
    private static FileStore store;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("dataset.list")) {
            SqlCatalog.loadText("dataset", Files.readString(
                    Path.of("app/modules/delivery/sql/dataset/dataset.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("dataset-lifecycle");
        PlatformConfig platform = new PlatformConfig();
        platform.dialect = "mysql";
        platform.databaseUrl = "jdbc:h2:" + root.resolve("ds.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(platform);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V205__dataset_init.sql"), StandardCharsets.UTF_8));
        store = new com.bb_docs.hermitix.orbit.data.LocalFileStore(root.resolve("blobs").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from dataset");
    }

    private ScriptContext ctx(String method, String path, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext c = new ScriptContext(db, store);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        c.project = project;
        c.workType = WT;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        c.request = request;
        return c;
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("id", String.valueOf(id));
        return p;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> claimed(Object envelope) {
        return (List<Map<String, Object>>) data(envelope).get("claimed");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private static String base64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** 建 + 导入 6 行用户表，返回数据集 id。 */
    private long seedDataset(String name, String strategy) {
        long id = ((Number) data(new DatasetHandler().handle(ctx("POST", null, null,
                Map.of("name", name, "takeStrategy", strategy)))).get("id")).longValue();
        String csv = "username,phone\n" +
                "user1,13800000001\nuser2,13800000002\nuser3,13800000003\n" +
                "user4,13800000004\nuser5,13800000005\nuser6,13800000006";
        new DatasetImport().handle(ctx("POST", null, idPath(id), Map.of("content", base64(csv))));
        return id;
    }

    /** 领用（路径后缀派发依赖 request.path——显式设；data 为 null 时打原始信封便于诊断）。 */
    private Object claimRows(long id, int rows, Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rows", rows);
        if (extra != null) {
            body.putAll(extra);
        }
        Object envelope = new DatasetHandler().handle(ctx("POST", "/api/v1/datasets/" + id + "/claim",
                idPath(id), body));
        if (data(envelope) == null) {
            System.out.println("DEBUG claim error envelope=" + envelope);
        }
        return envelope;
    }

    /** 归还。 */
    private Object releaseRows(long id, Map<String, Object> body) {
        return new DatasetHandler().handle(ctx("POST", "/api/v1/datasets/" + id + "/release",
                idPath(id), body));
    }

    @Test
    void claimSequentialMarksAndReturns() {
        long id = seedDataset("顺序池", "SEQUENTIAL");
        Map<String, Object> first = data(claimRows(id, 3, null));
        List<Map<String, Object>> got = claimed(claimRows(id, 1, null));
        assertEquals(1, got.size());
        assertEquals(3, ((Number) got.get(0).get("row")).intValue(), "首针 0-2 已领，第二针从 3 起");
        List<Map<String, Object>> got2 = claimed(claimRows(id, 2, null));
        assertEquals(2, got2.size());
        assertEquals(4, ((Number) got2.get(0).get("row")).intValue());
        assertEquals("user5", ((Map<String, String>) got2.get(0).get("values")).get("username"));
        assertFalse(Boolean.TRUE.equals(first.get("exhausted")));
    }

    @Test
    void claimExhaustedExplicit() {
        long id = seedDataset("耗尽池", "SEQUENTIAL");
        claimRows(id, 6, null);
        Object env = claimRows(id, 1, null);
        assertEquals(1001, code(env), "全部 consumed 后明确报「已领完」");
    }

    @Test
    void releaseFreesRows() {
        long id = seedDataset("归还池", "SEQUENTIAL");
        claimRows(id, 6, null);
        assertEquals(1001, code(claimRows(id, 1, null)));
        Map<String, Object> released = data(releaseRows(id, Map.of("rows", List.of(0, 1))));
        assertEquals(2, ((Number) released.get("released")).intValue());
        List<Map<String, Object>> again = claimed(claimRows(id, 2, null));
        assertEquals(0, ((Number) again.get(0).get("row")).intValue(), "归还的行回 free 可再领");
    }

    @Test
    void releaseDirtyBlocksReclaim() {
        long id = seedDataset("污染池", "SEQUENTIAL");
        claimRows(id, 2, null);
        releaseRows(id, Map.of("rows", List.of(0), "dirty", true));
        // 行 0 dirty、行 1 consumed：free 从 2 起
        List<Map<String, Object>> claim = claimed(claimRows(id, 2, null));
        assertEquals(2, ((Number) claim.get(0).get("row")).intValue(), "dirty 行 0 不参与领用");
        // all 释放＝复原语义（17 册 §一）：dirty 一并解除
        releaseRows(id, Map.of("all", true));
        List<Map<String, Object>> after = claimed(claimRows(id, 6, null));
        boolean row0 = after.stream().anyMatch(r -> ((Number) r.get("row")).intValue() == 0);
        assertTrue(row0, "复原后 dirty 解除，行 0 可再领");
    }

    @Test
    void uniqueNeverReemits() {
        long id = seedDataset("去重池", "UNIQUE");
        List<Map<String, Object>> first = claimed(claimRows(id, 2, null));
        assertEquals(0, ((Number) first.get(0).get("row")).intValue());
        releaseRows(id, Map.of("rows", List.of(0, 1)));
        List<Map<String, Object>> second = claimed(claimRows(id, 2, null));
        assertEquals(2, ((Number) second.get(0).get("row")).intValue(), "UNIQUE 跳过发过的 0/1");
        assertEquals(3, ((Number) second.get(1).get("row")).intValue());
    }

    @Test
    void byFieldMatchFilters() {
        long id = seedDataset("匹配池", "BY_FIELD");
        List<Map<String, Object>> got = claimed(claimRows(id, 1, Map.of("match", Map.of("username", "user3"))));
        assertEquals(1, got.size());
        assertEquals(2, ((Number) got.get(0).get("row")).intValue(), "按列值命中 user3 所在行");
    }

    @Test
    void casSqlGuardsStaleRevision() {
        long id = seedDataset("并发池", "SEQUENTIAL");
        Map<String, Object> snap = data(new DatasetHandler().handle(ctx("GET", null, idPath(id), null)));
        long staleRev = ((Number) snap.get("stateRev")).longValue();
        db.execute("update dataset set state_rev = state_rev + 1 where id = " + id);
        int affected = db.execute("update dataset set index_json = '{\"consumed\":[0]}', " +
                "state_rev = state_rev + 1 where id = " + id + " and state_rev = " + staleRev);
        assertEquals(0, affected, "stale rev 的 CAS 写回必须影响 0 行（防并发双发的门）");
    }

    @Test
    void versionBumpsOnReimportAndStatesReset() {
        long id = seedDataset("版本池", "SEQUENTIAL");
        claimRows(id, 6, null);
        Map<String, Object> afterImport = data(new DatasetHandler().handle(ctx("GET", null, idPath(id), null)));
        assertEquals(2L, ((Number) afterImport.get("version")).longValue(), "首次导入后 version=2（登记即 1）");
        new DatasetImport().handle(ctx("POST", null, idPath(id), Map.of("content", base64(
                "username,phone\nuser1,13800000001\nuser2,13800000002\nuser3,13800000003\n" +
                "user4,13800000004\nuser5,13800000005\nuser6,13800000006"))));
        Map<String, Object> after = data(new DatasetHandler().handle(ctx("GET", null, idPath(id), null)));
        assertEquals(3L, ((Number) after.get("version")).longValue(), "重导入升版");
        List<Map<String, Object>> all = claimed(claimRows(id, 6, null));
        assertEquals(6, all.size(), "重导入清领用状态（全部行回 free 可领）");
    }

    /** RANDOM 策略专项（16 册 §七 验收「四策略各钉」）：固定种子可复现、行必出自 free、无重复。 */
    @Test
    void randomStrategyStaysWithinFreeAndReproducible() {
        List<Integer> free = List.of(0, 1, 2, 3, 4, 5);
        List<Integer> a = DatasetStrategy.select("RANDOM", free, java.util.Set.of(), 3, null, new java.util.Random(42));
        List<Integer> b = DatasetStrategy.select("RANDOM", free, java.util.Set.of(), 3, null, new java.util.Random(42));
        assertEquals(3, a.size(), "RANDOM 取足 N 行");
        assertEquals(a, b, "同种子可复现（测试确定性）");
        assertTrue(free.containsAll(a), "选出行必出自 free");
        assertEquals(3, new java.util.HashSet<>(a).size(), "无重复");
        List<Integer> all = DatasetStrategy.select("RANDOM", free, java.util.Set.of(), 10, null, new java.util.Random(7));
        assertEquals(6, all.size(), "free 只有 6 行时 RANDOM 发 6 行");
    }
}
