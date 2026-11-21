package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.notify.NotifyKit;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * S-88 P1：会话**发消息**（`POST .../msg/entries`，需 `msg:create`——项目角色 CONTRIBUTOR 及以上）。
 *
 * <p>流程（22 册 §2.2/§2.3）：**频控** → **`@ 指令` 服务端解析**（`@全部` 权限闸：仅 MAINTAINER/管理员；
 * `@成员` 按用户名或昵称唯一命中）→ **收件人解析**（一律来自本项目成员）→ 频道**隐式建**
 * （每「项目 × 类型」一个默认频道）→ 落 `msg_entry`（mentions_json = 已解析收件人 id）→
 * **站内投递**：每个收件人（不含作者）经 `NotifyKit` 落 `me_message`（写入方唯一，S-79 红线）。
 * 响应回 `recipients` 计数与 `unknown` 提示（未识别的 @ 写法当普通文本，不报错）。</p>
 */
public class MsgEntrySend implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        Map<String, Object> body = ctx.request.body();
        String text = body.get("body") == null ? "" : body.get("body").toString().trim();
        if (text.isEmpty()) {
            return ctx.error(1001, "消息内容不能为空");
        }
        Object authorRaw = ctx.user == null ? null : ctx.user.get("userId");
        if (!(authorRaw instanceof Number n)) {
            return ctx.error(1001, "缺少当前用户");
        }
        long authorId = n.longValue();
        String authorName = ctx.user.get("username") == null ? null : ctx.user.get("username").toString();

        // 频控（S-88 §2.3）：每分钟 ≤ 10 条
        MsgRateLimit.Result rate = MsgRateLimit.checkSend(authorId, System.currentTimeMillis());
        if (!rate.allowed()) {
            return ctx.error(1001, rate.reason());
        }

        // @ 指令解析（服务端；词法定界复用 S-207 口径）
        MsgMentions.Result mentions = MsgMentions.parse(text);
        boolean atAll = mentions.hasAll();
        if (atAll) {
            // @全部 频控：每小时 ≤ 3 次
            MsgRateLimit.Result allRate = MsgRateLimit.checkAtAll(authorId, System.currentTimeMillis());
            if (!allRate.allowed()) {
                return ctx.error(1001, allRate.reason());
            }
            // @全部 权限闸：仅项目 MAINTAINER / 平台管理员（防轰炸硬闸门）
            String role = MsgRecipients.senderRole(ctx, projectId, authorId);
            boolean maintainer = "MAINTAINER".equals(role);
            if (!maintainer && !ctx.isAdmin()) {
                return ctx.error(1003, "@全部 仅项目维护者（MAINTAINER）或平台管理员可发");
            }
        }

        // 收件人解析：@全部 = 本项目全部成员；@角色:X = 该角色成员；@成员:X = 用户名/昵称唯一命中
        List<String> warnings = new ArrayList<>(mentions.unknown());
        Set<Long> recipients = new java.util.LinkedHashSet<>();
        if (atAll) {
            recipients.addAll(MsgRecipients.distinct(MsgRecipients.memberIds(ctx, projectId, null)));
        }
        for (String role : mentions.roles()) {
            recipients.addAll(MsgRecipients.distinct(MsgRecipients.memberIds(ctx, projectId, role)));
        }
        for (String name : mentions.members()) {
            Long id = MsgRecipients.userByNameOrNickname(ctx, name, warnings);
            if (id != null) {
                recipients.add(id);
            }
        }
        recipients.remove(authorId); // 作者 @ 到自己：不发

        // 频道隐式建：每「项目 × 类型」一个默认频道（topic 空）
        String now = ctx.now();
        Map<String, Object> channel = ctx.db.one(ctx.sql("notification.msgChannel.byScope"),
                List.of(projectId, workType));
        long channelId;
        if (channel == null || channel.get("id") == null) {
            // List.of 不允许 null 元素(NPE)——topic 可空,用 Arrays.asList
            channelId = ctx.db.insert(ctx.sql("notification.msgChannel.insert"),
                    Arrays.asList(projectId, workType, null, authorName, now));
        } else {
            channelId = ((Number) channel.get("id")).longValue();
        }

        // 落 entry：mentions_json = 已解析收件人 id（审计与重放）
        String mentionsJson = recipients.toString();
        long entryId = ctx.db.insert(ctx.sql("notification.msgEntry.insert"),
                List.of(channelId, authorId, text, mentionsJson, now));

        // 站内投递：每个收件人（不含作者）经 NotifyKit 落 me_message（写入方唯一，S-79 红线）
        int delivered = 0;
        for (Long recipient : recipients) {
            NotifyKit.send(ctx, recipient, "msg.mentioned",
                    "项目会话里 @ 了你", text, "msg", entryId, projectId, workType);
            delivered++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", entryId);
        result.put("recipients", delivered);
        result.put("warnings", warnings);
        return ctx.ok(result);
    }
}
