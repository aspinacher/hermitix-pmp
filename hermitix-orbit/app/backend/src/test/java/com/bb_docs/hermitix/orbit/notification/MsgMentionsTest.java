package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-88 P1：`@ 指令` 解析纯函数单测（词法定界复用 S-207 口径——**`@` 前一字符不是词字符**才算）。
 *
 * @author aspinacher
 * @since 2026-11-13
 */
class MsgMentionsTest {

    private List<String> kinds(MsgMentions.Result r) {
        return r.tokens().stream().map(MsgMentions.Token::kind).toList();
    }

    @Test
    void parsesAllRoleMember() {
        MsgMentions.Result r = MsgMentions.parse("看 @全部 和 @角色:MAINTAINER 还有 @成员:alice");
        assertTrue(r.hasAll(), "应有 @全部");
        assertEquals(List.of("MAINTAINER"), r.roles());
        assertEquals(List.of("alice"), r.members());
        assertTrue(r.unknown().isEmpty(), "无未识别写法");
    }

    @Test
    void emailLikeTextIsNotAMention() {
        MsgMentions.Result r = MsgMentions.parse("联系 a@b.com（S-207 口径：@ 前是词字符不算）");
        assertTrue(r.tokens().isEmpty(), "邮箱不应解析出指令");
        assertTrue(r.unknown().isEmpty());
    }

    @Test
    void chinesePunctuationBeforeAtStillCounts() {
        MsgMentions.Result r = MsgMentions.parse("好，@角色:VIEWER 请关注");
        assertEquals(List.of("role"), kinds(r), "中文标点后的 @ 仍是真提及（避免 S-207 字面定界的误伤）");
        assertEquals(List.of("VIEWER"), r.roles());
    }

    @Test
    void unknownDirectiveGoesToWarningsNotTokens() {
        MsgMentions.Result r = MsgMentions.parse("@全体成员 请注意（未登记的写法当文本）");
        assertTrue(r.tokens().isEmpty());
        assertEquals(List.of("@全体成员"), r.unknown());
    }

    @Test
    void roleWithoutValueIsUnknown() {
        MsgMentions.Result r = MsgMentions.parse("@角色: 请看");
        assertTrue(r.tokens().isEmpty());
        assertEquals(List.of("@角色:"), r.unknown());
    }

    @Test
    void duplicatesAreDeduped() {
        MsgMentions.Result r = MsgMentions.parse("@成员:alice 看完找 @成员:alice");
        assertEquals(1, r.members().size(), "同指令去重");
        assertEquals(List.of("alice"), r.members());
    }

    @Test
    void leadingAtAndPunctuationBoundary() {
        MsgMentions.Result r = MsgMentions.parse("@全部 开工；（行首与括号后的 @ 都算）(@成员:bob)");
        assertTrue(r.hasAll());
        assertEquals(List.of("bob"), r.members());
    }
}
