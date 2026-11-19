package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.ops.OpsActionHandler;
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
 * **挡板运行时数据化**（S-234 P3）——「换一种挡板实现」应当是**加一行数据**，不是改代码。
 *
 * <p>钉住三件事：</p>
 * <ol>
 *   <li><b>种子</b>：内置实现 disguiser 一行，参数默认值与 IDE 文件集齐全；</li>
 *   <li><b>ops 的内置动作模板里不再有实现专属的字面量</b>
 *       （{@code scripts/httpServer} / {@code --mode=httpServer} / {@code disguise.out} /
 *       {@code mock-{port}} / {@code 11000} / {@code hermitix-orbit-agent}）——全改成占位符；</li>
 *   <li><b>动作的参数默认值来自运行时表</b>——改表里的值，动作的参数声明跟着变
 *       （这就是「换实现不改代码」的落点）。</li>
 * </ol>
 *
 * <p><b>为什么这条重要</b>：此前这些常量固化在 <b>ops 插件的 Java 常量</b>里，
 * 而打包格式与 IDE 文件名固化在 mock 插件的代码里 ⇒ 「换一种实现」要**改两个插件**，
 * 且两边对协议的认知必须**手工对齐**——漏一处就是静默失败。</p>
 *
 * @author aspinacher
 * @since 2026-11-10
 */
class MockRuntimeTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.runtime.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/plugins/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("action.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-runtime-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("runtime.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from mock_runtime");
        db.execute("delete from ops_action");
    }

    // ── ① 种子 ──────────────────────────────────────────────────────────

    @Test
    void builtinRuntimeIsSeededWithProtocolDefaults() {
        new MockRuntimeHandler().handle(ctx());

        Map<String, Object> row = db.one("select code, name, script_language as lang,"
                + " param_defaults as defaults, files, port_default as port,"
                + " container_image as image from mock_runtime where code = 'disguiser'");
        assertNotNull(row, "内置运行时应被种入");
        assertEquals("groovy", row.get("lang"), "脚本语言");
        assertEquals(11000L, ((Number) row.get("port")).longValue(), "默认端口");

        String defaults = String.valueOf(row.get("defaults"));
        // **这些值此前逐字写在 ops 的 Java 常量里** —— 现在是数据。
        assertTrue(defaults.contains("httpServer"), "启动模式默认值：" + defaults);
        assertTrue(defaults.contains("scripts/httpServer"), "热加载目录默认值：" + defaults);
        assertTrue(defaults.contains("disguise.out"), "日志文件名默认值：" + defaults);
        assertTrue(defaults.contains("mock"), "容器名前缀默认值：" + defaults);

        String files = String.valueOf(row.get("files"));
        assertTrue(files.contains("main.groovy"), "IDE 文件集：" + files);
        assertTrue(files.contains("transaction.yaml"), "IDE 文件集：" + files);
    }

    @Test
    void seedingIsIdempotentAndKeepsUserEdits() {
        new MockRuntimeHandler().handle(ctx());
        // 用户改了显示名 ⇒ 再种不应覆盖
        db.execute("update mock_runtime set name = ? where code = 'disguiser'", List.of("我的实现"));
        new MockRuntimeHandler().handle(ctx());

        assertEquals(1L, ((Number) db.one("select count(1) as c from mock_runtime where code = 'disguiser'").get("c")).longValue(),
                "不重复种");
        assertEquals(2L, ((Number) db.one("select count(1) as c from mock_runtime").get("c")).longValue(),
                "两种内置实现各一行（S-182 P1 起：disguiser + openresty）");
        assertEquals("我的实现", db.one("select name from mock_runtime where code = 'disguiser'").get("name"),
                "用户改过的不被覆盖");
    }

    /**
     * 第二运行时（OpenResty + Lua）种子（S-182 P1，40 册 §3.1 表）：列值逐项钉住——
     * 打包结构与 IDE 文件集都以它为真源，种子值漂了就是「打包出来运行时认不出」。
     */
    @Test
    void openrestyBuiltinIsSeededAsSecondRuntime() {
        new MockRuntimeHandler().handle(ctx());

        Map<String, Object> row = db.one("select name, deploy_form as \"deployForm\","
                + " package_kind as kind, script_language as lang, files,"
                + " param_defaults as defaults, port_default as port, container_image as image,"
                + " container_port as cport, builtin from mock_runtime where code = 'openresty'");
        assertNotNull(row, "第二运行时应被种入（按 code 幂等，用户改过不覆盖）");
        assertEquals("OpenResty", row.get("name"));
        assertEquals("CONTAINER", row.get("deployForm"), "先容器形态（VM 后置）");
        assertEquals("archive", row.get("kind"), "包形态：conf+lua 压缩包（OpenResty 无 jar）");
        assertEquals("lua", row.get("lang"), "脚本语言：闸门与 Monaco 按它分发");
        assertEquals(8080L, ((Number) row.get("port")).longValue(), "宿主映射端口缺省");
        assertEquals("openresty/openresty:alpine", row.get("image"), "官方镜像（经 S-239 镜像源拉取）");
        assertEquals(80, ((Number) row.get("cport")).intValue(), "容器内端口（OpenResty 默认 HTTP 口）");
        assertEquals(1, ((Number) row.get("builtin")).intValue(), "内置实现可改不可删");

        // files 带 **scope 扩展**：nginx.conf=instance（实例级，真源 conf_body）、{txn}.lua=txn
        String files = String.valueOf(row.get("files"));
        assertTrue(files.contains("nginx.conf"), "IDE 文件集：" + files);
        assertTrue(files.contains("\"scope\":\"instance\""), "nginx.conf 是实例级文件：" + files);
        assertTrue(files.contains("{txn}.lua"), "lua 交易文件带 {txn} 占位符：" + files);
        assertTrue(files.contains("\"language\":\"lua\""), "lua 高亮（Monaco 内置）：" + files);

        String defaults = String.valueOf(row.get("defaults"));
        assertTrue(defaults.contains("conf"), "conf 落盘目录默认值：" + defaults);
        assertTrue(defaults.contains("lua"), "lua 落盘目录默认值：" + defaults);
    }

    // ── ② ops 的模板不再有实现专属字面量 ────────────────────────────────

    @Test
    void builtinActionTemplatesHaveNoImplementationLiterals() {
        new OpsActionHandler().handle(ctx());

        List<Map<String, Object>> actions = db.list("select code, command, stop_command as stop, params"
                + " from ops_action where code like 'disguiser.%'");
        assertTrue(actions.size() >= 4, "内置挡板动作都在：" + actions.size());

        for (Map<String, Object> action : actions) {
            String command = String.valueOf(action.get("command"));
            String stop = String.valueOf(action.get("stop"));
            String params = String.valueOf(action.get("params"));
            for (String literal : new String[]{"scripts/httpServer", "--mode=httpServer",
                    "disguise.out", "mock-{port}", ":11000", "hermitix-orbit-agent"}) {
                assertFalse(command.contains(literal) || stop.contains(literal),
                        "动作「" + action.get("code") + "」的命令里不该再有实现专属字面量 " + literal
                                + "（它应是占位符，缺省值由 mock_runtime 给）：" + command);
            }
        }

        // **只有「部署/下发」类动作才需要热加载目录**——停止动作压根不碰它（它只 kill 进程）。
        // （断言写成「每个动作都要有」会误判：停止动作没有 scriptDir 是**对的**。）
        for (String code : new String[]{"disguiser.deploy", "disguiser.dispatch",
                "disguiser.deploy.container"}) {
            Map<String, Object> action = db.one("select command, params from ops_action where code = ?",
                    List.of(code));
            assertNotNull(action, "内置动作应在：" + code);
            assertTrue(String.valueOf(action.get("command")).contains("{scriptDir}")
                            || String.valueOf(action.get("params")).contains("scriptDir"),
                    "动作「" + code + "」应通过 {scriptDir} 引用热加载目录（缺省值来自运行时表）");
        }
    }

    // ── ③ 参数默认值来自运行时表 ────────────────────────────────────────

    @Test
    void actionParamDefaultsComeFromRuntimeTable() {
        // 改运行时表里的默认值
        new MockRuntimeHandler().handle(ctx());
        db.execute("update mock_runtime set param_defaults = ? where code = 'disguiser'",
                List.of("{\"mode\":\"customMode\",\"scriptDir\":\"custom/dir\","
                        + "\"logFile\":\"custom.log\",\"containerName\":\"cst\","
                        + "\"containerPort\":18080,\"image\":\"custom-image\"}"));

        // **重新种**动作（先清掉旧的，才能看到新的参数声明）
        db.execute("delete from ops_action");
        new OpsActionHandler().handle(ctx());

        Map<String, Object> deploy = db.one("select params from ops_action where code = 'disguiser.deploy'");
        assertNotNull(deploy, "内置部署动作应种入");
        String params = String.valueOf(deploy.get("params"));
        assertTrue(params.contains("customMode"), "**启动模式默认值取自运行时表**：" + params);
        assertTrue(params.contains("custom/dir"), "热加载目录默认值取自运行时表：" + params);
        assertTrue(params.contains("custom.log"), "日志文件名默认值取自运行时表：" + params);
        assertFalse(params.contains("httpServer"),
                "旧默认值不该残留（表里的值才是真源）：" + params);

        // **容器镜像**只在**容器形态**的动作里（进程式不用镜像）⇒ 查那一条
        Map<String, Object> container = db.one(
                "select params from ops_action where code = 'disguiser.deploy.container'");
        assertNotNull(container, "容器形态动作应种入");
        String containerParams = String.valueOf(container.get("params"));
        assertTrue(containerParams.contains("custom-image"), "容器镜像默认值取自运行时表：" + containerParams);
        assertTrue(containerParams.contains("18080"), "容器内端口默认值取自运行时表：" + containerParams);
        assertTrue(containerParams.contains("cst"), "容器名前缀默认值取自运行时表：" + containerParams);
    }

    /** 造一个最小上下文（不需要登录态——这两个处理器自己不做权限判定）。 */
    private static ScriptContext ctx() {
        ScriptContext ctx = new ScriptContext(db);
        ctx.user = Map.of("username", "tester", "roles", List.of("ADMIN"));
        ctx.request = new ServerRequest();
        ctx.request.body = new LinkedHashMap<>();
        return ctx;
    }
}
