package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.TestTemp;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **过程清单**（引导层，T-8 P1）：默认种子 / 自动判完成 / 手工勾选 / 统计口径边界。
 *
 * <p>本类的核心断言是「**done 由数据决定，不由手点决定**」——这是引导层与
 * 「心理安慰清单」的分界线：造一条 lane → 对应项变 done；删掉 → 回退未完成。</p>
 */
class PhaseChecklistTests {

    private static final long PROJECT = 1L;
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.checklist.listByProject")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"),
                    StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("checklist-test");
        com.bb_docs.hermitix.orbit.config.PlatformConfig config =
                new com.bb_docs.hermitix.orbit.config.PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ck.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/project-board/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from pm_checklist");
        db.execute("delete from pm_lane");
    }

    private static ScriptContext ctx(String method, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        project.put("name", "支付服务");
        context.project = project;
        context.workType = "functional";
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows() {
        Object data = ((Map<String, Object>) new PhaseChecklist().handle(ctx("GET", null))).get("data");
        return (List<Map<String, Object>>) data;
    }

    /** row 里的 done 可能是 Boolean 也可能是 Integer（JSON 往返），统一读成 boolean。 */
    private static boolean doneOf(Map<String, Object> row) {
        Object v = row.get("done");
        return Boolean.TRUE.equals(v) || Integer.valueOf(1).equals(v);
    }

    private static Map<String, Object> rowByTitle(String title) {
        return rows().stream().filter(r -> title.equals(r.get("title"))).findFirst().orElse(null);
    }

    @Test
    void firstReadSeedsDefaultChecklist() {
        List<Map<String, Object>> all = rows();
        assertEquals(12, all.size(), "默认清单应有 12 项：" + all.size());
        // 覆盖四个阶段
        for (String phase : List.of("启动", "规划", "执行", "收尾")) {
            assertTrue(all.stream().anyMatch(r -> phase.equals(r.get("phase"))),
                    "应含「" + phase + "」阶段的事项");
        }
        // 一开始什么都没建 → 全部未完成
        assertTrue(all.stream().noneMatch(r -> doneOf(r)),
                "空项目不该有任何已完成项");
    }

    @Test
    void seedingIsIdempotent() {
        rows();
        assertEquals(12, rows().size());
    }

    @Test
    void autoStatFlipsToDoneWhenDataAppears() {
        assertFalse(doneOf(rowByTitle("把项目信息补全")));

        // 造一条 lane：对应项声明了 project-board.checklist.stat.lane
        db.insert("insert into pm_lane (project_id, work_type, name, is_done, order_index, "
                        + "create_time, update_time) values (?,?,?,?,?,?,?)",
                List.of(PROJECT, "functional", "待办", 0, 0, "2026-10-17", "2026-10-17"));

        assertTrue(doneOf(rowByTitle("把项目信息补全")),
                "有数据后该项应自动变完成");
    }

    @Test
    void autoStatRevertsWhenDataDisappears() {
        db.insert("insert into pm_lane (project_id, work_type, name, is_done, order_index, "
                        + "create_time, update_time) values (?,?,?,?,?,?,?)",
                List.of(PROJECT, "functional", "待办", 0, 0, "2026-10-17", "2026-10-17"));
        assertTrue(doneOf(rowByTitle("把项目信息补全")));
        // 清空 → 必须回到未完成：**这是「自动判定」与「手点完就完」的分界**
        db.execute("delete from pm_lane");
        assertFalse(doneOf(rowByTitle("把项目信息补全")),
                "数据消失后应回退未完成");
    }

    @Test
    void manualOnlyItemCanBeFlipped() {
        Map<String, Object> item = rowByTitle("开一次启动会");
        assertNotNull(item, "默认清单应有「开一次启动会」");
        assertFalse(doneOf(item));
        assertTrue(item.get("statsKey") == null || item.get("statsKey").toString().isEmpty(),
                "该项应是手工勾选类");

        long id = ((Number) item.get("id")).longValue();
        ScriptContext put = ctx("PUT", new LinkedHashMap<>(Map.of("done", true)));
        put.request.pathVars.put("id", String.valueOf(id));
        Object result = new PhaseChecklist().handle(put);
        assertEquals(0, ((Map<String, Object>) result).get("code"), "手工勾选应成功：" + result);
        assertTrue(doneOf(rowByTitle("开一次启动会")), "勾选后应完成");

        ScriptContext unput = ctx("PUT", new LinkedHashMap<>(Map.of("done", false)));
        unput.request.pathVars.put("id", String.valueOf(id));
        new PhaseChecklist().handle(unput);
        assertFalse(doneOf(rowByTitle("开一次启动会")), "取消勾选应回到未完成");
    }

    @Test
    void autoStatItemRejectsManualFlip() {
        long id = ((Number) rowByTitle("把项目信息补全").get("id")).longValue();
        ScriptContext put = ctx("PUT", new LinkedHashMap<>(Map.of("done", true)));
        put.request.pathVars.put("id", String.valueOf(id));
        Object result = new PhaseChecklist().handle(put);
        assertEquals(1001, ((Map<String, Object>) result).get("code"),
                "自动判定项不该允许手点（否则「勾过但没数据」会误导人）：" + result);
    }

    @Test
    void unknownStatKeyDoesNotBreakTheList() {
        // 先读一次让默认种子落库——否则 update 匹配 0 行，随后读取又会种子出默认值
        rows();
        // 手改一条项的 stats_sql 成不存在的 key：整份清单仍应返回，且该项带出 statError
        db.execute("update pm_checklist set stats_sql = 'project-board.checklist.stat.nope' "
                + "where title = '把项目信息补全'");
        Map<String, Object> row = rowByTitle("把项目信息补全");
        assertNotNull(row, "清单仍应可用");
        assertFalse(doneOf(row));
        assertNotNull(row.get("statError"), "应标出统计口径缺失：" + row);
    }

    @Test
    void foreignStatKeyIsRefused() {
        // 先读一次让默认种子落库（同上）
        rows();
        // 短 key 防越界：统计口径必须是本段登记的，别的 key 一律当缺失，
        // 否则「清单是数据」就意味着任何已登记的 SQL key 都能被当统计跑。
        db.execute("update pm_checklist set stats_sql = 'project-board.lane.list' "
                + "where title = '把项目信息补全'");
        Map<String, Object> row = rowByTitle("把项目信息补全");
        assertNotNull(row.get("statError"), "非白名单 key 应被拒绝：" + row);
    }
}
