package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎组件·写入（S-273-P1）：PUT /api/v1/perf-engines/components 的处理器层测试。
 *
 * <p>钉住六类容易回归的口径：① 整批校验——一行错整批不落库（空 components / 角色码形态 /
 * 同批重复 / 部署形态三值 / defaultsJson 必须可解析）；② 归属——行内 engineCode 覆盖顶层，
 * 平台共享行（engine_code=''）要平台管理员；③ upsert 幂等——同 (engine,role) 二次保存走
 * UPDATE 不翻倍，软删行重新声明即复活；④ deleted 软删计数；⑤ requires 双向对账——
 * 自引用与悬空引用都在写入时拦下；⑥ 执行角色恰一个（1005 点名），同批换标一条请求完成。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class EngineComponentSaveTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.engineComponent.upsert")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("engine-component-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ecs.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from deploy_component", List.of());
    }

    private static ScriptContext ctx(boolean admin) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.path = "/api/v1/perf-engines/components";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        ctx.request = request;
        ctx.user = new LinkedHashMap<>();
        ctx.user.put("userId", 1);
        ctx.user.put("username", admin ? "admin" : "viewer");
        ctx.user.put("roles", admin ? List.of("ADMIN") : List.of("VIEWER"));
        return ctx;
    }

    private static Map<String, Object> row(String roleCode, String roleName) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("roleCode", roleCode);
        row.put("roleName", roleName);
        return row;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> call(ScriptContext ctx, Map<String, Object> body) {
        ctx.request.body = new LinkedHashMap<>(body);
        return (Map<String, Object>) new EngineComponentSave().handle(ctx);
    }

    private static List<Map<String, Object>> dbRows() {
        return db.list("select * from deploy_component order by engine_code, role_code", List.of());
    }

    private static Map<String, Object> byRole(String roleCode) {
        for (Map<String, Object> r : dbRows()) {
            if (roleCode.equals(r.get("role_code"))) {
                return r;
            }
        }
        return null;
    }

    @Test
    void 空components拒绝() {
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of()));
        assertEquals(1001, env.get("code"));
        assertTrue(String.valueOf(env.get("message")).contains("components"));
    }

    @Test
    void 角色码形态校验() {
        // 注意口径：**大写会被静默转小写**（trim+toLowerCase 在校验前），真正被拒的是
        // 含空格 / 连字符开头 / 非法字符 / 超长这类形态
        Map<String, Object> bad = new LinkedHashMap<>(row("bad role!", "含空格叹号"));
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(bad)));
        assertEquals(1001, env.get("code"), "含空格等非法形态应被拒");

        // 大写是归一化而非拒绝——「Controller」落库为「controller」
        Map<String, Object> upper = new LinkedHashMap<>(row("Controller", "大写"));
        Map<String, Object> env2 = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(upper)));
        assertEquals(0, env2.get("code"), "大写静默转小写（trim+toLowerCase 在校验前）");
        assertEquals("controller", byRole("controller").get("role_code"));
    }

    @Test
    void 同批重复拒绝() {
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter",
                "components", List.of(row("agent", "执行机"), row("agent", "再一台"))));
        assertEquals(1001, env.get("code"));
        assertTrue(String.valueOf(env.get("message")).contains("重复"));
    }

    @Test
    void 引擎自有行正常入库且二次保存走更新() {
        ScriptContext ctx = ctx(true);
        Map<String, Object> env = call(ctx, Map.of("engineCode", "jmeter",
                "components", List.of(row("agent", "执行机一号"))));
        assertEquals(0, env.get("code"));
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        assertEquals(1, ((Number) data.get("saved")).intValue());
        assertEquals("执行机一号", byRole("agent").get("role_name"));

        // 同 (engine, role) 二次保存：upsert 走 UPDATE——不翻倍、显示名更新
        Map<String, Object> env2 = call(ctx, Map.of("engineCode", "jmeter",
                "components", List.of(row("agent", "执行机二号"))));
        assertEquals(0, env2.get("code"));
        assertEquals(1, dbRows().size(), "同键二次保存不应翻倍");
        assertEquals("执行机二号", byRole("agent").get("role_name"));
    }

    @Test
    void 平台共享行需要管理员() {
        Map<String, Object> body = Map.of("engineCode", "jmeter",
                "components", List.of(new LinkedHashMap<>(row("platform-share", "平台共享组件"))));
        // 行内 engineCode 缺省取顶层——顶层 engineCode 留空 = 平台共享（engine_code=''）
        ApiException ex = assertThrows(ApiException.class,
                () -> call(ctx(false), Map.of("engineCode", "", "components", body.get("components"))));
        assertEquals(403, ex.getHttpStatus(), "平台共享行改写需要平台管理员（403）");

        // 管理员可保存平台共享行
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "",
                "components", List.of(row("platform-share", "平台共享组件"))));
        assertEquals(0, env.get("code"));
        assertEquals("", byRole("platform-share").get("engine_code"));
    }

    @Test
    void 行内engineCode覆盖顶层归属不漂移() {
        // 顶层是 jmeter，行内声明 engineCode=k6——按行内值落库（k6 是内置引擎清单成员）
        Map<String, Object> k6row = new LinkedHashMap<>(row("load-gen", "压力产生器"));
        k6row.put("engineCode", "k6");
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(k6row)));
        assertEquals(0, env.get("code"));
        assertEquals("k6", byRole("load-gen").get("engine_code"), "归属按行内值落库");
    }

    @Test
    void 引擎不存在的自有行拒绝() {
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "no-such-engine",
                "components", List.of(row("agent", "执行机"))));
        assertEquals(1001, env.get("code"));
        assertTrue(String.valueOf(env.get("message")).contains("引擎不存在"));
    }

    @Test
    void 部署形态三值校验() {
        Map<String, Object> bad = new LinkedHashMap<>(row("agent", "执行机"));
        bad.put("deployKind", "docker");
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(bad)));
        assertEquals(1001, env.get("code"));
        assertTrue(String.valueOf(env.get("message")).contains("process / container / service"));
    }

    @Test
    void 依赖自引用与悬空引用都在写入时拦截() {
        Map<String, Object> self = new LinkedHashMap<>(row("agent", "执行机"));
        self.put("requires", "agent");
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(self)));
        assertEquals(1001, env.get("code"), "自引用一律拒绝");
        assertTrue(String.valueOf(env.get("message")).contains("依赖自己"));

        Map<String, Object> dangling = new LinkedHashMap<>(row("agent", "执行机"));
        dangling.put("requires", "no-such-role");
        Map<String, Object> env2 = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(dangling)));
        assertEquals(1001, env2.get("code"), "悬空引用在写入时拦下（对不上账）");
        assertTrue(String.valueOf(env2.get("message")).contains("依赖的角色不存在"));
    }

    @Test
    void 依赖同批声明即可对上账() {
        // controller 依赖 agent 与 controller-x，三行同批保存——合并视图（本次请求 ∪ 库）里全部已声明
        Map<String, Object> agent = new LinkedHashMap<>(row("agent", "执行机"));
        Map<String, Object> controller = new LinkedHashMap<>(row("controller", "控制机"));
        controller.put("requires", "agent, controller-x");
        Map<String, Object> extra = new LinkedHashMap<>(row("controller-x", "备用控制机"));
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter",
                "components", List.of(agent, controller, extra)));
        assertEquals(0, env.get("code"), "同批声明的角色应可被依赖");
        Map<String, Object> saved = byRole("controller");
        assertEquals("agent,controller-x", saved.get("requires"), "去空去重保序后逗号串落库");
    }

    @Test
    void defaultsJson必须可解析() {
        Map<String, Object> bad = new LinkedHashMap<>(row("agent", "执行机"));
        bad.put("defaultsJson", "{not-json");
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(bad)));
        assertEquals(1001, env.get("code"), "非法 JSON 拒收");

        Map<String, Object> good = new LinkedHashMap<>(row("agent", "执行机"));
        good.put("defaultsJson", "{\"threads\": 10}");
        Map<String, Object> env2 = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(good)));
        assertEquals(0, env2.get("code"));
        assertEquals("{\"threads\": 10}", byRole("agent").get("defaults_json"));
    }

    @Test
    void 软删与复活() {
        ScriptContext ctx = ctx(true);
        call(ctx, Map.of("engineCode", "jmeter", "components", List.of(row("agent", "执行机"))));
        assertEquals(1, dbRows().size());

        // deleted: true → 软删（历史部署方案可能还引用着，不物理删）
        Map<String, Object> tomb = new LinkedHashMap<>(row("agent", "执行机"));
        tomb.put("deleted", true);
        Map<String, Object> env = call(ctx, Map.of("engineCode", "jmeter", "components", List.of(tomb)));
        assertEquals(0, env.get("code"));
        Map<String, Object> data = (Map<String, Object>) env.get("data");
        assertEquals(1, ((Number) data.get("deleted")).intValue());
        assertEquals(1, dbRows().size(), "软删行仍在库（is_deleted=1）");
        assertEquals(1, ((Number) byRole("agent").get("is_deleted")).intValue());

        // 重新声明即复活：同键 upsert 覆盖软删行（is_deleted=0）
        Map<String, Object> env2 = call(ctx, Map.of("engineCode", "jmeter", "components", List.of(row("agent", "执行机复活"))));
        assertEquals(0, env2.get("code"));
        assertEquals(1, dbRows().size(), "复活不新增行");
        assertEquals(0, ((Number) byRole("agent").get("is_deleted")).intValue());
        assertEquals("执行机复活", byRole("agent").get("role_name"));
    }

    @Test
    void 执行角色恰一个且同批换标一条请求完成() {
        ScriptContext ctx = ctx(true);
        Map<String, Object> old1 = new LinkedHashMap<>(row("agent", "执行机"));
        old1.put("isExecution", true);
        call(ctx, Map.of("engineCode", "jmeter", "components", List.of(old1)));

        // 新增第二个执行角色（旧的仍标记）→ 1005 点名两个
        Map<String, Object> second = new LinkedHashMap<>(row("controller", "控制机"));
        second.put("isExecution", true);
        Map<String, Object> env = call(ctx, Map.of("engineCode", "jmeter", "components", List.of(second)));
        assertEquals(1005, env.get("code"), "执行角色只能有一个（1005 点名）");
        assertTrue(String.valueOf(env.get("message")).contains("执行角色"));

        // 同批「旧清标 + 新打标」一条请求完成
        Map<String, Object> oldCleared = new LinkedHashMap<>(row("agent", "执行机"));
        Map<String, Object> env2 = call(ctx, Map.of("engineCode", "jmeter",
                "components", new ArrayList<>(List.of(oldCleared, second))));
        assertEquals(0, env2.get("code"), "同批换标应成功");
        assertEquals(0, ((Number) byRole("agent").get("is_execution")).intValue(), "旧标记已清");
        assertEquals(1, ((Number) byRole("controller").get("is_execution")).intValue(), "新标记生效");
    }

    @Test
    void 部署形态与打包引用缺省落库() {
        Map<String, Object> minimal = new LinkedHashMap<>(row("agent", "执行机"));
        Map<String, Object> env = call(ctx(true), Map.of("engineCode", "jmeter", "components", List.of(minimal)));
        assertEquals(0, env.get("code"));
        Map<String, Object> saved = byRole("agent");
        assertEquals("process", saved.get("deploy_kind"), "部署形态缺省 process");
        assertEquals("", saved.get("requires"));
        assertEquals("", saved.get("pack_refs"));
    }
}
