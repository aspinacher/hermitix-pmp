package com.bb_docs.hermitix.orbit.data;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * **SQL 目录**：所有 SQL 语句都住在**外部资源**里（每个插件 / 内核的 `sql/*.sql`），代码只按 **key** 引用——
 * 源码里**不含任何 SQL 字面量**。这样换语言重写时，SQL 是一份可移植的资源，不必从代码里挖。
 *
 * <p>目录文件格式（`-- name: <key>` 起一条，直到下一条或文件尾）：</p>
 * <pre>
 * -- name: note.list
 * select id, content from note where user_id = ? order by id
 *
 * -- name: note.list.keyword
 *   and content like ?
 * </pre>
 *
 * <p>key 全局唯一，约定 `<pluginId>.<名称>`（内核用 `kernel.<名称>`）。**动态 SQL**（按条件拼 WHERE）也走这里：
 * 基础语句与可选片段各占一条 key，代码里只做「key 拼接」，不出现 SQL 文本。</p>
 *
 * <p>取不到 key **直接报错**（fail fast）——打错 key 立刻暴露，而不是静默查到全表。</p>
 */
public final class SqlCatalog {

    private static final Pattern NAME = Pattern.compile("^\\s*--\\s*name:\\s*(\\S+)\\s*$");
    private static final Map<String, String> STATEMENTS = new LinkedHashMap<>();
    /** key → 来源（内核 / 插件 id）：**热加载时按来源清除**——内核目录保留、插件目录重建。 */
    private static final Map<String, String> SOURCES = new LinkedHashMap<>();
    /** 内核目录的来源名（插件热加载时保留它）。 */
    public static final String KERNEL_SOURCE = "kernel";

    private SqlCatalog() {
    }

    /**
     * 载入一段目录文本（一个 `.sql` 文件）。重复 key 视为错误（防复制粘贴撞名）。
     *
     * @param source 来源（插件 id / 文件名），报错时定位用
     */
    public static synchronized void loadText(String source, String text) {
        loadText(source, text, false);
    }

    /**
     * 载入一段目录文本；{@code override} 为真时**同 key 覆盖**已有语句（方言分层用，
     * 见 {@code PluginRuntime.loadSqlCatalog}）而非报「key 重复」。
     *
     * <p>覆盖只对**同一来源**生效：不同来源（内核 vs 插件、插件 A vs 插件 B）撞 key 仍是错误——
     * 那是真的复制粘贴撞名，静默覆盖会让「改错了文件」这类问题无声无息。</p>
     */
    public static synchronized void loadText(String source, String text, boolean override) {
        String key = null;
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\r?\n", -1)) {
            Matcher matcher = NAME.matcher(line);
            if (matcher.matches()) {
                commit(source, key, body, override);
                key = matcher.group(1);
                body.setLength(0);
            } else if (line.trim().startsWith("--")) {
                // **目录注释行**（如 `-- ===== 分区 =====`）一律跳过，不进语句体——否则会被并进上一条语句，
                // 与后续片段拼接时把片段注释掉。语句里若要写 `--` 行内注释，请放在同一行。
                continue;
            } else if (key != null) {
                body.append(line).append('\n');
            }
        }
        commit(source, key, body, override);
    }

    private static void commit(String source, String key, StringBuilder body, boolean override) {
        if (key == null) {
            return;
        }
        // **保留语句内的空白**：片段类语句（如 ` and x = ?`）靠前导空格与基础语句拼接，strip 会把它吃掉。
        // 只去掉尾部的换行——语句开头 / 结尾的空格由目录作者按需保留。
        String statement = body.toString();
        int end = statement.length();
        while (end > 0 && (statement.charAt(end - 1) == '\n' || statement.charAt(end - 1) == '\r')) {
            end--;
        }
        statement = statement.substring(0, end);
        if (statement.isBlank()) {
            throw new IllegalStateException("SQL 目录 " + source + " 里 key「" + key + "」没有语句");
        }
        String existing = STATEMENTS.get(key);
        if (existing != null) {
            boolean sameSource = source.equals(SOURCES.get(key));
            if (!(override && sameSource)) {
                throw new IllegalStateException("SQL key 重复：" + key + "（来自 " + source + "）");
            }
        }
        STATEMENTS.put(key, statement);
        SOURCES.put(key, source);
    }

    /** 按 key 取 SQL 语句；未登记即报错（fail fast）。 */
    public static String sql(String key) {
        String statement = STATEMENTS.get(key);
        if (statement == null) {
            throw new IllegalStateException("SQL 未登记：" + key);
        }
        return statement;
    }

    /** 已登记的 key 集合（自查 / 测试用）。 */
    public static Set<String> keys() {
        return STATEMENTS.keySet();
    }

    /**
     * **重建前清目录**：清掉**除给定来源外**的所有语句——插件**热加载**前调用，内核目录
     * （{@link #KERNEL_SOURCE}）保留、插件目录整批重建；否则重载会因「SQL key 重复」直接失败。
     */
    public static synchronized void resetExcept(String keptSource) {
        java.util.List<String> dropped = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : SOURCES.entrySet()) {
            if (!keptSource.equals(entry.getValue())) {
                dropped.add(entry.getKey());
            }
        }
        for (String key : dropped) {
            STATEMENTS.remove(key);
            SOURCES.remove(key);
        }
    }

    /**
     * **摘掉某一个来源**的全部语句（按 {@code source} 精确摘，不碰别的来源）。
     *
     * <p><b>它是测试装置，不是生产路径</b>——生产上「插件停用」走的是
     * {@code PluginRuntime.start()}：先 {@link #resetExcept} 整批清插件目录，再只给
     * 「已启用且依赖齐备」的插件重新登记（见 {@code PluginRuntime} 的生效循环）。
     * 所以插件真被停用时，它的 key 同样不在目录里——判据（{@link #keys()}）照样准，
     * <b>不需要</b>本方法。</p>
     *
     * <p>本方法的用处是让测试能**精确地**制造「某个插件不在」：{@link #resetExcept}
     * 会把别的插件目录也带走，而「点用点检」这类判据要验的正是
     * 「本域目录不受牵连」——故要一条只摘一个来源的口子。</p>
     *
     * <p>摘掉的 key 之后再取会 fail fast（{@link #sql} 抛「SQL 未登记」），
     * 这正是「插件不在 → 用到它的功能直接报错」的机制基础。</p>
     *
     * <p><b>要不要把它挪出内核</b>（内核只留生产真需要的）留 T-17b 一并议——
     * 本轮 S-209 承诺「内核一行不改」，故先留在内核，只把它的真实用途写准。</p>
     *
     * @return 被摘掉的 key 数量
     */
    public static synchronized int removeSource(String source) {
        java.util.List<String> dropped = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : SOURCES.entrySet()) {
            if (source.equals(entry.getValue())) {
                dropped.add(entry.getKey());
            }
        }
        for (String key : dropped) {
            STATEMENTS.remove(key);
            SOURCES.remove(key);
        }
        return dropped.size();
    }

    /** 清空整个目录（**启动重建**与测试用）。 */
    public static synchronized void clear() {
        STATEMENTS.clear();
        SOURCES.clear();
    }
}
