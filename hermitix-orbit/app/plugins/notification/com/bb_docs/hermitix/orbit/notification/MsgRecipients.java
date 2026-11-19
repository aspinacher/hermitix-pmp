package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * S-88 P1：`@ 指令` 的**收件人解析**（@全部 / @角色:X / @成员:X → 用户 id 集合）。
 *
 * <p>收件人一律来自 `sys_project_member`（本项目成员；@全部 = 全部成员，含只读——22 册 §2.2）；
 * `@成员:X` 支持**用户名或昵称唯一命中**（歧义报错，闭 S-207 余②）。</p>
 */
final class MsgRecipients {

    private MsgRecipients() {
    }

    /** 解析结果：收件人 id 集合（去重、不含作者）+ 歧义/未命中提示。 */
    record Result(Set<Long> recipientIds, List<String> warnings) {
    }

    /** 项目内某角色（或全部）的成员 user id。 */
    static List<Long> memberIds(ScriptContext ctx, long projectId, String role) {
        List<Map<String, Object>> rows = role == null
                ? ctx.db.list(ctx.sql("notification.msg.members.all"), List.of(projectId))
                : ctx.db.list(ctx.sql("notification.msg.members.byRole"), List.of(projectId, role));
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("userId");
            if (id instanceof Number n) {
                ids.add(n.longValue());
            }
        }
        return ids;
    }

    /** 发者在项目里的角色（无行 = 非成员 = null）。 */
    static String senderRole(ScriptContext ctx, long projectId, long userId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("notification.msg.sender.role"),
                List.of(projectId, userId));
        return row == null || row.get("projectRole") == null ? null : row.get("projectRole").toString();
    }

    /**
     * `@成员:X`：用户名或昵称**唯一命中**（命中多个 = 歧义，回 null 并给 warning——22 册 §2.2；
     * 闭 S-207 余②的「按昵称命中与歧义报错」口径）。
     */
    static Long userByNameOrNickname(ScriptContext ctx, String name, List<String> warnings) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("notification.msg.user.byNameOrNickname"),
                List.of(name, name));
        if (rows.isEmpty()) {
            warnings.add("@" + name + "：没有这个成员（用户名或昵称都对不上）");
            return null;
        }
        if (rows.size() > 1) {
            warnings.add("@" + name + "：命中 " + rows.size() + " 个成员（昵称歧义），请改用用户名");
            return null;
        }
        Object id = rows.get(0).get("id");
        return id instanceof Number n ? n.longValue() : null;
    }

    /** 收件人 id 去重集合（LinkedHashSet 保持顺序）。 */
    static Set<Long> distinct(List<Long> ids) {
        return new LinkedHashSet<>(ids);
    }
}
