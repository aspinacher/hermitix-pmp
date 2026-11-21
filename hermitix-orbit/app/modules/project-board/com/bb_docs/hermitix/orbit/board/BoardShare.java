package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 看板**公开分享**（`GET` / `POST` / `DELETE .../board/share`，`board:view` / `project:configure`）。
 *
 * <p>一个「项目 × 工作类型」一条 token：`GET` 读当前分享（没有则 token 为 null）；`POST` 生成 / 复用；
 * `DELETE` 撤销。匿名侧读 {@link BoardSharePublic}（`GET /api/v1/public/board/{token}`）。</p>
 */
public class BoardShare implements ApiHandler {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        if ("DELETE".equals(method)) {
            int removed = ctx.db.execute(
                    ctx.sql("project-board.share.delete"),
                    Arrays.asList(projectId, workType));
            return ctx.ok(Map.of("revoked", removed));
        }

        Map<String, Object> existing = ctx.db.one(
                ctx.sql("project-board.share.token"),
                Arrays.asList(projectId, workType));
        Map<String, Object> result = new LinkedHashMap<>();
        if (existing != null) {
            result.put("token", existing.get("token"));
            return ctx.ok(result);
        }
        if ("POST".equals(method)) {
            String token = newToken(32);
            ctx.db.insert(ctx.sql("project-board.share.insert"),
                    Arrays.asList(token, projectId, workType, ctx.now()));
            result.put("token", token);
            return ctx.ok(result);
        }
        result.put("token", null);
        return ctx.ok(result);
    }

    /** 生成 `n` 个十六进制字符的随机 token（匿名可读的口令，够长即可）。 */
    private static String newToken(int n) {
        char[] chars = new char[n];
        for (int i = 0; i < n; i++) {
            chars[i] = HEX[RANDOM.nextInt(HEX.length)];
        }
        return new String(chars);
    }
}
