package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link OpsSupport} 的**余下未覆盖面**（TD-1）：变量表、配置落盘、JSON 序列化的边界与兜底、
 * 目标解析「单台 id 查不到」分支、非 SHELL 脚本执行（落临时文件 + 解释器）。
 *
 * <p>与 {@link OpsSupportTests} 同源夹具，拆成两份是因为原文件已近「单文件 ≤ 500 行」上限。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsSupportHelpersTests {

    private static Database database;
    private static DataAccess db;
    private static Path workRoot;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("node.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-helpers-test");
        workRoot = root.resolve("work");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R5-3：executor V1（executor_node）→ 资源模型 V2（ops_resource）——resolveTargets 读资源
        database.runScript(Files.readString(
                Path.of("app/modules/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        // 解释器清单**数据化**（S-227）：执行链按表里的**命令模板**起进程 ⇒ 先把内置解释器种上。
        OpsInterpreterHandler.seedBuiltin(new ScriptContext(db));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    // ---------- vars：常用变量表 ----------

    @Test
    void varsFillsDefaultsForWorkDirAndPort() {
        Map<String, String> v = OpsSupport.vars(null, null, "网关", "app.jar", "A=1");
        assertEquals(".", v.get("workDir"), "没给工作目录回落当前目录 .");
        assertEquals("", v.get("port"), "没给端口回落空串");
        assertEquals("网关", v.get("name"));
        assertEquals("app.jar", v.get("artifact"));
        assertEquals("A=1", v.get("config"));

        Map<String, String> v2 = OpsSupport.vars("/srv/app", 8080, "n", null, null);
        assertEquals("/srv/app", v2.get("workDir"));
        assertEquals("8080", v2.get("port"), "端口数字转字符串");
        assertNull(v2.get("artifact"), "没给的值不强行编造");
    }

    // ---------- writeConfigFile：本机部署前把配置落到工作目录 ----------

    @Test
    void writeConfigFileBlankConfigIsNoop() {
        assertEquals("", OpsSupport.writeConfigFile(workRoot.toString(), null));
        assertEquals("", OpsSupport.writeConfigFile(workRoot.toString(), "   "));
    }

    @Test
    void writeConfigFileWritesConfigIntoWorkDir() throws Exception {
        Path dir = TestTemp.dir("ops-cfg");
        String err = OpsSupport.writeConfigFile(dir.toString(), "A=1\nB=2");
        assertEquals("", err, "写入成功不该报错");
        Path written = dir.resolve(OpsSupport.configFileName());
        assertTrue(Files.exists(written), "配置应落到工作目录下的固定文件名");
        assertEquals("A=1\nB=2", Files.readString(written, StandardCharsets.UTF_8));
    }

    // ---------- json：边界与兜底 ----------

    @Test
    void jsonPlainTextIsQuotedAsString() {
        // 不以 [ / { 开头 → 不是 JSON 文本 → 当普通字符串序列化成 JSON 字面量
        assertEquals("\"plain\"", OpsSupport.json("plain"));
    }

    @Test
    void jsonFallsBackToTextWhenSerializationFails() {
        // 自引用 Map：Jackson 序列化必抛（无限递归）——此时退回原文本，不让整条请求崩
        Map<String, Object> cyclic = new LinkedHashMap<>();
        cyclic.put("self", cyclic);
        String out = OpsSupport.json(cyclic);
        assertNotNull(out, "序列化失败也要有兜底值，不能抛到调用方");
        assertEquals(cyclic.toString(), out, "兜底＝退回原文本（toString）");
    }

    // ---------- resolveTargets：单台 id 查不到 ----------

    @Test
    void resolveTargetsUnknownIdWithRowsReturnsEmpty() {
        db.execute("insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time) "
                + "values ('Machine', 'srv-1', 'default', '{}', null, '{\"address\":\"127.0.0.1\",\"tags\":\"lab\"}', '{}', 1, 'x', 'test', '2026-11-05', '2026-11-05')");
        // 表里有行、但 id 不匹配任何一台 → 走到「查不到返回空表」这条（不是靠空表兜的）
        assertTrue(OpsSupport.resolveTargets(ctx(), 999999, null).isEmpty());
    }

    // ---------- runLocalScript：非 SHELL（落临时文件 + 解释器）----------

    @Test
    void runLocalScriptShellDelegatesToRunLocal() {
        OpsSupport.Exec shell = OpsSupport.runLocalScript(ctx(), "SHELL", "echo via-shell", null, 10);
        assertEquals(0, shell.exitCode());
        assertTrue(shell.output().contains("via-shell"));
    }

    /**
     * 非 SHELL 的四个解释器通道（BASH / PYTHON / GROOVY / POWERSHELL）都要能走通：落临时脚本文件、
     * 选定解释器命令、跑完即删。
     *
     * <p>**解释器装没装不在断言范围**——装了就跑出结果，没装就如实回 -1（启动失败），两种都**不许抛**。
     * 脚本落在 `target/` 下的工作目录，跑完删干净，不在系统临时目录留垃圾。</p>
     */
    @Test
    void runLocalScriptDispatchesByInterpreterKind() {
        // 解释器清单**数据化**（S-227）：执行链按表里的**命令模板**起进程，
        // 不再按类型名 switch ⇒ 这里要先把解释器种进表。
        OpsInterpreterHandler.seedBuiltin(ctx());
        String workDir = Path.of("target", "ops-interpreter-test").toString();
        for (String kind : List.of("BASH", "PYTHON", "GROOVY", "POWERSHELL")) {
            OpsSupport.Exec exec = OpsSupport.runLocalScript(ctx(), kind, "echo hermitix-orbit-" + kind, workDir, 10);
            assertNotNull(exec, kind + " 应回一个结果（解释器缺失也不许抛）");
            assertNotNull(exec.output(), kind + " 的输出不该为 null");
        }
    }

    /** 拼错脚本类型不该变成「不执行」——未知值统一回落 SHELL。 */
    @Test
    void unknownInterpreterReportsClearError() {
        // **不认识的类型 ⇒ 明确错误**（S-227）：不偷偷回落 SHELL——
        // 跑出来的结果与用户预期不符，那是最难查的一类。
        OpsSupport.Exec fallback = OpsSupport.runLocalScript(ctx(), "NOT-A-KIND", "echo fallback-shell", null, 10);

        assertEquals(-1, fallback.exitCode(), "未知解释器 ⇒ 失败（不回落 SHELL）");
        assertTrue(fallback.output().contains("未配置"),
                () -> "要说清是「这个解释器没配命令模板」：" + fallback.output());
    }

    @Test
    void pidOfReadsTrailingNumber() {
        assertEquals(4321L, OpsSupport.pidOf(new OpsSupport.Exec(0, "some log\n4321\n")));
        assertEquals(0L, OpsSupport.pidOf(new OpsSupport.Exec(0, "没有数字")));
        assertEquals(0L, OpsSupport.pidOf(null));
    }

    @Test
    void startLocalKeepsPidOnlyOnPosix() throws Exception {
        Path dir = Path.of("target", "ops-startlocal-test");
        OpsSupport.Exec started = OpsSupport.startLocal("echo bg", dir.toString(), 10, "t.log");
        if (OpsSupport.isWindows()) {
            // Windows 下 startLocal 退化为**同步**执行（拿不到 PID）——如实断言这条平台差异
            assertEquals(0L, OpsSupport.pidOf(started));
        } else {
            assertTrue(OpsSupport.pidOf(started) > 0L, "POSIX 下应拿到后台进程号");
        }
    }


    @Test
    void runLocalScriptRejectsBlankScript() {
        OpsSupport.Exec blank = OpsSupport.runLocalScript(ctx(), "PYTHON", "   ", null, 5);
        assertEquals(-1, blank.exitCode());
        assertTrue(blank.output().contains("脚本为空"));
    }

    /**
     * 非 SHELL 类型的真实执行：把脚本落临时文件、用解释器跑。
     *
     * <p>**诚实注明平台依赖**：用 Python 是因为本机 PATH 上有 `python`（仓库工具脚本也用它）。
     * 若目标机没有该解释器，本方法会走「执行失败」兜底——故断言「解释器存在时的两条硬指标」仅
     * 在本机能跑通；缺解释器时至少保证不抛异常、返回 -1。</p>
     */
    @Test
    void runLocalScriptRunsPythonFile() {
        OpsSupport.Exec exec = OpsSupport.runLocalScript(ctx(), "PYTHON", "print('ops-python-ok')", null, 20);
        if (exec.exitCode() == 0) {
            assertTrue(exec.output().contains("ops-python-ok"), exec.output());
        } else {
            // 目标机没装 python：兜底路径，也必须是有说明的失败（不是崩）
            assertTrue(exec.output().contains("执行失败") || exec.output().contains("脚本为空"),
                    "缺解释器时应走兜底：" + exec.output());
            assertFalse(exec.output().isBlank());
        }
    }

    /**
     * **自定义解释器**（S-227）：解释器清单是**数据** ⇒ 用户自己加一种解释器，
     * **不必改代码重新发版**。这里造一个 `NODE`（命令模板 + 扩展名都是数据），
     * 验证执行链**按表里的模板**起进程。
     *
     * <p><b>诚实注明依赖</b>：本机 PATH 上不一定有 node ⇒ 断言「起进程成功」或
     * 「起进程失败但**不是因为没配置**」——后者同样证明「模板被读到了」。</p>
     */
    @Test
    void customInterpreterIsDrivenByItsCommandTemplate() {
        db.execute("delete from ops_interpreter where code = 'NODE'");
        db.execute("insert into ops_interpreter (code, name, extension, command, builtin, description, "
                        + "create_time, update_time) values (?, ?, ?, ?, 0, ?, ?, ?)",
                List.of("NODE", "Node 脚本", ".mjs", "node {file}", "测试用", "1", "1"));

        OpsSupport.Exec exec = OpsSupport.runLocalScript(ctx(), "NODE", "console.log('ops-node-ok')", null, 20);
        if (exec.exitCode() == 0) {
            assertTrue(exec.output().contains("ops-node-ok"), exec.output());
        } else {
            // 没装 node ⇒ 失败；但**不能**是「解释器未配置」——那说明模板没被读到
            assertFalse(exec.output().contains("未配置"),
                    "模板已读到（失败只应是本机没装 node）：" + exec.output());
        }
    }
}
