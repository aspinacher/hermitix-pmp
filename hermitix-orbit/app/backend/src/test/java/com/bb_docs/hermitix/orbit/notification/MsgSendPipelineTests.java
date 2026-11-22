package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第二十批（TD-1）：会话**发送管线**三类补测——{@link MsgRateLimit}（频控）/ {@link MsgRecipients}
 * （`@ 指令` 收件人）/ {@link MsgEntrySend}（发送处理器，22 册 §2.2/§2.3）。
 *
 * <p>三个层面各钉各的：**频控是纯静态**——注入 now 逐分支（每分钟 10 条 / `@全部` 每小时 3 次、
 * 窗口滑动、按作者隔离），静态时间戳表用**反射清空**避免用例间串扰；**收件人解析走真库**
 * （真 SQLite/H2 + 真 notification.sql SQL 目录，沿 {@link NotificationTestBase} 夹具）——
 * memberIds 全部/按角色、senderRole 命中/无行 null、`@成员` 用户名或昵称唯一命中/未命中 warning/
 * 昵称歧义 warning（S-207 余②口径）、distinct 去重保序；**发送处理器经真库直调**——空 body 1001、
 * 缺用户 1001、`@全部` 非维护者 1003、维护者成功（recipients 计数 + 隐式建频道且第二次不重复建）、
 * 频控在处理器层接线（第 11 条 / 第 4 次 `@全部` 各自拒绝）、`@角色` 投递、`@成员` 唯一命中投递
 * （me_message 落行数 = 收件人数，作者 @ 自己不计）、未识别 @ 写法进 warnings 不报错。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class MsgSendPipelineTests extends NotificationTestBase {

    // ── 夹具 ────────────────────────────────────────────────────────────

    @BeforeEach
    void cleanMsgScope() throws Exception {
        db.execute("delete from msg_entry");
        db.execute("delete from msg_channel");
        db.execute("delete from sys_project_member");
        clearRateLimitState();
    }

    /** 频控是进程内静态状态（重启清零可接受）：反射清两张时间戳表，用例间不串扰。 */
    @SuppressWarnings("unchecked")
    private static void clearRateLimitState() throws Exception {
        for (String field : List.of("SEND_TIMES", "AT_ALL_TIMES")) {
            Field f = MsgRateLimit.class.getDeclaredField(field);
            f.setAccessible(true);
            ((Map<Long, Deque<Long>>) f.get(null)).clear();
        }
    }

    private static long seedUser(String username, String nickname) {
        // nickname 可空——List.of 遇 null 即 NPE，参数列表一律 Arrays.asList
        return db.insert("insert into sys_user (username, password, nickname, enabled) values (?, 'x', ?, 1)",
                Arrays.asList(username, nickname));
    }

    private static void seedMember(long projectId, long userId, String role) {
        db.insert("insert into sys_project_member (project_id, user_id, project_role) values (?, ?, ?)",
                Arrays.asList(projectId, userId, role));
    }

    /** 发送上下文：项目 + 工作类型 + 当前用户；userId <= 0 表示匿名（缺当前用户用例）。 */
    private static ScriptContext sendCtx(long projectId, long userId, String username,
                                         List<String> roles, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = body;
        context.request = request;
        context.project = projectOf(projectId);
        context.workType = "functional";
        if (userId > 0) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("userId", userId);
            user.put("username", username);
            user.put("roles", roles);
            context.user = user;
        }
        return context;
    }

    private static Map<String, Object> projectOf(long projectId) {
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        return project;
    }

    private static Map<String, Object> body(String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("body", text);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<?, ?>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<String> warningsOf(Object envelope) {
        return (List<String>) dataOf(envelope).get("warnings");
    }

    private static String messageOf(Object envelope) {
        return String.valueOf(((Map<?, ?>) envelope).get("message"));
    }

    // ── MsgRateLimit：纯静态，注入 now 逐分支 ───────────────────────────

    @Test
    void eleventhSendWithinMinuteIsRejectedWithWording() {
        long author = 9101L;
        long t0 = 1_000_000L;
        for (int i = 0; i < 10; i++) {
            MsgRateLimit.Result r = MsgRateLimit.checkSend(author, t0 + i);
            assertTrue(r.allowed(), "前 10 条都放行（第 " + (i + 1) + " 条）");
            assertNull(r.reason(), "放行时不带理由");
        }
        MsgRateLimit.Result eleventh = MsgRateLimit.checkSend(author, t0 + 10);
        assertFalse(eleventh.allowed(), "同一作者第 11 条被拒");
        assertEquals("发送过于频繁：每分钟最多 10 条，请稍后再试", eleventh.reason(), "1001 文案");
    }

    @Test
    void sendWindowSlidesOldTimestampsOutAfterAMinute() {
        long author = 9102L;
        long t0 = 2_000_000L;
        for (int i = 0; i < 10; i++) {
            assertTrue(MsgRateLimit.checkSend(author, t0 + i).allowed());
        }
        assertFalse(MsgRateLimit.checkSend(author, t0 + 30_000).allowed(), "窗口内仍拒");
        assertTrue(MsgRateLimit.checkSend(author, t0 + 60_500).allowed(), "60s 后旧时间戳全部出窗，可再发");
        for (int i = 1; i < 10; i++) {
            assertTrue(MsgRateLimit.checkSend(author, t0 + 60_500).allowed(), "新窗口重新计满 10 条");
        }
        assertFalse(MsgRateLimit.checkSend(author, t0 + 60_500).allowed(),
                "新窗口第 11 条照拒——窗口真在滑动，不是清零放行");
    }

    @Test
    void differentAuthorsHaveIndependentWindows() {
        long a = 9103L;
        long b = 9104L;
        long t0 = 3_000_000L;
        for (int i = 0; i < 10; i++) {
            assertTrue(MsgRateLimit.checkSend(a, t0 + i).allowed());
        }
        assertFalse(MsgRateLimit.checkSend(a, t0 + 11).allowed(), "作者 a 已满");
        assertTrue(MsgRateLimit.checkSend(b, t0 + 12).allowed(), "作者 b 独立计数，首条放行");
    }

    @Test
    void fourthAtAllWithinHourIsRejectedWithHourlyWording() {
        long author = 9105L;
        long t0 = 4_000_000L;
        for (int i = 0; i < 3; i++) {
            assertTrue(MsgRateLimit.checkAtAll(author, t0 + i).allowed(), "每小时前 3 次放行");
        }
        MsgRateLimit.Result fourth = MsgRateLimit.checkAtAll(author, t0 + 3);
        assertFalse(fourth.allowed(), "@全部 第 4 次被拒");
        assertEquals("@全部 发送过于频繁：每小时最多 3 次", fourth.reason(), "1001 文案");
    }

    @Test
    void atAllWindowSlidesOutAfterAnHour() {
        long author = 9106L;
        long t0 = 5_000_000L;
        for (int i = 0; i < 3; i++) {
            assertTrue(MsgRateLimit.checkAtAll(author, t0 + i).allowed());
        }
        assertFalse(MsgRateLimit.checkAtAll(author, t0 + 3_599_000).allowed(), "1 小时窗口内仍拒");
        assertTrue(MsgRateLimit.checkAtAll(author, t0 + 3_600_002).allowed(), "1 小时后旧时间戳全部出窗，可再发");
        assertTrue(MsgRateLimit.checkAtAll(author, t0 + 3_600_002).allowed());
        assertTrue(MsgRateLimit.checkAtAll(author, t0 + 3_600_002).allowed(), "新小时窗口重新计满 3 次");
        assertFalse(MsgRateLimit.checkAtAll(author, t0 + 3_600_002).allowed(), "新窗口第 4 次照拒");
    }

    // ── MsgRecipients：真库 + notification.sql SQL 目录 ─────────────────

    @Test
    void memberIdsResolvesAllAndByRole() {
        long alice = seedUser("alice5201", null);
        long bob = seedUser("bob5201", null);
        long carol = seedUser("carol5201", null);
        long project = 5201L;
        seedMember(project, alice, "MAINTAINER");
        seedMember(project, bob, "CONTRIBUTOR");
        seedMember(project, carol, "VIEWER");
        ScriptContext ctx = new ScriptContext(db);

        List<Long> all = MsgRecipients.memberIds(ctx, project, null);
        assertEquals(3, all.size(), "@全部 = 全部成员（含只读）");
        assertTrue(all.containsAll(List.of(alice, bob, carol)), "三个角色都在");
        assertEquals(List.of(bob), MsgRecipients.memberIds(ctx, project, "CONTRIBUTOR"), "@角色 按角色过滤");
        assertEquals(List.of(carol), MsgRecipients.memberIds(ctx, project, "VIEWER"));
        assertTrue(MsgRecipients.memberIds(ctx, project, "NOBODY").isEmpty(), "不存在的角色回空表");
        assertTrue(MsgRecipients.memberIds(ctx, 999L, null).isEmpty(), "别项目无成员");
    }

    @Test
    void senderRoleResolvesMembershipOrNull() {
        long alice = seedUser("alice5202", null);
        long stranger = seedUser("stranger5202", null);
        seedMember(5202L, alice, "MAINTAINER");
        ScriptContext ctx = new ScriptContext(db);

        assertEquals("MAINTAINER", MsgRecipients.senderRole(ctx, 5202L, alice), "成员行命中回角色");
        assertNull(MsgRecipients.senderRole(ctx, 5202L, stranger), "无成员行（非成员）= null");
        assertNull(MsgRecipients.senderRole(ctx, 4242L, alice), "别项目无成员行 = null");
    }

    @Test
    void userByNameOrNicknameResolvesUniqueHit() {
        long dave = seedUser("dave5203", "老戴");
        List<String> warnings = new ArrayList<>();
        Long byName = MsgRecipients.userByNameOrNickname(new ScriptContext(db), "dave5203", warnings);
        assertEquals(dave, byName, "用户名唯一命中");
        assertTrue(warnings.isEmpty(), "唯一命中无 warning");
        Long byNickname = MsgRecipients.userByNameOrNickname(new ScriptContext(db), "老戴", warnings);
        assertEquals(dave, byNickname, "昵称唯一命中（S-207 余②口径）");
        assertTrue(warnings.isEmpty());
    }

    @Test
    void userByNameOrNicknameMissAddsWarning() {
        List<String> warnings = new ArrayList<>();
        Long id = MsgRecipients.userByNameOrNickname(new ScriptContext(db), "ghost5203", warnings);
        assertNull(id, "未命中回 null");
        assertEquals(List.of("@ghost5203：没有这个成员（用户名或昵称都对不上）"), warnings, "未命中给提示不报错");
    }

    @Test
    void nicknameAmbiguityAddsWarningInsteadOfGuessing() {
        seedUser("tie1_5203", "铁蛋");
        seedUser("tie2_5203", "铁蛋");
        List<String> warnings = new ArrayList<>();
        Long id = MsgRecipients.userByNameOrNickname(new ScriptContext(db), "铁蛋", warnings);
        assertNull(id, "昵称歧义不猜人");
        assertEquals(List.of("@铁蛋：命中 2 个成员（昵称歧义），请改用用户名"), warnings, "S-207 余②的歧义口径");
    }

    @Test
    void distinctDedupsKeepingFirstSeenOrder() {
        List<Long> deduped = new ArrayList<>(MsgRecipients.distinct(List.of(9L, 4L, 9L, 7L, 4L)));
        assertEquals(List.of(9L, 4L, 7L), deduped, "去重且保持首次出现顺序（LinkedHashSet）");
        assertTrue(MsgRecipients.distinct(List.of()).isEmpty(), "空表回空集合");
    }

    // ── MsgEntrySend：处理器层（真库直调）───────────────────────────────

    @Test
    void emptyBodyIsRejectedWith1001() {
        long author = seedUser("walt5301", null);
        ScriptContext noKey = sendCtx(5301L, author, "walt5301", List.of(), new LinkedHashMap<>());
        Object missing = new MsgEntrySend().handle(noKey);
        assertEquals(1001, code(missing), "body 键缺失＝空内容");
        assertEquals("消息内容不能为空", messageOf(missing));

        ScriptContext blank = sendCtx(5301L, author, "walt5301", List.of(), body("   "));
        Object whitespace = new MsgEntrySend().handle(blank);
        assertEquals(1001, code(whitespace), "空白正文 trim 后＝空内容");
        assertEquals(0, db.count("select count(*) from msg_entry", List.of()), "拒绝时不落库");
    }

    @Test
    void missingUserIsRejectedWith1001() {
        ScriptContext anonymous = sendCtx(5302L, 0L, null, null, body("没有身份"));
        Object out = new MsgEntrySend().handle(anonymous);
        assertEquals(1001, code(out));
        assertEquals("缺少当前用户", messageOf(out));
        assertEquals(0, db.count("select count(*) from msg_entry", List.of()), "拒绝时不落库");
    }

    @Test
    void atAllByNonMaintainerIsRejectedWith1003() {
        long bob = seedUser("bob5303", null);
        seedMember(5303L, bob, "CONTRIBUTOR");
        Object out = new MsgEntrySend().handle(
                sendCtx(5303L, bob, "bob5303", List.of(), body("@全部 各位注意")));
        assertEquals(1003, code(out), "非维护者发 @全部 被硬闸门拒");
        assertEquals("@全部 仅项目维护者（MAINTAINER）或平台管理员可发", messageOf(out));
        assertEquals(0, db.count("select count(*) from msg_channel", List.of()), "拒绝时不建频道");
        assertEquals(0, db.count("select count(*) from msg_entry", List.of()), "拒绝时不落库");
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "拒绝时不投递");
    }

    @Test
    void atAllByMaintainerDeliversAndImplicitChannelIsCreatedOnce() {
        long project = 5304L;
        long mint = seedUser("mint5304", null);
        long nora = seedUser("nora5304", null);
        long otto = seedUser("otto5304", null);
        seedMember(project, mint, "MAINTAINER");
        seedMember(project, nora, "CONTRIBUTOR");
        seedMember(project, otto, "VIEWER");

        Object first = new MsgEntrySend().handle(
                sendCtx(project, mint, "mint5304", List.of(), body("@全部 上线提醒")));
        assertEquals(0, code(first), "维护者发 @全部 成功");
        Map<String, Object> data = dataOf(first);
        assertEquals(2, ((Number) data.get("recipients")).intValue(), "recipients = 全部成员 − 作者");
        assertTrue(warningsOf(first).isEmpty(), "成功路径无 warning");
        long entryId = ((Number) data.get("id")).longValue();

        assertEquals(1, db.count("select count(*) from msg_channel where project_id = ?", List.of(project)),
                "隐式建频道一次");
        Map<String, Object> channel = db.one(
                "select topic, created_by from msg_channel where project_id = ?", List.of(project));
        assertNull(channel.get("topic"), "默认频道 topic 空");
        assertEquals("mint5304", channel.get("created_by"), "created_by 落作者名");

        Map<String, Object> entry = db.one(
                "select body, author_id, mentions_json from msg_entry where id = ?", List.of(entryId));
        assertEquals("@全部 上线提醒", entry.get("body"));
        assertEquals(mint, ((Number) entry.get("author_id")).longValue());
        String mentions = String.valueOf(entry.get("mentions_json"));
        assertTrue(mentions.contains(String.valueOf(nora)) && mentions.contains(String.valueOf(otto)),
                "mentions_json 落已解析收件人");
        assertFalse(mentions.contains(String.valueOf(mint)), "作者不进 mentions");

        assertEquals(1, inAppOf(nora), "站内投递落 me_message");
        assertEquals(1, inAppOf(otto));
        assertEquals(0, inAppOf(mint), "作者自己不收");
        assertEquals("msg.mentioned",
                db.one("select category from me_message where recipient_id = ?", List.of(nora)).get("category"));

        Object second = new MsgEntrySend().handle(
                sendCtx(project, mint, "mint5304", List.of(), body("@全部 第二条")));
        assertEquals(0, code(second), "第二次发送成功");
        assertEquals(1, db.count("select count(*) from msg_channel where project_id = ?", List.of(project)),
                "第二次发不重复建频道");
        assertEquals(2, db.count("select count(*) from msg_entry", List.of()), "消息流两条");
        assertEquals(2, inAppOf(nora), "第二次投递照常");
    }

    @Test
    void handlerRejectsEleventhSendWithinMinute() {
        long project = 5305L;
        long rapid = seedUser("rapid5305", null);
        seedMember(project, rapid, "CONTRIBUTOR");
        for (int i = 1; i <= 10; i++) {
            Object out = new MsgEntrySend().handle(
                    sendCtx(project, rapid, "rapid5305", List.of(), body("普通消息 " + i)));
            assertEquals(0, code(out), "第 " + i + " 条放行");
        }
        Object eleventh = new MsgEntrySend().handle(
                sendCtx(project, rapid, "rapid5305", List.of(), body("普通消息 11")));
        assertEquals(1001, code(eleventh), "第 11 条被频控拒");
        assertEquals("发送过于频繁：每分钟最多 10 条，请稍后再试", messageOf(eleventh));
        assertEquals(10, db.count("select count(*) from msg_entry", List.of()), "超限的消息不落库");
    }

    @Test
    void handlerRejectsFourthAtAllWithinHour() {
        long project = 5306L;
        long chatty = seedUser("chatty5306", null);
        long pina = seedUser("pina5306", null);
        seedMember(project, chatty, "MAINTAINER");
        seedMember(project, pina, "CONTRIBUTOR");
        for (int i = 1; i <= 3; i++) {
            Object out = new MsgEntrySend().handle(
                    sendCtx(project, chatty, "chatty5306", List.of(), body("@全部 第 " + i + " 次")));
            assertEquals(0, code(out), "每小时前 3 次 @全部 放行");
        }
        Object fourth = new MsgEntrySend().handle(
                sendCtx(project, chatty, "chatty5306", List.of(), body("@全部 第 4 次")));
        assertEquals(1001, code(fourth), "@全部 每小时 3 次的上限在处理器层生效");
        assertEquals("@全部 发送过于频繁：每小时最多 3 次", messageOf(fourth));
        assertEquals(3, db.count("select count(*) from msg_entry", List.of()), "超限的 @全部 不落库");
    }

    @Test
    void roleMentionResolvesProjectRoleRecipients() {
        long project = 5307L;
        long rene = seedUser("rene5307", null);
        long sara = seedUser("sara5307", null);
        seedMember(project, rene, "MAINTAINER");
        seedMember(project, sara, "VIEWER");
        Object out = new MsgEntrySend().handle(
                sendCtx(project, rene, "rene5307", List.of(), body("@角色:VIEWER 请查看验收结果")));
        assertEquals(0, code(out));
        assertEquals(1, ((Number) dataOf(out).get("recipients")).intValue(), "@角色 命中该角色成员");
        assertTrue(warningsOf(out).isEmpty());
        assertEquals(1, inAppOf(sara), "被 @ 的角色成员收到投递");
        assertEquals(0, inAppOf(rene), "作者不收");
    }

    @Test
    void memberMentionDeliversToUniqueHitWithoutSelf() {
        long project = 5308L;
        long tom = seedUser("tom5308", null);
        long viva = seedUser("viva5308", null);
        seedMember(project, tom, "CONTRIBUTOR");
        seedMember(project, viva, "CONTRIBUTOR");
        Object out = new MsgEntrySend().handle(sendCtx(project, tom, "tom5308", List.of(),
                body("帮我看下 @成员:viva5308 顺便 @成员:tom5308 这个问题")));
        assertEquals(0, code(out));
        assertEquals(1, ((Number) dataOf(out).get("recipients")).intValue(), "作者 @ 自己不计入收件人");
        assertEquals(1, inAppOf(viva), "@成员 唯一命中收到投递");
        assertEquals(0, inAppOf(tom), "作者 @ 自己不落站内");
        assertEquals(1, db.count("select count(*) from me_message where category = 'msg.mentioned'", List.of()),
                "me_message 落行数 = 收件人数");
    }

    @Test
    void unknownMentionGoesToWarningsWithoutFailing() {
        long project = 5309L;
        long walt = seedUser("walt5309", null);
        long yuri = seedUser("yuri5309", null);
        seedMember(project, walt, "MAINTAINER");
        seedMember(project, yuri, "CONTRIBUTOR");
        Object out = new MsgEntrySend().handle(sendCtx(project, walt, "walt5309", List.of(),
                body("通知 @神秘人 和 @成员:ghost5309 跟进一下")));
        assertEquals(0, code(out), "未识别写法不报错，消息照发");
        List<String> ws = warningsOf(out);
        assertEquals(2, ws.size(), "两条提示：未识别写法 + 成员未命中");
        assertEquals("@神秘人", ws.get(0), "未登记的 @ 写法进 warnings");
        assertEquals("@ghost5309：没有这个成员（用户名或昵称都对不上）", ws.get(1), "成员未命中进 warnings");
        assertEquals(0, ((Number) dataOf(out).get("recipients")).intValue(), "无人被解析成收件人");
        assertEquals(1, db.count("select count(*) from msg_entry", List.of()), "消息本体照常落库");
        assertEquals(0, db.count("select count(*) from me_message", List.of()), "无人被投递");
    }

    /** Result 记录的形状（收件人集合 + 提示清单）——记录型构造行一并入覆盖。 */
    @Test
    void recipientResultRecordCarriesRecipientsAndWarnings() {
        MsgRecipients.Result r = new MsgRecipients.Result(
                new java.util.LinkedHashSet<>(List.of(7L, 3L)), List.of("提示"));
        assertEquals(List.of(7L, 3L), new ArrayList<>(r.recipientIds()), "收件人集合按传入保序");
        assertEquals(List.of("提示"), r.warnings(), "提示清单原样携带");
    }
}
