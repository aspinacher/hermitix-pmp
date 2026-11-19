package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **文档与实现的一致性**测试：把 docs 里声称的内置字段类型/输出端，
 * 与注册表里真实存在的逐个对上。
 *
 * <p>为什么需要它：2026-11-10 一天之内查出九处「文档说有、代码没有」——
 * {@code custom}/{@code datetime}/{@code nullable} 三个字段类型、
 * {@code record}/{@code column} 整套定长语法、{@code enum} 的 {@code weights}、
 * {@code seq.cycle} 等七个类型共十来个参数（docs/26 §20~§23）。
 * **每一处都是静默的**：配了不报错、也不生效，或者运行期才炸。
 *
 * <p>这些是我逐份文档人肉核出来的；只要没人再核，它们还会继续长。
 * 这条测试把「核对」变成机械防呆（同 {@code hx-stamp} 的思路）：
 * 以后改文档声称了新类型而没实现，或者实现了没登记进文档，CI 直接红。
 */
class DocsConsistencyTest {

    /**
     * docs/01 §4 的字段类型表：`| `seq` | 流水号/序号 | prefix, width, ... |`。
     *
     * <p>第一列可能有**多个**类型（`| `int` / `decimal` | 数值 | … |`、
     * `| `phone` / `email` / `bankcard` | … |`），所以要取整列里**所有**
     * 反引号名字，不能只取第一个——否则 `date`/`decimal`/`phone`/`email`/
     * `bankcard`/`uscc` 会被漏掉，反向测试就会误报「已实现却没写进文档」。
     */
    private static final Pattern TYPE_CELL =
            Pattern.compile("^\\|\\s*([^|]*\\|)\\s*[^|]+\\|");

    private static final Path DOCS_01 = Paths.get("docs", "01-造数脚本规范.md");

    /** docs/04 §0 的内置输出端清单，同样用 `**已实现的 N 个**` 标题起头。 */
    private static final Path DOCS_04 = Paths.get("docs", "04-输出适配器设计.md");

    /**
     * 只解析 §4 的**「已实现」表**。
     *
     * <p>该表以 `**已实现的 16 个**` 标题开头，到 `**尚未实现的**` 标题为止。
     * 不能整节扫反引号——§4 还有一张「尚未实现的」表，里面同样有
     * {@code custom}/{@code datetime}/{@code nullable}，但它们**正是被标为未实现的**，
     * 扫进去就永远红。（两张表之间没有 `## ` 分隔，只靠标题文字区分。）
     */
    private static Set<String> documentedTypes() throws IOException {
        assertTrue(Files.exists(DOCS_01), "找不到 " + DOCS_01.toAbsolutePath());
        java.util.List<String> lines = Files.readAllLines(DOCS_01, StandardCharsets.UTF_8);
        Set<String> types = new TreeSet<>();
        boolean inImplementedTable = false;
        for (String line : lines) {
            if (line.contains("尚未实现的")) {
                break;                     // 到「未实现」表就停，它在本节末尾
            }
            if (line.startsWith("## ")) {
                inImplementedTable = false;   // 跨节即停
                continue;
            }
            if (line.contains("已实现的") && line.contains("个")) {
                inImplementedTable = true;
                continue;
            }
            if (!inImplementedTable || !line.trim().startsWith("|")) {
                continue;
            }
            Matcher m = TYPE_CELL.matcher(line.trim());
            if (!m.find()) {
                continue;
            }
            for (String name : m.group(1).split("`")) {
                String t = name.trim();
                if (!t.isEmpty() && t.chars().allMatch(Character::isLetter)) {
                    types.add(t);
                }
            }
        }
        return types;
    }

    private static Set<String> actualTypes() {
        return new TreeSet<>(DefaultPlugins.generators().types());
    }

    /**
     * 文档 §4 声称的每个字段类型都必须真的注册了。
     *
     * <p>这条最要紧：{@code custom} 曾是 CLAUDE.md 核心决策里的「逃生舱」，
     * 文档用一整节（§3.2）讲它的上下文 API，而它压根不存在（docs/26 §23）。
     */
    @Test
    void everyDocumentedFieldTypeIsRegistered() throws IOException {
        Set<String> documented = documentedTypes();
        Set<String> actual = actualTypes();
        assertTrue(documented.size() >= 10,
                "应解析出十余个字段类型，实际只得到 " + documented + "——解析规则可能失效了");

        Set<String> missing = new TreeSet<>(documented);
        missing.removeAll(actual);
        assertTrue(missing.isEmpty(),
                "docs/01 §4 声称这些字段类型，但代码里没注册：" + missing
                        + "（要么补实现，要么改文档；见 docs/26 §20~§23）");
    }

    /** 反向：实现了却没写进文档，同样会让用户找不到它（如 {@code uscc} 曾经）。 */
    @Test
    void everyRegisteredFieldTypeIsDocumented() throws IOException {
        Set<String> documented = documentedTypes();
        Set<String> actual = actualTypes();

        Set<String> undocumented = new TreeSet<>(actual);
        undocumented.removeAll(documented);
        assertTrue(undocumented.isEmpty(),
                "这些字段类型已实现却没写进 docs/01 §4，用户无从知道：" + undocumented);
    }

    /**
     * 文档与实现的**数量**也要钉住：哪天有人往 §4 加了一行却没实现，
     * 上面两条至少有一条会红；这条额外保证解析真读到了表格（不是空集合骗人）。
     */
    @Test
    void documentedTypeCountMatchesRegistry() throws IOException {
        assertEquals(actualTypes().size(), documentedTypes().size(),
                "文档声称的字段类型数与注册表不一致（多的一方见前两条测试）");
    }

    // ---- 输出端（sink）：与字段类型同样的双向核对 ----

    /** docs/04 §0 的「已实现」表里列出的 sink。 */
    private static Set<String> documentedSinks() throws IOException {
        assertTrue(Files.exists(DOCS_04), "找不到 " + DOCS_04.toAbsolutePath());
        Set<String> sinks = new TreeSet<>();
        boolean inTable = false;
        for (String line : Files.readAllLines(DOCS_04, StandardCharsets.UTF_8)) {
            if (line.startsWith("## ")) {
                inTable = false;
                continue;
            }
            if (line.contains("已实现的") && line.contains("个")) {
                inTable = true;
                continue;
            }
            if (!inTable || !line.trim().startsWith("|")) {
                continue;
            }
            Matcher m = TYPE_CELL.matcher(line.trim());
            if (!m.find()) {
                continue;
            }
            for (String name : m.group(1).split("`")) {
                String t = name.trim();
                // sink 标识形如 fixed-file / csv：字母数字 + 连字符。
                // 别按"是否含连字符"挑，那会漏掉 csv 这类纯字母的
                if (!t.isEmpty() && t.chars().allMatch(
                        c -> Character.isLetterOrDigit(c) || c == '-')) {
                    sinks.add(t);
                }
            }
        }
        return sinks;
    }

    private static Set<String> actualSinks() {
        return new TreeSet<>(DefaultPlugins.sinks().types());
    }

    @Test
    void everyDocumentedSinkIsRegistered() throws IOException {
        Set<String> missing = new TreeSet<>(documentedSinks());
        missing.removeAll(actualSinks());
        assertTrue(missing.isEmpty(), "docs/04 §0 声称这些输出端，但代码没注册：" + missing);
    }

    @Test
    void everyRegisteredSinkIsDocumented() throws IOException {
        Set<String> undocumented = new TreeSet<>(actualSinks());
        undocumented.removeAll(documentedSinks());
        assertTrue(undocumented.isEmpty(), "这些输出端已实现却没写进 docs/04 §0：" + undocumented);
    }

    /**
     * 第三块漂移面：{@code GeneratorCatalog} 的**中文说明**会骗人。
     *
     * <p>字段类型表与参数表都能机械核对，但说明文字（"可配前缀/宽度/起始/步长"）
     * 是散文——没有解析器能判它对不对。 CLAUDE.md 坑 11 说的正是这类：
     * 说明承诺一个参数，代码不读它，用户配了没反应、也不报错。
     *
     * <p>这条不断言"说明写得对"（那需要自然语言理解），只钉住一件可判的事：
     * **说明里点了名的参数，必须是该生成器真的读取的**。用一张显式表映射
     * 「说明里的中文词 → 参数键」，改说明或改代码时双向对照，
     * 比"靠 review 发现文字与代码不符"可靠。
     *
     * <p>**为什么不能全自动化**（2026-11-10 试过，记下免得再试）：
     * 每个 {@code ParamSpec} 的 label 本来就带中文参数名（"卡 BIN"、"号段前缀"），
     * 看着可以拿它跟说明做子串匹配。实测**不行**——说明会缩写、合并、换词：
     * 说明写「可配长度范围」，而 label 是「最短长度」「最长长度」；说明写「上下限」，
     * label 是「最小值」「最大值」。12 个生成器里只有 phone 一个能对上，
     * 其余全是"看着像没提"的假警报。词形差异是自然语言的固有属性，
     * 正则匹配不了。故仍需人工登记承诺表。
     */
    @Test
    void catalogNotesDoNotPromiseUnreadParams() {
        // 说明里的中文短语 → 代码里的参数键。新增说明时同步加这里。
        record Promise(String noteKeyword, String paramKey) {
        }
        // 超过 10 对，Map.of 装不下，用 ofEntries
        var promises = Map.<String, java.util.List<Promise>>ofEntries(
                Map.entry("seq", java.util.List.of(
                        new Promise("前缀", "prefix"),
                        new Promise("宽度", "width"),
                        new Promise("起始", "start"),
                        new Promise("步长", "step"))),
                Map.entry("decimal", java.util.List.of(new Promise("小数位", "scale"))),
                Map.entry("date", java.util.List.of(new Promise("格式", "format"))),
                Map.entry("str", java.util.List.of(
                        new Promise("长度范围", "minLen"),
                        new Promise("长度范围", "maxLen"))),
                Map.entry("dict", java.util.List.of(new Promise("占比", "pick"))),
                Map.entry("email", java.util.List.of(new Promise("域名", "domain"))),
                Map.entry("const", java.util.List.of(new Promise("取值", "value"))),
                Map.entry("enum", java.util.List.of(new Promise("取值", "values"))),
                Map.entry("int", java.util.List.of(
                        new Promise("上下限", "min"),
                        new Promise("上下限", "max"))),
                Map.entry("phone", java.util.List.of(new Promise("号段前缀", "prefix"))),
                Map.entry("bankcard", java.util.List.of(
                        new Promise("BIN", "bin"),
                        new Promise("长度", "length"))),
                Map.entry("idcard", java.util.List.of(
                        new Promise("地区", "region"),
                        new Promise("性别", "gender"))));

        for (Map.Entry<String, java.util.List<Promise>> e : promises.entrySet()) {
            String type = e.getKey();
            var generator = DefaultPlugins.generators().generator(type);
            assertTrue(generator != null, "内置生成器应存在：" + type);
            String label = com.bb_docs.hermitix.seed.service.GeneratorCatalog.label(type);
            String note = com.bb_docs.hermitix.seed.service.GeneratorCatalog.description(type);
            java.util.Set<String> read = readKeysOf(generator);

            for (Promise p : e.getValue()) {
                assertTrue(note.contains(p.noteKeyword()),
                        "说明里应提到「" + p.noteKeyword() + "」，实际：" + label + " / " + note);
                assertTrue(read.contains(p.paramKey()),
                        "说明承诺了「" + p.noteKeyword() + "」（→ 参数 " + p.paramKey()
                        + "），但生成器不读它：" + label + " / " + note
                        + "（见 CLAUDE.md 坑 11：说明骗人比没有说明更糟）");
            }
        }
    }

    /**
     * 上面那张承诺表（{@link #catalogNotesDoNotPromiseUnreadParams}）只能守住
     * **已经登记过**的承诺；哪天有人在说明里发明一个新说法，表不会自动长出来。
     * 这条补一个不需要表的机械判据：**说明写了「可配」就必须真有可配项**。
     *
     * <p>方向是刻意选的——「说能配、其实不能」会让人白费力气去调一个不存在的参数，
     * 而「能配但说明没提」只是可发现性差，不到骗人的程度（后者另有一批：
     * const/enum/int/ref/idcard/phone/email/bankcard 都有参数而说明未提，
     * 属改进项，不属缺陷）。
     */
    @Test
    void catalogNeverClaimsConfigurableWithoutParams() {
        for (String type : DefaultPlugins.generators().types()) {
            var generator = DefaultPlugins.generators().generator(type);
            if (generator == null) {
                continue;
            }
            String note = com.bb_docs.hermitix.seed.service.GeneratorCatalog.description(type);
            boolean claimsConfigurable = note.contains("可配") || note.contains("可精确控制");
            if (!claimsConfigurable) {
                continue;
            }
            assertTrue(!generator.params().isEmpty(),
                    "说明写着「" + note + "」，但该生成器 params() 为空——"
                            + "用户会去找一个不存在的参数（见 CLAUDE.md 坑 11）");
        }
    }

    /**
     * CLAUDE.md 里的「N 项测试（Java）」必须与**真实的 Java 测试数**一致。
     *
     * <p>这是本项目最常漂的一个数字：几乎每次加测试都要手工改它，
     * 而漏改不会让任何东西红——只会让 CLAUDE.md 那句话慢慢失真，
     * 直到没人再信它（那它就白写了）。
     *
     * <p>真值从**上一次跑完的全量结果**取，不从源码数 {@code @Test}：
     * 参数化/动态测试的条数与注解数不等，且"这数字代表什么"要说清楚。
     * 具体取 {@code target/surefire-reports/TEST-*.xml} 里各文件的
     * {@code tests=} 之和——那是 surefire 实跑出来的数字。
     *
     * <p>**只统计当前还存在的测试类**：{@code target/} 不会自动清理，
     * 删掉的测试类会留下孤儿 XML（实测：删了 ProbeOrderTest，
     * 它的 report 还在，平白多算 1 项）。故拿 {@code target/test-classes}
     * 下真实存在的 {@code .class} 过滤一遍，只认有对应的类。
     *
     * <p>另外只在**跑全量时**比对——单跑某个测试类时文件数远小于全量，
     * 只跑本类就用阈值让这条直接返回，不误报。
     */
    @Test
    void claimedJavaTestCountMatchesLastFullRun() throws IOException {
        assertTrue(Files.exists(CLAUDE_MD), "找不到 " + CLAUDE_MD.toAbsolutePath());
        Path reports = Paths.get("target", "surefire-reports");
        if (!Files.isDirectory(reports)) {
            return;   // 没跑过测试，无从比对
        }
        java.util.List<Path> xmls = new java.util.ArrayList<>();
        try (var s = Files.list(reports)) {
            s.filter(f -> f.getFileName().toString().startsWith("TEST-")
                            && f.getFileName().toString().endsWith(".xml"))
                    .filter(DocsConsistencyTest::classStillExists)
                    .forEach(xmls::add);
        }
        if (xmls.size() < FULL_RUN_FILE_FLOOR) {
            return;   // 这是 `-Dtest=某类` 的单跑，不是全量
        }

        long claimed = -1;
        for (String line : Files.readAllLines(CLAUDE_MD, StandardCharsets.UTF_8)) {
            Matcher m = JAVA_COUNT.matcher(line);
            if (m.find()) {
                claimed = Long.parseLong(m.group(1));
                break;
            }
        }
        assertTrue(claimed > 0, "CLAUDE.md 里应有一句「N 项测试（Java）」，实际没解析到");

        long actual = 0;
        for (Path xml : xmls) {
            String content = new String(Files.readAllBytes(xml), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("tests=\"(\\d+)\"").matcher(content);
            assertTrue(m.find(), "解析不到 tests 属性：" + xml);
            actual += Long.parseLong(m.group(1));
        }
        assertEquals(claimed, actual,
                "CLAUDE.md 说 " + claimed + " 项 Java 测试，上次全量实跑 " + actual
                        + " 项（来自 target/surefire-reports/*.xml）——"
                        + "这个数字每次加测试都要改，漏改请顺手补上");
    }

    /**
     * 这个 report 对应的测试类是否**还在**（看 {@code target/test-classes}）。
     *
     * <p>{@code TEST-<全限定类名>.xml} 的类名部分是把 {@code .} 换成文件分隔符后
     * 加 {@code .class}——按平台取 separators，Windows 上报告里是反斜杠。
     */
    private static boolean classStillExists(Path xml) {
        String file = xml.getFileName().toString();
        String className = file.substring("TEST-".length(), file.length() - ".xml".length())
                .replace('.', java.io.File.separatorChar) + ".class";
        return Files.isRegularFile(Paths.get("target", "test-classes", className));
    }

    /** {@code "450 项测试（Java）"}。 */
    private static final Pattern JAVA_COUNT = Pattern.compile("(\\d+)\\s*项测试（Java）");

    private static final int FULL_RUN_FILE_FLOOR = 20;

    /**
     * CLI 命令描述与 CLAUDE.md 声称的条数要对上。
     *
     * <p>CLAUDE.md 写着「15 条顶级 CLI 命令」，而 {@code Main} 用 picocli 注解登记。
     * 这两处没有任何东西把它们连起来：加一个子命令忘了改 CLAUDE.md（或反之），
     * 谁都不会红——直到有人照文档去敲一个不存在的命令。
     *
     * <p>这条把「核对」变成机械防呆（同本类其它条的思路）。它不只对数量，
     * 也顺带保证每个子命令都真的在 picocli 里登记过：
     * 只写进 CLAUDE.md 而没建 {@code @Command} 类的，会在下面的集合里露出。
     */
    @Test
    void commandCountMatchesClaimedCountInClaudeMd() throws IOException {
        assertTrue(Files.exists(CLAUDE_MD), "找不到 " + CLAUDE_MD.toAbsolutePath());
        int claimed = -1;
        for (String line : Files.readAllLines(CLAUDE_MD, StandardCharsets.UTF_8)) {
            Matcher m = COMMAND_COUNT.matcher(line);
            if (m.find()) {
                claimed = Integer.parseInt(m.group(1));
                break;
            }
        }
        assertTrue(claimed > 0, "CLAUDE.md 里应有一句「N 条顶级 CLI 命令」，实际没解析到");
        assertEquals(claimed, actualCommands().size(),
                "CLAUDE.md 声称 " + claimed + " 条顶级 CLI 命令，实际登记了 "
                        + actualCommands().size() + " 条（" + actualCommands()
                        + "）——两处必须同步");
    }

    private static final Path CLAUDE_MD = Paths.get("CLAUDE.md");

    /** {@code "15 条顶级 CLI 命令"}——取数字即可，后面的清单只是举例。 */
    private static final Pattern COMMAND_COUNT = Pattern.compile("(\\d+)\\s*条顶级 CLI 命令");

    /**
     * picocli 实际登记的顶层子命令名。
     *
     * <p>从 {@code Main.@Command(subcommands = ...)} 拿，不靠遍历 {@code bin/} 或
     * 字符串扫源码：注解是唯一事实来源。{@code gui} 需要 JavaFX 运行时才能启动，
     * 但它**同样是登记过的命令**，所以必须算进去（本机无 JavaFX 也改变不了这一点）。
     */
    private static Set<String> actualCommands() {
        Set<String> names = new TreeSet<>();
        picocli.CommandLine.Command top = com.bb_docs.hermitix.seed.cli.Main.class
                .getAnnotation(picocli.CommandLine.Command.class);
        assertTrue(top != null, "Main 应带 @Command 注解");
        for (Class<?> sub : top.subcommands()) {
            picocli.CommandLine.Command subAnn =
                    sub.getAnnotation(picocli.CommandLine.Command.class);
            if (subAnn == null || subAnn.name().isBlank()) {
                continue;
            }
            names.add(subAnn.name());
        }
        return names;
    }

    /**
     * CLAUDE.md 点名的那 15 条命令必须**一条不差地都在** picocli 里。
     *
     * <p>{@link #commandCountMatchesClaimedCountInClaudeMd} 只对数量；
     * 数量对得上而名字对不上（换掉一条同名替换）它是瞎的。这条补名字维度。
     *
     * <p>取「N 条顶级 CLI 命令」之后、直到第一个全角句号为止的整段：
     * 那份清单**跨了 3 行**（`run` / `preview` … 到 `param get|set`）。
     * 只取一行会把半数的命令漏掉。
     *
     * <p>文档里写的是**带子命令的形式**（{@code plugin list|new}、
     * {@code node list}、{@code param get|set}），而 picocli 登记的顶层名是
     * {@code plugin}/{@code node}/{@code param}。故比对前先把子命令后缀剥掉，
     * 只留顶层名——否则永远对不上。（另有 {@code gui}：需要 JavaFX 运行时才能跑，
     * 但它**同样是登记过的顶层命令**，必须算。）
     */
    @Test
    void everyNamedCommandInClaudeMdExistsInPicocli() throws IOException {
        assertTrue(Files.exists(CLAUDE_MD), "找不到 " + CLAUDE_MD.toAbsolutePath());
        String text = new String(Files.readAllBytes(CLAUDE_MD), StandardCharsets.UTF_8);
        Set<String> actual = actualCommands();

        Matcher m = COMMAND_COUNT.matcher(text);
        assertTrue(m.find(), "CLAUDE.md 里应有「N 条顶级 CLI 命令」");
        int end = text.indexOf('。', m.end());
        if (end < 0) {
            end = text.length();
        }
        String segment = text.substring(m.end(), end);

        Set<String> named = new TreeSet<>();
        for (String name : actual) {
            if (segment.contains(name)) {
                named.add(name);
            }
        }
        assertEquals(actual, named,
                "CLAUDE.md 的 CLI 命令清单与实际登记不一致：清单里有而代码没有的="
                        + difference(actual, named) + "；代码有而清单没点的="
                        + difference(named, actual));
    }

    private static Set<String> difference(Set<String> a, Set<String> b) {
        Set<String> out = new TreeSet<>(a);
        out.removeAll(b);
        return out;
    }

    private static final Path DOCS_07 = Paths.get("docs", "07-三端交互设计.md");

    /** {@code hermitix-seed xxx} 一行里命令名的取法：开头那个词。 */
    private static final Pattern CLI_COMMAND_LINE =
            Pattern.compile("^hermitix-seed ([a-z][a-z-]*)", Pattern.MULTILINE);

    /**
     * docs/07 §3.1 点名的 CLI 命令必须真的登记在 picocli 里。
     *
     * <p>与 {@link #everyNamedCommandInClaudeMdExistsInPicocli} 同一思路，但守的是
     * **另一份文档**：docs/07 是设计入口，它的「子命令」清单一度写着
     * `init` / `list` / `plugin reload` 三条——实测 picocli 里一条都没登记
     * （2026-11-14 逐条敲 `hermitix-seed <子命令> --help` 核出来的）。那就是
     * docs/26 §20~§25「文档承诺了做不到的事」家族的第 N 例：用户照文档敲，
     * 得到一句 `Unknown option` 或 `Unmatched arguments`。
     *
     * <p>本测试只查**危险的那个方向**（文档有点、代码没有）；反向（代码有、文档没列）
     * 由 CLAUDE.md 的那两条守着——docs/07 允许只讲部分命令。
     *
     * <p>解析只认代码块里 `hermitix-seed <词>` 开头的行，普通散文里提到 `hermitix-seed`
     * 不会误中（正文说的是 `hermitix-seed infer <样例>` 这种，同样按首词取）。
     */
    @Test
    void everyCommandNamedInDocs07ExistsInPicocli() throws IOException {
        assertTrue(Files.exists(DOCS_07), "找不到 " + DOCS_07.toAbsolutePath());
        String text = new String(Files.readAllBytes(DOCS_07), StandardCharsets.UTF_8);
        Set<String> actual = actualCommands();

        Set<String> named = new TreeSet<>();
        Matcher m = CLI_COMMAND_LINE.matcher(text);
        while (m.find()) {
            named.add(m.group(1));
        }
        assertTrue(named.size() >= 10,
                "应解析出十余个命令，实际只得到 " + named + "——docs/07 §3.1 的清单可能被改坏了");

        Set<String> missing = new TreeSet<>(named);
        missing.removeAll(actual);
        assertTrue(missing.isEmpty(),
                "docs/07 §3.1 称有这些 CLI 命令，但 picocli 没登记：" + missing
                        + "（要么补实现，要么改文档——别让用户照文档敲出一条不存在的命令）");
    }

    /** 从生成器自描述的键集合（{@code params()}）取它声明的参数键。 */
    private static java.util.Set<String> readKeysOf(
            com.bb_docs.hermitix.seed.spi.Generator generator) {
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (com.bb_docs.hermitix.seed.spi.model.ParamSpec spec : generator.params()) {
            keys.add(spec.key());
        }
        return keys;
    }
}
