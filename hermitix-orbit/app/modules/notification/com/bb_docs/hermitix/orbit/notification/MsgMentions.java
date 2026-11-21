package com.bb_docs.hermitix.orbit.notification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S-88 P1：会话消息里的 `@ 指令` 解析（**服务端解析**，前端只做联想——22 册 §2.2）。
 *
 * <p>词法定界复用 S-207 已交付口径（`@ 前一字符不是词字符`才算提及——避免 `a@b.com` 误伤；
 * 也已实现于 TodoCommentList.MENTION）。三种指令：`@全部` / `@角色:X` / `@成员:X`；
 * 未命中的 `@xxx` 不报错（当普通文本），在解析结果里记为 unknown（响应回一条提示）。
 * 解析结果进 `mentions_json`（已解析的收件人集合，便于审计与重放）。</p>
 */
final class MsgMentions {

    private MsgMentions() {
    }

    /** 一条 @ 指令的解析结果：kind ∈ all / role / member；value 为角色码或成员名；unknown=true 表示没认出的写法。 */
    record Token(String kind, String value, boolean unknown) {
    }

    /** 解析结果：指令清单 + 未识别的写法（响应里回提示）。 */
    record Result(List<Token> tokens, List<String> unknown) {
        boolean hasAll() {
            return tokens.stream().anyMatch(t -> "all".equals(t.kind()));
        }

        List<String> roles() {
            return tokens.stream().filter(t -> "role".equals(t.kind())).map(Token::value).toList();
        }

        List<String> members() {
            return tokens.stream().filter(t -> "member".equals(t.kind())).map(Token::value).toList();
        }
    }

    /**
     * `@ 指令` 的词法：`@` 前一字符**不是词字符**（字母/数字/下划线/点/连字符；行首也算）才算真提及——
     * `a@b.com` 的 @ 前是词字符，故不算（S-207 已交付口径）。指令体到空白/标点/字符串尾为止。
     */
private static final Pattern AT_TOKEN = Pattern.compile("(^|[^A-Za-z0-9_.\\-])@([\\w\\u4e00-\\u9fa5:\\-]+)");

    static Result parse(String body) {
        List<Token> tokens = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        if (body == null || body.isEmpty()) {
            return new Result(tokens, unknown);
        }
        Matcher m = AT_TOKEN.matcher(body);
        Map<String, Token> seen = new LinkedHashMap<>();
        while (m.find()) {
            String raw = m.group(2);
            String kind;
            String value;
            if ("全部".equals(raw)) {
                kind = "all";
                value = null;
            } else if (raw.startsWith("角色:")) {
                kind = "role";
                value = raw.substring("角色:".length()).trim();
            } else if (raw.startsWith("成员:")) {
                kind = "member";
                value = raw.substring("成员:".length()).trim();
            } else {
                kind = "unknown";
                value = raw;
            }
            if ("unknown".equals(kind)) {
                if (!unknown.contains("@" + raw)) {
                    unknown.add("@" + raw);
                }
                continue;
            }
            if ("role".equals(kind) && (value == null || value.isEmpty())) {
                if (!unknown.contains("@角色:")) {
                    unknown.add("@角色:");
                }
                continue;
            }
            if ("member".equals(kind) && (value == null || value.isEmpty())) {
                if (!unknown.contains("@成员:")) {
                    unknown.add("@成员:");
                }
                continue;
            }
            Token token = new Token(kind, value, false);
            Token prev = seen.get(kind + ":" + value);
            if (prev == null) {
                seen.put(kind + ":" + value, token);
                tokens.add(token);
            }
        }
        return new Result(tokens, unknown);
    }
}
