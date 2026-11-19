package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 编排对**场景**的引用写入 {@link PerfOrchScenes#replace}（S-160）：真 SQLite + 真 SQL 目录。
 *
 * <p>钉住四条口径：① **先清后插**（编辑即整体替换，不留旧行）；② `order_index` 按入参**位置**写；
 * ③ `mode` 归一到 SERIAL/PARALLEL（缺省 / 空 / 认不出 → SERIAL，大小写不敏感）；④ `sceneId` 无效
 * （缺 / 非数 / ≤0）的行**跳过**，且不占位置序号。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class PerfOrchScenesTests {

    private static final long PLAN = 42L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.orchScene.insert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-orch-scenes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("orch.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from perf_orch_scene");
    }

    @Test
    void replaceWritesRowsInPositionOrderWithNormalizedModeAndWait() {
        PerfOrchScenes.replace(ctx(), PLAN, List.of(
                scene(101, null, null),                 // 缺 mode / waitSec → SERIAL / 0
                scene(102, "parallel", null),           // 小写 → PARALLEL
                scene(103, "PARALLEL", "15"),           // 原样保留 + 数字串 → 15
                scene(104, "怪值", "x")));              // 认不出 → SERIAL；waitSec 非数 → 0

        List<Map<String, Object>> rows = rows();
        assertEquals(4, rows.size());
        assertEquals(101L, longOf(rows.get(0).get("group_id")));
        assertEquals(0, intOf(rows.get(0).get("order_index")), "序号按位置写");
        assertEquals("SERIAL", rows.get(0).get("mode"), "缺 mode → SERIAL");
        assertEquals(0, intOf(rows.get(0).get("wait_sec")), "缺 waitSec → 0");
        assertEquals("PARALLEL", rows.get(1).get("mode"), "小写 parallel 归一为大写");
        assertEquals("PARALLEL", rows.get(2).get("mode"), "已是大写原样保留");
        assertEquals(15, intOf(rows.get(2).get("wait_sec")), "数字串 waitSec 落库");
        assertEquals(3, intOf(rows.get(3).get("order_index")), "位置序号连续递增");
        assertEquals("SERIAL", rows.get(3).get("mode"), "认不出的 mode → SERIAL");
        assertEquals(0, intOf(rows.get(3).get("wait_sec")), "非数 waitSec → 0");
    }

    @Test
    void replaceSkipsInvalidSceneIdsWithoutOccupyingASlot() {
        PerfOrchScenes.replace(ctx(), PLAN, List.of(
                scene(-1, "SERIAL", "1"),               // ≤0 → 跳过
                scene(0, "SERIAL", "1"),                // 0 → 跳过
                mapOf("mode", "SERIAL", "waitSec", 1),  // 缺 sceneId → 跳过
                mapOf("sceneId", "不是数", "mode", "SERIAL"), // 非数 → 跳过
                scene(205, "SERIAL", "2")));            // 唯一有效行

        List<Map<String, Object>> rows = rows();
        assertEquals(1, rows.size(), "无效 sceneId 全部跳过");
        assertEquals(205L, longOf(rows.get(0).get("group_id")));
        assertEquals(4, intOf(rows.get(0).get("order_index")),
                "序号用**入参下标**（不是有效行序号）——跳过者仍占位，故有效行在入参第 5 位 → 4");
    }

    @Test
    void replaceIsClearThenInsert() {
        PerfOrchScenes.replace(ctx(), PLAN, List.of(scene(301, "SERIAL", "1"), scene(302, "SERIAL", "1")));
        assertEquals(2, rows().size());

        PerfOrchScenes.replace(ctx(), PLAN, List.of(scene(401, "PARALLEL", "3")));
        List<Map<String, Object>> rows = rows();
        assertEquals(1, rows.size(), "先清后插：旧行不留");
        assertEquals(401L, longOf(rows.get(0).get("group_id")), "只剩新一轮的行");

        PerfOrchScenes.replace(ctx(), PLAN, List.of());
        assertEquals(0, rows().size(), "空清单即清空");
    }

    @Test
    void replaceOnlyTouchesTheGivenPlan() {
        PerfOrchScenes.replace(ctx(), PLAN, List.of(scene(501, "SERIAL", "1")));
        PerfOrchScenes.replace(ctx(), PLAN + 1, List.of(scene(601, "SERIAL", "1")));

        assertEquals(1, countOfPlan(PLAN), "另一编排的行不受影响");
        assertEquals(1, countOfPlan(PLAN + 1));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    /** 一条场景引用载荷（`sceneId` 可传非数 / 负数以验跳过）。 */
    private static Map<String, Object> scene(Object sceneId, Object mode, Object waitSec) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sceneId", sceneId);
        if (mode != null) {
            item.put("mode", mode);
        }
        if (waitSec != null) {
            item.put("waitSec", waitSec);
        }
        return item;
    }

    private static Map<String, Object> mapOf(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            result.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return result;
    }

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> all = new ArrayList<>();
        for (long plan : new long[]{PLAN, PLAN + 1}) {
            all.addAll(db.list("select * from perf_orch_scene where plan_id = ? order by order_index",
                    Arrays.asList(plan)));
        }
        return all;
    }

    private static int countOfPlan(long plan) {
        return ((Number) db.one("select count(*) as c from perf_orch_scene where plan_id = ?",
                Arrays.asList(plan)).get("c")).intValue();
    }

    private static long longOf(Object value) {
        return ((Number) value).longValue();
    }

    private static int intOf(Object value) {
        return ((Number) value).intValue();
    }
}
