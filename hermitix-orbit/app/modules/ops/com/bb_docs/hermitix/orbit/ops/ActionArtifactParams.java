package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * **「动作引用制品」后的参数自动带出**（S-234 P1）。
 *
 * <p><b>要解决什么</b>：动作引用了某个制品（挡板运行时 jar），那这条动作的命令里
 * 就要用到它的**匿名下载令牌**（{@code {token}}）与**文件名**（{@code {jar}}）。
 * 此前这两样**全靠人手抄**——用户先去制品库把令牌查出来，再粘进动作的参数声明里。
 * 抄错不报错（令牌是 32 位十六进制，抄错一位要到目标机拉包失败才暴露）。
 *
 * <p><b>做法</b>：保存动作时若选了制品，服务端**查出令牌与文件名**，
 * 写进参数声明里对应参数的缺省值——于是：
 * <ul>
 *   <li>用户不用手抄；</li>
 *   <li>制品换版本 ⇒ 动作引用的**是具体那一行**（含令牌）⇒ 版本可追；</li>
 *   <li>缺参时后端用缺省值兜底（S-234 P1 另一条：{@code defaultValue} 后端也读），
 *       ⇒ 绕过前端直调 API 也不会渲染出带 {@code {jar}} 的命令。</li>
 * </ul>
 *
 * <p><b>只带出、不覆盖</b>：参数声明里**用户自己填的缺省值优先**——
 * 用户的显式选择比自动带出更权威。自动带出只填**没有缺省值**的那些参数。
 *
 * <p><b>令牌从哪来</b>：制品库的 {@code artifact.detail}（含 downloadToken）。
 * 制品库插件没启用 ⇒ 回**明确错误 1008**（点用点检），不静默——
 * 那正是「动作引用制品」这条关系要成立的前提。
 *
 * @author aspinacher
 * @since 2026-11-10
 */
public final class ActionArtifactParams {

    private ActionArtifactParams() {
    }

    /** 参数名 → 制品上的哪个字段。**参数名与内置动作模板里的一致**（token / jar）。 */
    private static final Map<String, String> PARAM_TO_FIELD = new LinkedHashMap<>();

    static {
        PARAM_TO_FIELD.put("token", "downloadToken");
        PARAM_TO_FIELD.put("jar", "filename");
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 把制品的令牌与文件名带进参数声明（**只填空缺，不覆盖**）。
     *
     * @param ctx 当前请求上下文
     * @param artifactId 制品 id
     * @param declarations 动作的参数声明（JSON 数组文本）——可为 null
     * @return 带出后的参数声明文本（原样返回的情形＝没有可带出的参数）
     */
    public static String enrich(ScriptContext ctx, long artifactId, String declarations) {
        Map<String, Object> values = valuesOf(ctx, artifactId);
        if (values.isEmpty()) {
            return declarations;
        }
        List<Map<String, Object>> rows = parse(declarations);
        if (rows.isEmpty()) {
            // **没有参数声明就没有可带出的位置**——不凭空造声明
            // （凭空造会把用户的动作表单塞满他不认的参数）。
            return declarations;
        }
        boolean changed = false;
        for (Map<String, Object> row : rows) {
            Object name = row.get("name");
            if (name == null) {
                continue;
            }
            String field = PARAM_TO_FIELD.get(String.valueOf(name));
            if (field == null) {
                continue;
            }
            Object value = values.get(field);
            if (value == null) {
                continue;
            }
            Object current = row.get("defaultValue");
            // **用户填的缺省值优先**——只填空缺（null / 空串）。
            if (current == null || String.valueOf(current).isEmpty()) {
                row.put("defaultValue", String.valueOf(value));
                changed = true;
            }
        }
        if (!changed) {
            return declarations;
        }
        return MAPPER.writeValueAsString(rows);
    }

    /** 制品上要带出的值（令牌 + 文件名）。取不到就回空表（**不抛**）。 */
    private static Map<String, Object> valuesOf(ScriptContext ctx, long artifactId) {
        Map<String, Object> values = new LinkedHashMap<>();
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("artifact.detail"), Arrays.asList(artifactId));
            if (row == null) {
                return values;
            }
            Object token = row.get("downloadToken");
            Object filename = row.get("filename");
            if (token != null) {
                values.put("downloadToken", token);
            }
            if (filename != null) {
                values.put("filename", filename);
            }
        } catch (RuntimeException ignored) {
            // 制品库没启用 / 表不在 ⇒ 带不出值，参数声明保持原样
            // （**保存动作不该因此失败**：引用关系已经由 artifact_id 记下了，
            //  参数带出只是「省得手抄」的便利）
        }
        return values;
    }

    /** 解析参数声明（JSON 数组）。解析不了就回空表（保持原样，不猜）。 */
    private static List<Map<String, Object>> parse(String declarations) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (declarations == null || declarations.isBlank()) {
            return rows;
        }
        try {
            // **Jackson 3**：`readTree` 回 `Object`、树遍历 API 也变了 ⇒ 直接读成 List<Map>。
            Object parsed = MAPPER.readValue(declarations, List.class);
            if (!(parsed instanceof List<?> items)) {
                return rows;
            }
            for (Object item : items) {
                if (item instanceof Map<?, ?> row) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    row.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    rows.add(copy);
                }
            }
        } catch (Exception ignored) {
            // 参数声明坏了：原样保留，不覆盖用户的输入
        }
        return rows;
    }
}
