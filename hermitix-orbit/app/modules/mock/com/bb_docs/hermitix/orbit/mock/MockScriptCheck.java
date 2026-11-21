package com.bb_docs.hermitix.orbit.mock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **挡板脚本的静态检查**（S-221，并入 S-183）：保存 / 打包时拦住不合规的脚本。
 *
 * <p><b>它检查什么</b>：一笔交易挂的脚本（{@code main.groovy}）会不会**出事**——
 * 死循环、危险 API、结构坏掉。检查结果分两级：<b>ERROR</b>（禁保存 / 禁打包）、
 * <b>WARN</b>（只提示）。</p>
 *
 * <p><b>为什么不引真正的 Groovy 解析器</b>：{@code org.apache.groovy} 约 8MB，
 * 且**把整套 JVM 脚本执行能力拖进平台**——与「平台不执行脚本、只做管理台与配置台」
 * 的定位<b>直接冲突</b>（这是边界问题，不是体积问题）。故 groovy 侧做
 * <b>结构契约检查</b>：逐行扫描 + 括号配平 + 危险 API 名单。
 * <b>不假装有解析器</b>——规则表里明确标着「语法层未覆盖 groovy」。</p>
 *
 * <p><b>规则外置</b>：规则集存在平台基础配置（{@code sys_config} 的
 * {@code mock.script.rules}）里，格式 {@code code|level|language|message}，
 * 多条用 {@code ;} 分隔。取不到时用 {@link #DEFAULT_RULES} 内置兜底
 * （<b>可被数据压制</b>，同其他配置项的范式）。</p>
 *
 * <p><b>行号怎么来</b>：逐行扫描时记录命中行号；括号配平给出<b>首次失衡的行</b>。
 * 这比此前「整段 {@code contains} 嗅探」精确一个量级，且不需要解析器。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
public class MockScriptCheck {

    /** 规则集在平台基础配置里的键。 */
    static final String RULES_CONFIG_KEY = "mock.script.rules";

    /** 级别：不合规，禁保存 / 禁打包。 */
    static final String LEVEL_ERROR = "ERROR";
    /** 级别：可疑，只提示。 */
    static final String LEVEL_WARN = "WARN";

    /**
     * 内置规则集（兜底；可被 {@code sys_config} 覆盖）。
     *
     * <p>格式：{@code code|level|language|message}，多条用<b>半角分号</b> {@code ;} 分隔。
     * <b>分隔符必须是半角</b>——全角「；」切不开（解析器按半角切），
     * 一整串会被当成一条规则：<b>规则码对上了、但只有第一条生效</b>，
     * 其余规则**静默不跑**。这类错最难查，故在此写明。</p>
     *
     * <p><b>首批只收「会真出事」的六条</b>，不求全——
     * 规则收得越多、误报越多，闸门就越容易被绕过去（用户习惯性忽略 → 真问题也被忽略）。</p>
     */
    static final String DEFAULT_RULES =
                        // **language 收窄为 groovy（S-182 P1，40 册 §八）**：lua 脚本没有 execute——
            // language=* 会在保存/打包双闸把 OpenResty 的 lua 误拦（运行时根本不可用）。
            // L1 风险规则（死循环/危险 API）仍 language=* 对 lua 生效。
            "MOCK.CONTRACT.EXECUTE_MISSING|ERROR|groovy|脚本须定义 execute(request, response) 方法（disguiser 交易契约入口）;"
            + "MOCK.RISK.INFINITE_LOOP|ERROR|*|检测到无出口的死循环（while(true) 且循环体内没有 break / return）;"
            + "MOCK.RISK.PROCESS_CALL|ERROR|*|脚本里出现危险调用（%s）——挡板脚本不该碰进程与系统调用;"
            + "MOCK.RISK.FILE_WRITE|ERROR|*|脚本里出现文件写入调用（%s）——挡板脚本只该产出响应;"
            + "MOCK.SYNTAX.BRACKET_UNBALANCED|ERROR|groovy|括号配平失败（首次失衡在第 %d 行）;"
            + "MOCK.SYNTAX.STRING_UNTERMINATED|ERROR|groovy|字符串字面量未闭合（第 %d 行起）";

    /** 一条规则。 */
    static final class Rule {
        /** 规则码（如 {@code MOCK.RISK.INFINITE_LOOP}）。 */
        final String code;
        /** 级别（{@link #LEVEL_ERROR} / {@link #LEVEL_WARN}）。 */
        final String level;
        /** 适用语言（{@code *} 表示全部）。 */
        final String language;
        /** 消息模板（可含 {@code %s} / {@code %d} 占位）。 */
        final String message;

        Rule(String code, String level, String language, String message) {
            this.code = code;
            this.level = level;
            this.language = language;
            this.message = message;
        }

        /** 规则是否适用于该语言（{@code *} 表示全部）。 */
        boolean appliesTo(String language) {
            return "*".equals(this.language) || this.language.equals(language);
        }
    }

    /** 一处违规。 */
    public static final class Violation {
        /** 规则码。 */
        public final String code;
        /** 级别。 */
        public final String level;
        /** 命中行号（1 起；0 表示「整篇」而非某一行）。 */
        public final int line;
        /** 给用户看的原因。 */
        public final String reason;

        Violation(String code, String level, int line, String reason) {
            this.code = code;
            this.level = level;
            this.line = line;
            this.reason = reason;
        }

        /** 是否阻断（ERROR 阻断，WARN 不阻断）。 */
        public boolean blocking() {
            return LEVEL_ERROR.equals(level);
        }

        /** 可序列化的形状（给接口回给前端）。 */
        Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("code", code);
            out.put("level", level);
            out.put("line", line);
            out.put("reason", reason);
            return out;
        }
    }

    /**
     * 检查一段脚本，返回全部违规（ERROR 与 WARN 都在内）。
     *
     * @param script  脚本文本（{@code main.groovy}）
     * @param language 脚本语言（{@code groovy} / {@code lua} / …）
     * @param rules   规则集（由 {@link #rulesOf} 解析而来）
     */
    public static List<Violation> check(String script, String language, List<Rule> rules) {
        List<Violation> found = new ArrayList<>();
        String body = script == null ? "" : script;
        String lang = language == null || language.isBlank() ? "groovy" : language.trim().toLowerCase(Locale.ROOT);
        List<String> lines = splitLines(body);

        for (Rule rule : rules) {
            if (!rule.appliesTo(lang)) {
                continue;
            }
            switch (rule.code) {
                case "MOCK.CONTRACT.EXECUTE_MISSING" -> checkExecuteMissing(rule, body, found);
                case "MOCK.RISK.INFINITE_LOOP" -> checkInfiniteLoop(rule, lines, found);
                case "MOCK.RISK.PROCESS_CALL" -> checkDangerousCall(rule, lines, PROCESS_CALLS, found);
                case "MOCK.RISK.FILE_WRITE" -> checkDangerousCall(rule, lines, FILE_WRITE_CALLS, found);
                case "MOCK.SYNTAX.BRACKET_UNBALANCED" -> checkBrackets(rule, lines, found);
                case "MOCK.SYNTAX.STRING_UNTERMINATED" -> checkStrings(rule, lines, found);
                default -> {
                    // **未知规则码**：不静默跳过——规则表是外置的，写错一个码就等于
                    // 那条规则**永远不生效**（用户以为配了，实际没跑）。故报一条 WARN。
                    found.add(new Violation(rule.code, LEVEL_WARN, 0,
                            "规则码不认识（配置里的规则集可能有笔误）：" + rule.code));
                }
            }
        }
        return found;
    }

    // ── 各条规则 ────────────────────────────────────────────────────────

    /**
     * 契约检查：须有 {@code execute(request, response)} 定义。
     *
     * <p><b>比此前严格一层</b>：此前是 {@code scriptBody.contains("def execute")}
     * 的<b>子串嗅探</b>——注释里写一句「// def execute」也能过、写了 {@code execute}
     * 但没有定义体也能过。本条要求<b>定义形态</b>（{@code def execute} / {@code void execute}
     * / {@code def execute(...)} 后跟参数表），且**注释行不算</b>。</p>
     */
    private static void checkExecuteMissing(Rule rule, String body, List<Violation> found) {
        for (String raw : splitLines(body)) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (isExecuteDefinition(line)) {
                return;
            }
        }
        found.add(new Violation(rule.code, rule.level, 0, rule.message));
    }

    /** 这一行是不是 {@code execute} 的定义（不是调用、不是注释、不是字符串里提到）。 */
    private static boolean isExecuteDefinition(String line) {
        // 形态：`def execute(` / `void execute(` / `def execute (` / `public void execute(`
        int paren = line.indexOf("execute");
        if (paren < 0) {
            return false;
        }
        // 定义前只能是修饰符与返回类型（不能有 `=` → 那是赋值；不能有 `.` → 那是方法调用）
        String before = line.substring(0, paren).trim();
        if (before.isEmpty() || before.contains("=") || before.contains(".") || before.contains("(")) {
            return false;
        }
        // 定义后紧跟参数表
        String after = line.substring(paren + "execute".length()).trim();
        return after.startsWith("(");
    }

    /**
     * 死循环检查：{@code while(true)} / {@code while (true)} 且<b>循环体内没有出口</b>。
     *
     * <p><b>怎么找循环体</b>：从 {@code while} 那一行起，向下找**大括号配平**
     * （{@code { … }}）的结束位置——那是循环体；体内若有 {@code break} 或 {@code return}
     * 即视为<b>有出口</b>（不报）。</p>
     *
     * <p><b>为什么不做真控制流分析</b>：那需要 AST（groovy 侧没有，见类注释）。
     * 本条是<b>启发式</b>——宁可漏报也不误报：误报会让用户学会忽略警告，
     * 那比漏报更糟（真问题也会被忽略）。</p>
     */
    private static void checkInfiniteLoop(Rule rule, List<String> lines, List<Violation> found) {
        for (int i = 0; i < lines.size(); i++) {
            String line = stripComment(lines.get(i)).trim();
            if (!isInfiniteWhile(line)) {
                continue;
            }
            int end = blockEnd(lines, i);
            boolean hasExit = false;
            for (int j = i; j <= end && j < lines.size(); j++) {
                String body = stripComment(lines.get(j)).trim();
                // **词边界匹配**：`break` / `return` 要么在行首，要么前面是标点/空白
                // （`{ break }` 这种同行写法也要认）。故用正则找「独立成词」的出现。
                if (j != i && (hasKeyword(body, "break") || hasKeyword(body, "return"))) {
                    hasExit = true;
                    break;
                }
            }
            if (!hasExit) {
                found.add(new Violation(rule.code, rule.level, i + 1, rule.message));
            }
        }
    }

    /** 是不是 {@code while(true)}（允许空格与大小写）。 */
    private static boolean isInfiniteWhile(String line) {
        String normalized = line.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        return normalized.startsWith("while(true)") || normalized.startsWith("while(true){")
                || normalized.startsWith("for(;;)");
    }

    /**
     * 这一行里有没有<b>独立成词</b>的关键字（{@code break} / {@code return}）。
     *
     * <p><b>为什么要词边界</b>：{@code breakpoint} 里有 {@code break}、{@code returnValue} 里有
     * {@code return}——按子串判会把它们当成出口，<b>漏报</b>死循环。
     * 故要求关键字前后不是「标识符字符」（字母 / 数字 / 下划线 / 美元号）。</p>
     */
    private static boolean hasKeyword(String line, String keyword) {
        int from = 0;
        while (true) {
            int at = line.indexOf(keyword, from);
            if (at < 0) {
                return false;
            }
            boolean beforeOk = at == 0 || !isIdentifierChar(line.charAt(at - 1));
            int after = at + keyword.length();
            boolean afterOk = after >= line.length() || !isIdentifierChar(line.charAt(after));
            if (beforeOk && afterOk) {
                return true;
            }
            from = at + 1;
        }
    }

    /** 是不是标识符字符（字母 / 数字 / 下划线 / 美元号）。 */
    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * 找从 {@code startLine} 起的大括号块的结束行（配平计数）。
     *
     * <p>找不到配平（缺右括号）时返回<b>最后一行</b>——宁可扫到文末，也不能跳过。</p>
     */
    private static int blockEnd(List<String> lines, int startLine) {
        int depth = 0;
        boolean opened = false;
        for (int i = startLine; i < lines.size(); i++) {
            String line = maskStrings(stripComment(lines.get(i))).masked();
            for (char c : line.toCharArray()) {
                if (c == '{') {
                    depth++;
                    opened = true;
                } else if (c == '}') {
                    depth--;
                }
            }
            if (opened && depth <= 0) {
                return i;
            }
        }
        return lines.size() - 1;
    }

    /** 危险调用名单：进程 / 系统调用。 */
    static final List<String> PROCESS_CALLS = List.of(
            "System.exit", "Runtime.getRuntime().exec", "Runtime.exec", "os.execute", "io.popen",
            "ProcessBuilder", "Process ");

    /** 危险调用名单：文件写入。 */
    static final List<String> FILE_WRITE_CALLS = List.of(
            "io.open", "FileWriter", "FileOutputStream", "Files.write", "Files.newOutputStream");

    /**
     * 危险调用检查：命中名单里的任一标识符即报。
     *
     * <p>命中时把<b>实际命中的那个名字</b>放进消息（{@code %s} 占位）——
     * 只说「出现危险调用」用户不知道是哪一行、哪个调用；给出名字才能定位。</p>
     */
    private static void checkDangerousCall(Rule rule, List<String> lines, List<String> names, List<Violation> found) {
        for (int i = 0; i < lines.size(); i++) {
            String line = stripComment(lines.get(i));
            if (line.isEmpty()) {
                continue;
            }
            for (String name : names) {
                if (line.contains(name)) {
                    found.add(new Violation(rule.code, rule.level, i + 1,
                            String.format(rule.message, name)));
                    break;
                }
            }
        }
    }

    /**
     * 括号配平检查：{@code ( ) [ ] { }} 三对都要配平。
     *
     * <p>报<b>首次失衡的行</b>——从第一行开始按行累计计数，某行让计数变成负数
     * （多了右括号）或文件结束时计数仍 > 0（少了右括号），那一行就是失衡点。</p>
     */
    private static void checkBrackets(Rule rule, List<String> lines, List<Violation> found) {
        int round = 0;
        int square = 0;
        int curly = 0;
        for (int i = 0; i < lines.size(); i++) {
            // 字符串感知：引号字面量内的字符不计括号（S-274 批修复）
            String line = maskStrings(stripComment(lines.get(i))).masked();
            for (char c : line.toCharArray()) {
                switch (c) {
                    case '(' -> round++;
                    case ')' -> round--;
                    case '[' -> square++;
                    case ']' -> square--;
                    case '{' -> curly++;
                    case '}' -> curly--;
                    default -> {
                        // 不是括号字符
                    }
                }
            }
            if (round < 0 || square < 0 || curly < 0) {
                found.add(new Violation(rule.code, rule.level, i + 1,
                        String.format(rule.message, i + 1)));
                return;
            }
        }
        if (round > 0 || square > 0 || curly > 0) {
            int last = lines.isEmpty() ? 1 : lines.size();
            found.add(new Violation(rule.code, rule.level, last,
                    String.format(rule.message, last)));
        }
    }

    /**
     * 字符串未闭合检查：单引号 / 双引号成对。
     *
     * <p>只查<b>行内</b>的配对（多行字符串在 groovy 里是三引号，那属于「引号成对」
     * 的另一种形态，本条不误报）。</p>
     */
    private static void checkStrings(Rule rule, List<String> lines, List<Violation> found) {
        for (int i = 0; i < lines.size(); i++) {
            String line = stripComment(lines.get(i));
            // 字符串感知：行尾仍在字符串里 = 引号未闭合（转义引号由扫描器正确跳过）
            if (maskStrings(line).openAtEol()) {
                found.add(new Violation(rule.code, rule.level, i + 1,
                        String.format(rule.message, i + 1)));
                return;
            }
    }


    }

    // ── 规则集与工具 ────────────────────────────────────────────────────

    /**
     * 取规则集：先读平台基础配置，取不到（或解析不出规则）回落内置。
     *
     * @param reader 读配置的函数（传 null 表示「没有配置可读」）
     */
    public static List<Rule> rulesOf(ConfigReader reader) {
        String raw = null;
        if (reader != null) {
            raw = reader.read(RULES_CONFIG_KEY);
        }
        List<Rule> rules = parseRules(raw);
        return rules.isEmpty() ? parseRules(DEFAULT_RULES) : rules;
    }

    /** 读一个配置值（返回 null 表示取不到）。 */
    public interface ConfigReader {
        String read(String key);
    }

    /**
     * 解析规则集文本。
     *
     * <p>格式：每条一行 {@code code|level|language|message}，多条用 {@code ;} 分隔。
     * 解析不出来（空 / 全是残缺行）的条目<b>跳过</b>——残缺的一条规则不该让整份规则集失效。</p>
     */
    static List<Rule> parseRules(String raw) {
        List<Rule> rules = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return rules;
        }
        for (String item : raw.split(";")) {
            String trimmed = item.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\|", 4);
            if (parts.length < 4) {
                continue;
            }
            String code = parts[0].trim();
            String level = parts[1].trim().toUpperCase(Locale.ROOT);
            String language = parts[2].trim().toLowerCase(Locale.ROOT);
            String message = parts[3].trim();
            if (code.isEmpty() || message.isEmpty()) {
                continue;
            }
            if (!LEVEL_ERROR.equals(level) && !LEVEL_WARN.equals(level)) {
                // 级别不认识 → 当 WARN（宽松比严格好：**拦错了比漏拦了更招人烦**）
                level = LEVEL_WARN;
            }
            rules.add(new Rule(code, level, language.isEmpty() ? "*" : language, message));
        }
        return rules;
    }

    /** 拆行（保留空行——行号要对得上）。 */
    static List<String> splitLines(String body) {
        return Arrays.asList(body.split("\r\n|\n|\r", -1));
    }

    /**
     * 去掉行内注释。
     *
     * <p><b>只认 {@code //} 与 {@code #}</b>（groovy 的 {@code #} 是 shebang / 注释）。
     * 不处理字符串里的 {@code //}（如 {@code "http://x"}）——那是误伤，
     * 但比「把 URL 当注释截断」轻：截断只影响本行的检查，不影响别的行。</p>
     */
    /** 一行的扫描结果：引号字面量内字符替换为空格后的掩码 + 行尾是否仍在字符串里。 */
    private record LineScan(String masked, boolean openAtEol) { }

    /**
     * 字符串感知逐字符扫描（修复：括号配平不跳过字符串字面量——mock 脚本返回 JSON 时
     * body('{"from"}') 的花括号被计入配平 → 误拒保存）。
     * 引号字面量内（'…' / "…"）一切字符替换为空格（引号本身保留）；
     * 反斜杠转义跳过下一字符；三引号字符串暂不支持（已知限制）。
     */
    private static LineScan maskStrings(String line) {
        StringBuilder masked = new StringBuilder(line.length());
        char openQuote = 0;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) {
                masked.append(openQuote != 0 ? ' ' : c);
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                masked.append(openQuote != 0 ? ' ' : c);
                continue;
            }
            if (openQuote != 0) {
                if (c == openQuote) {
                    openQuote = 0;
                    masked.append(c);
                } else {
                    masked.append(' ');
                }
                continue;
            }
            if (c == '\'' || c == '\"') {
                openQuote = c;
                masked.append(c);
                continue;
            }
            masked.append(c);
        }
        return new LineScan(masked.toString(), openQuote != 0);
    }

    /** 在掩码行上找第一条注释（// 或 #）的起点——字符串内的不算。返回 -1 表示无注释。 */
    private static int firstCommentIndex(String maskedLine) {
        int slash = maskedLine.indexOf("//");
        int hash = maskedLine.indexOf('#');
        if (slash >= 0 && hash >= 0) {
            return Math.min(slash, hash);
        }
        return slash >= 0 ? slash : hash;
    }

    static String stripComment(String line) {
        // 字符串感知（修复误伤：字符串里的 "//"（如 URL）不再是注释）
        String masked = maskStrings(line).masked();
        int cut = firstCommentIndex(masked);
        return cut < 0 ? line : line.substring(0, cut);
    }
}
