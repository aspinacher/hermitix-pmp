package com.bb_docs.hermitix.orbit.notification;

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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * **通知渠道名唯一**（S-173）：`name` 全局唯一——脚本按名查重（1005）挡在日常路径上，
 * 库层唯一键兜底挡绕过插件的写入。
 *
 * <p>本表无软删（{@code notification.channelDelete.delete} 是硬删），所以删掉即释放名字。</p>
 */
class ChannelNameTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("notification.channelCreate.countName")) {
            SqlCatalog.loadText("notification", Files.readString(
                    Path.of("app/plugins/notification/sql/notification.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("channel-name-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("channel.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/notification/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from notification_channel");
    }

    private static ScriptContext ctx(String method, Long id) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> vars = new LinkedHashMap<>();
        if (id != null) {
            vars.put("id", String.valueOf(id));
        }
        request.pathVars = vars;
        request.body = new LinkedHashMap<>();
        context.request = request;
        return context;
    }

    private static int create(String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", "EMAIL");
        ScriptContext ctx = ctx("POST", null);
        ctx.request.body = body;
        return codeOf(new ChannelCreate().handle(ctx));
    }

    private static long createReturningId(String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", "EMAIL");
        ScriptContext ctx = ctx("POST", null);
        ctx.request.body = body;
        Object envelope = new ChannelCreate().handle(ctx);
        assertEquals(0, codeOf(envelope), "建渠道应成功");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
        return ((Number) data.get("id")).longValue();
    }

    private static int rename(long id, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        ScriptContext ctx = ctx("PUT", id);
        ctx.request.body = body;
        return codeOf(new ChannelUpdate().handle(ctx));
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @Test
    void createRejectsDuplicateName() {
        assertEquals(0, create("告警邮件"));
        assertEquals(1005, create("告警邮件"), "重名渠道应被拒");
    }

    @Test
    void createAllowsDistinctNames() {
        assertEquals(0, create("告警邮件"));
        assertEquals(0, create("告警短信"), "不同名可并存");
    }

    @Test
    void renameRejectsExistingName() {
        createReturningId("甲");
        long b = createReturningId("乙");
        assertEquals(1005, rename(b, "甲"), "改成已存在的名字应被拒");
    }

    @Test
    void renameKeepingOwnNameAllowed() {
        long id = createReturningId("甲");
        assertEquals(0, rename(id, "甲"), "改回自己原本的名字（未变）应放行——排除自己");
    }

    /** 库层唯一键兜底：绕过插件的直插重名也要被拒。 */
    @Test
    void dbUniqueKeyRejectsBypassingDuplicate() {
        createReturningId("甲");
        assertThrows(RuntimeException.class, () ->
                db.insert("insert into notification_channel (name, type, enabled) values (?, ?, ?)",
                        List.of("甲", "EMAIL", 1)));
    }
}
