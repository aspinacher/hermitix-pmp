package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.spi.model.DictDef;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptValidatorTest {

    private static ScriptValidator validator() {
        return new ScriptValidator(DefaultPlugins.generators(), DefaultPlugins.sinks());
    }

    private static boolean has(List<Issue> issues, String code) {
        return issues.stream().anyMatch(i -> i.code().equals(code));
    }

    private static EntityDef customer(long rows) {
        return new EntityDef("客户", rows,
                List.of(new FieldDef("custNo", "seq", Map.of("prefix", "C", "width", 4))), List.of());
    }

    @Test
    void validScriptHasNoIssues() {
        ScriptDef def = new ScriptDef("ok", List.of(
                customer(10),
                new EntityDef("订单", 5, List.of(
                        new FieldDef("custId", "ref",
                                Map.of("from", "客户", "field", "custNo", "by", "mod(10)")),
                        new FieldDef("amt", "decimal", Map.of("scale", 2))),
                        List.of(new OutputDef("f", "fixed-file", "f.txt", Map.of(
                                "encoding", "UTF-8",
                                "columns", List.of(Map.of("field", "custId", "at", 0, "len", 8))))))));
        assertEquals(List.of(), validator().validate(def));
    }

    @Test
    void detectsRefToUnknownEntity() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("订单", 3, List.of(
                        new FieldDef("custId", "ref",
                                Map.of("from", "不存在", "field", "x", "by", "oneToOne"))), List.of())));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-REL11"));
    }

    @Test
    void detectsMappingOutOfRange() {
        ScriptDef def = new ScriptDef("bad", List.of(
                customer(5),
                new EntityDef("订单", 10, List.of(
                        new FieldDef("custId", "ref",
                                Map.of("from", "客户", "field", "custNo", "by", "mod(10)"))), List.of())));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-REL14"), "mod(10) 会取到第 9 行，客户只有 5 行");
    }

    /**
     * `by` 给成**闭包/表达式**时，REL13 必须说人话。
     *
     * <p>实测病根（2026-11-11）：`Mappings.apply` 只解析字符串，而写成
     * `by: { i -> i % 2 }` 时 `field.params().get("by")` 拿到的是那个闭包对象，
     * 经 `String.valueOf` 变成 `xxx$_run_closure2$_closure3@44a2b17b`——
     * 原报错把这串原文打出来，用户既不知道那是什么、也不知道自己错在哪儿。
     * 更要命的是 docs/02 §3.4 原表还列了 `custom(闭包)` 一整档（已划掉）。
     *
     * <p>两条要求：① 说明"by 只接受字符串"并给出正确例子；
     * ② 别把那段 Groovy 内部类名当成结论本身——要说它像什么。
     */
    @Test
    void closureByGetsHumanReadableMessage() {
        ScriptDef def = new ScriptDef("c", List.of(customer(5), new EntityDef("订单", 10,
                List.of(new FieldDef("custId", "ref", Map.of(
                        "from", "客户", "field", "custNo",
                        "by", "订单$_run_closure1@44a2b17b"))), List.of())));
        List<Issue> issues = validator().validate(def);
        Issue it = issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-REL13")).findFirst()
                .orElseThrow();
        assertTrue(it.message().contains("字符串"), "要说 by 只接受字符串：" + it.message());
        assertTrue(it.message().contains("mod"), "要给正确例子（mod(...)）：" + it.message());
        assertTrue(it.message().contains("闭包") || it.message().contains("表达式"),
                "要点出用户错在哪儿（写成了闭包/表达式）：" + it.message());
    }

    /** 反向：普通拼错的映射名要**照原样**给，不能被上面那条误判成"闭包"。 */
    @Test
    void plainWrongMappingNameIsEchoedVerbatim() {
        ScriptDef def = new ScriptDef("c", List.of(customer(5), new EntityDef("订单", 10,
                List.of(new FieldDef("custId", "ref", Map.of(
                        "from", "客户", "field", "custNo", "by", "bogus(2)"))), List.of())));
        List<Issue> issues = validator().validate(def);
        Issue it = issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-REL13")).findFirst()
                .orElseThrow();
        assertTrue(it.message().contains("bogus(2)"), "原样给出用户写的值：" + it.message());
        assertFalse(it.message().contains("闭包"),
                "bogus(2) 是字符串，不该被说成闭包：" + it.message());
    }

    @Test
    void detectsDuplicateFieldName() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(
                        new FieldDef("a", "seq", Map.of("width", 2)),
                        new FieldDef("a", "seq", Map.of("width", 2))), List.of())));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-SC04"));
    }

    @Test
    void detectsUnregisteredGenerator() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(
                        new FieldDef("a", "不存在的生成器", Map.of())), List.of())));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-SC05"));
    }

    @Test
    void detectsUnregisteredSinkAndMissingColumns() {
        ScriptDef missing = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                        List.of(new OutputDef("o", "不存在的输出端", "o.dat", Map.of())))));
        assertTrue(has(validator().validate(missing), "HERMITIX-SEED-SINK10"));

        ScriptDef noColumns = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                        List.of(new OutputDef("o", "fixed-file", "o.txt", Map.of())))));
        assertTrue(has(validator().validate(noColumns), "HERMITIX-SEED-SINK11"));
    }

    /**
     * 输出路径里的**字面量**越界要在 {@code check} 阶段就报（SINK15）。
     *
     * <p>此前这类错只能等 {@code run} 跑到 {@code RunService.resolveTarget} 才被
     * {@code startsWith(base)} 拦下——实测 {@code check} rc=0、{@code run} rc=2，
     * 「不运行就发现问题」的承诺在输出路径上破了半。四种写法都测：
     * {@code ../}、深层 {@code ../../}、反斜杠 {@code ..\x}、绝对路径。
     */
    @Test
    void detectsLiteralPathEscapeInOutputPath() {
        for (String evil : List.of("../逃逸.csv", "../../x.csv", "..\\x.csv", "/tmp/x.csv")) {
            ScriptDef def = new ScriptDef("esc", List.of(
                    new EntityDef("d", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                            List.of(new OutputDef("o", "csv", evil, Map.of())))));
            assertTrue(has(validator().validate(def), "HERMITIX-SEED-SINK15"),
                    "应检出路径越界：" + evil);
        }
    }

    /**
     * **带 {@code {seq:N}} 模板的输出路径不能把 check 搞崩。**
     *
     * <p>实测病根（2026-11-11）：{@code validateOutputPath} 用
     * {@code Path.of(path).isAbsolute()} 判绝对路径，而 Windows 上
     * {@code {seq:2}} 里的冒号是非法路径字符——{@code Path.of} 直接抛
     * {@code InvalidPathException: Illegal char <:> at index 13}，
     * 于是 `hermitix-seed check` 对**最常见的模板写法**抛裸 JDK 异常、
     * 退出码 2、没有 HERMITIX-SEED-码也没有中文说明。
     *
     * <p>这条最初是被 {@code CompositeSplitDictParamTest} 撞出来的：
     * 它的夹具用 `path: "{entity}_{seq:2}.txt"`，在我给 `run` 加了静态校验
     * 之后整条用例 rc=1——把一条**潜伏在 check 里**的崩溃带到了 run 上。
     */
    @Test
    void templatePathWithSeqDoesNotCrashValidation() {
        for (String tpl : List.of("{entity}_{seq:2}.txt", "x_{seq:3}.csv",
                "{entity}_{date:yyyyMMdd}_{seq}.txt", "{值:字段}.csv")) {
            ScriptDef def = new ScriptDef("tpl", List.of(
                    new EntityDef("d", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                            List.of(new OutputDef("o", "csv", tpl, Map.of())))));
            List<Issue> issues = validator().validate(def);
            assertFalse(has(issues, "HERMITIX-SEED-SINK15"),
                    "模板路径不是绝对路径，不该被报：" + tpl + " → " + issues);
        }
    }

    /** 反证：真绝对路径（Windows 盘符/UNC/POSIX）三种形式都要照旧拦下。 */
    @Test
    void absolutePathsStillDetectedWithoutPathOf() {
        for (String abs : List.of("C:/tmp/x.csv", "c:\\tmp\\x.csv", "//srv/share/x.csv",
                "\\\\srv\\x.csv", "/tmp/x.csv")) {
            ScriptDef def = new ScriptDef("abs", List.of(
                    new EntityDef("d", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                            List.of(new OutputDef("o", "csv", abs, Map.of())))));
            assertTrue(has(validator().validate(def), "HERMITIX-SEED-SINK15"),
                    "真绝对路径仍须拦下：" + abs);
        }
    }

    /**
     * 越界路径的报错必须给**真能救这条脚本**的建议。
     *
     * <p>原报错写「如需改动输出位置，请调整 -o 或 outputRoot」——实测两个都不行：
     * {@code -o} 与 {@code outputRoot} 只决定**批次目录落在哪**，
     * 而越界段在 output 自己的 path 里，无论批次目录选在哪都照旧越出
     * （分别用 {@code -o 别的目录} 与 {@code outputRoot: out} 实测，三条全失败）。
     * 真正能救的是**从 path 里去掉 {@code ..}**。
     *
     * <p>这正是 CLAUDE.md 外的那条判据：报错/文档里每条"请用 X"都要真验过 X 能成
     * （见 .claude/memory/error-suggestions-must-actually-work.md）。
     */
    @Test
    void pathEscapeErrorSuggestsWhatActuallyFixesIt() {
        ScriptDef def = new ScriptDef("esc", List.of(
                new EntityDef("d", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                        List.of(new OutputDef("o", "csv", "../逃逸.csv", Map.of())))));
        List<Issue> issues = validator().validate(def);
        Issue it = issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-SINK15")).findFirst()
                .orElseThrow();
        assertTrue(it.message().contains(".."), "报错应点名要去掉的是 " + ".." + "：" + it.message());
        assertTrue(it.message().contains("path"),
                "报错应说清改哪里（path），而不是让用户去调 -o/outputRoot：" + it.message());
        assertFalse(it.message().contains("-o"),
                "-o 与 outputRoot 都救不了 path 里的越界段（只挪批次目录），"
                        + "别再建议它们：" + it.message());
    }

    /** 反证：合法相对路径（含 {@code {seq}} 占位、子目录）不许被误报。 */
    @Test
    void allowsLegitimateRelativeOutputPaths() {
        for (String ok : List.of("d.csv", "d_{seq}.csv", "sub/d.csv", "{entity}.txt")) {
            ScriptDef def = new ScriptDef("ok", List.of(
                    new EntityDef("d", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                            List.of(new OutputDef("o", "csv", ok, Map.of())))));
            assertFalse(has(validator().validate(def), "HERMITIX-SEED-SINK15"),
                    "合法路径不该被报：" + ok);
        }
    }

    @Test
    void detectsColumnReferencingMissingField() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(new FieldDef("a", "seq", Map.of("width", 2))),
                        List.of(new OutputDef("o", "fixed-file", "o.txt", Map.of(
                                "columns", List.of(Map.of("field", "不存在", "at", 0, "len", 4))))))));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-SINK12"));
    }

    @Test
    void detectsOverlappingColumns() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("订单", 1, List.of(
                        new FieldDef("a", "seq", Map.of("width", 2)),
                        new FieldDef("b", "seq", Map.of("width", 2))),
                        List.of(new OutputDef("o", "fixed-file", "o.txt", Map.of(
                                "columns", List.of(
                                        Map.of("field", "a", "at", 0, "len", 4),
                                        Map.of("field", "b", "at", 2, "len", 4))))))));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-SINK13"));
    }

    @Test
    void detectsUndeclaredDictionary() {
        ScriptDef def = new ScriptDef("bad", List.of(
                new EntityDef("t", 1, List.of(
                        new FieldDef("等级", "dict", Map.of("dict", "未声明"))), List.of())));
        assertTrue(has(validator().validate(def), "HERMITIX-SEED-DICT03"));
    }

    @Test
    void declaredDictionaryIsValid() {
        ScriptDef def = new ScriptDef("ok",
                List.of(DictDef.inline("等级", List.of("金卡", "银卡"))),
                List.of(new EntityDef("t", 1, List.of(
                        new FieldDef("等级", "dict", Map.of("dict", "等级"))), List.of())));
        assertEquals(List.of(), validator().validate(def));
    }

    /**
     * 循环引用必须被 {@code check} 静态拦下，不能留给运行期。
     *
     * <p>{@code ref} 是惰性求值的：A 引用 B 的某行时那行会被现算，它自己也可能引用
     * 别的实体。成环后运行期要递归到 MAX_REF_DEPTH 才失败，那时批次已跑了一半、
     * 留下半成品目录。环是纯静态可判的（只看法间 from 指向），所以属于 check 的职责。
     */
    @Test
    void detectsCircularEntityReferences() {
        ScriptDef cyclic = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(
                writeScript("""
                dataset("A") {
                    rows 5
                    field "id", type: "seq"
                    field "b", type: "ref", from: "B", field: "id", by: "mod(3)"
                }
                dataset("B") {
                    rows 5
                    field "id", type: "seq"
                    field "a", type: "ref", from: "A", field: "id", by: "mod(3)"
                }
                """));

        List<Issue> issues = new ScriptValidator(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .validate(cyclic);
        assertTrue(issues.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-REL20")),
                "两实体互引应报环：" + issues);
    }

    /** 单向链（含多级 A→B→C）不得误报——否则用户合法的分层脚本全被挡住。 */
    @Test
    void doesNotFlagOneWayReferenceChain() {
        ScriptDef chain = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(
                writeScript("""
                dataset("A") {
                    rows 5
                    field "id", type: "seq"
                    field "b", type: "ref", from: "B", field: "id", by: "mod(3)"
                }
                dataset("B") {
                    rows 5
                    field "id", type: "seq"
                    field "c", type: "ref", from: "C", field: "id", by: "mod(3)"
                }
                dataset("C") {
                    rows 5
                    field "id", type: "seq"
                }
                """));

        List<Issue> issues = new ScriptValidator(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .validate(chain);
        assertTrue(issues.isEmpty(), "单向链不应报环：" + issues);
    }

    private static java.nio.file.Path writeScript(String body) {
        try {
            java.nio.file.Path f = java.nio.file.Files.createTempFile("cycle", ".groovy");
            java.nio.file.Files.writeString(f, body, java.nio.charset.StandardCharsets.UTF_8);
            return f;
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 剪枝不能漏报：环出现在「已被标记 safe 的节点」之后 still 要抓到。
     *
     * <p>{@code safe} 的语义是「从该实体出发不会成环」，这是实体的固有属性、
     * 可跨起点复用。但实现上必须确保：即使 B 先被 safe，之后发现 A→C→A 成环，
     * 也不能因为 B 已被剪掉而漏报。
     *
     * <p>形状：A→B（B 无环，先被 safe）、A→C→A（真环）。
     */
    @Test
    void detectsCycleEvenWhenAnotherBranchWasMarkedSafe() {
        ScriptDef script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(
                writeScript("""
                dataset("A") {
                    rows 3
                    field "id", type: "seq"
                    field "b", type: "ref", from: "B", field: "id", by: "mod(2)"
                    field "c", type: "ref", from: "C", field: "id", by: "mod(2)"
                }
                dataset("B") {
                    rows 3
                    field "id", type: "seq"
                }
                dataset("C") {
                    rows 3
                    field "id", type: "seq"
                    field "a", type: "ref", from: "A", field: "id", by: "mod(2)"
                }
                """));

        List<Issue> issues = new ScriptValidator(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .validate(script);
        assertTrue(issues.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-REL20")),
                "safe 剪枝不应漏报环：" + issues);
    }

    /**
     * {@code check:} 的配置错误要在**静态阶段**就报，而不是等 run 跑到那一行。
     *
     * <p>实测 2026-11-10 之前：min/max 配在 {@code str} 字段上，{@code check}
     * 命令 rc=0（完全看不出来），{@code run} 跑到那一行才抛
     * 「min/max 只对数字字段有效」——批次已经跑了一半。
     */
    @Test
    void detectsMinMaxOnNonNumericField() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "v", type: "str", minLen: 4, maxLen: 4,
                        check: [min: 0, max: 99999]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertTrue(has(issues, "HERMITIX-SEED-CHK10"), "应检出 min/max 误用：" + issues);
        assertTrue(issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-CHK10"))
                        .anyMatch(i -> i.message().contains("数值字段")),
                "报错应说清该配在什么字段上：" + issues);
    }

    /** 反证：数值字段上配 min/max 是合法用法，不许误报。 */
    @Test
    void allowsMinMaxOnNumericFields() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "int", min: 1, max: 9, check: [min: 1, max: 9]
                    field "b", type: "decimal", min: 1, max: 9, scale: 2,
                        check: [min: 1, max: 9]
                    field "c", type: "str", minLen: 2, maxLen: 4,
                        check: [regex: "[0-9]+"]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-CHK10"), "合法配置不该被报：" + issues);
    }

    /**
     * **{@code check} 的子键误写在字段层 → 必须提示，不能静静不生效。**
     *
     * <p>{@code onFail} 是 {@code check} 块的子键（docs/09 §3.1）。写成
     * {@code check: [min: 100], onFail: "mark"} 时它被当成普通字段参数留在那儿：
     * 不报错、不生效，行为静默退回默认 {@code reroll}。实测用户想"用 mark 保留
     * 越界值"，结果重掷 20 次后失败，而 {@code check} 命令 0 条问题——
     * 与 CLAUDE.md 坑 11 的反方向（"写了个没人读的键"）同一形状。
     */
    @Test
    void detectsCheckSubkeyWrittenAtFieldLevel() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "int", min: 1, max: 9,
                        check: [min: 100], onFail: "mark"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertTrue(has(issues, "HERMITIX-SEED-CHK11"), "应检出 onFail 放错位置：" + issues);
        assertTrue(issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-CHK11"))
                        .anyMatch(i -> i.message().contains("check:")
                                && i.message().contains("不生效")),
                "提示必须说清该改成什么样、以及现在是什么后果：" + issues);
    }

    /**
     * 反向：{@code onFail} **正确地写在 check 块里**时不许误报。
     *
     * <p>少了这条，上面的提示会变成噪声——它是本项目最常规的写法
     * （docs/09 §3.1 的示例正是这个形态）。
     */
    @Test
    void allowsOnFailInsideCheckBlock() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "int", min: 1, max: 9,
                        check: [min: 1, max: 9, onFail: "mark"]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-CHK11"), "check 块内的 onFail 是合法形态：" + issues);
    }

    /**
     * 字段层的**任意自定义键**不许被这个检查误伤。
     *
     * <p>字段层除 {@code type} 外的键都是生成器/插件参数的合法通道；
     * {@link #detectsCheckSubkeyWrittenAtFieldLevel} 只点了三个确实属于 check 块的键，
     * 不能扩成"未知键就报"——那会砍掉插件参数的可扩展性。
     */
    /**
     * 字段层写了该生成器不认的参数 → 必须提示（坑 11 的"写了没人读"方向）。
     *
     * <p>实测（2026-11-11）：把 docs/26 §23 登记为虚构的 12 个参数写进脚本，
     * {@code check} 报「共 0 条问题」、{@code run} 照常产出、退出码全 0——
     * {@code str.charset}/{@code lengthRange}/{@code pattern}、{@code int.range}/
     * {@code scale}/{@code unit}、{@code seq.cycle}、{@code date.freeze}、
     * {@code idcard.age} 全部静默。用户照文档配了，一个字都不生效，
     * 也没有一处会为它变红。
     *
     * <p>提示必须**同时**给出可用参数——只说"不认"而不说该写什么，
     * 跟没有校验一样没用（照 {@code requireEnvPassword} 那条：说病因，也给出路）。
     */
    @Test
    void warnsWhenGeneratorDoesNotReadTheParam() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "s", type: "str", charset: "GBK", lengthRange: [1, 8], pattern: "[0-9]+"
                    field "i", type: "int", range: [1, 9], scale: 2, unit: "元"
                    field "q", type: "seq", prefix: "C", width: 4, cycle: true
                }
                """));
        List<Issue> issues = validator().validate(script);
        long count = issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-SC06")).count();
        assertEquals(3, count, "三个字段各该报一条：" + issues);
        String all = issues.toString();
        for (String fictional : List.of("charset", "lengthRange", "pattern",
                "range", "scale", "unit", "cycle")) {
            assertTrue(all.contains(fictional), "提示须点名这个虚构参数：" + fictional);
        }
        assertTrue(all.contains("minLen") && all.contains("maxLen"),
                "提示须列出 str 真正可用的参数：" + issues);
        assertTrue(all.contains("min") && all.contains("max"),
                "提示须列出 int 真正可用的参数：" + issues);
        // 是警告不是错误：这些脚本照样跑得起来、产物也合理，不该让 CI 红
        assertTrue(hasWarning(issues, "HERMITIX-SEED-SC06"),
                "应是警告而非错误（脚本合法，只是参数空转）：" + issues);
    }

    /** 反向：参数确实是该生成器读的，不许误报。 */
    @Test
    void doesNotWarnAboutParamsTheGeneratorReads() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "s", type: "str", minLen: 2, maxLen: 6
                    field "i", type: "int", min: 1, max: 9
                    field "n", type: "name"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-SC06"), "真参数不该被报：" + issues);
    }

    /**
     * 反向：生成器**没实现 {@code params()} 自描述**时必须放行。
     *
     * <p>例如 {@code name}/{@code address} 的 {@code params()} 是空表——
     * 那时无从判断哪些键合法，报错会把合法写入全挡住（宁可漏报，不要误报）。
     * {@code name.gender}/{@code name.lang}/{@code address.region}/{@code address.level}
     * 的虚构性由 docs/26 §23 记录，不在这条检查的覆盖范围里。
     */
    @Test
    void doesNotWarnWhenGeneratorHasNoSelfDescription() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "address", region: "北京", level: 2
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-SC06"),
                "params() 为空的生成器不判定（无从判断）：" + issues);
    }

    /**
     * 生成器**有了自描述之后**，它的幽灵参数就从静默变成被点名——
     * {@code name} 曾因 {@code params()} 为空而放过 {@code lang}/{@code gender}
     * （docs/26 §23 的虚构参数）；MDU-9 给 name 声明 {@code rare} 后，
     * 这两个键应被 SC06 点名。钉住这条改善，防止将来有人以「少告警」为由回退。
     */
    @Test
    void nameGhostParamsWarnOnceSelfDescribed() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "n", type: "name", gender: "M", lang: "zh"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertTrue(hasWarning(issues, "HERMITIX-SEED-SC06"),
                "name 有了自描述后，lang/gender 应被点名：" + issues);
        assertTrue(issues.stream().anyMatch(i ->
                        i.code().equals("HERMITIX-SEED-SC06") && i.message().contains("lang")),
                "点名应带上幽灵参数名：" + issues);
    }

    private static boolean hasWarning(List<Issue> issues, String code) {
        return issues.stream().anyMatch(i -> i.code().equals(code)
                && i.level() == com.bb_docs.hermitix.seed.service.Issue.Level.WARN);
    }

    @Test
    void doesNotRejectArbitraryFieldLevelKeys() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "int", min: 1, max: 9, whateverPluginWants: "任意值"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-CHK11"), "自定义字段参数不该被报：" + issues);
    }

    /**
     * **header 里用 count/sum 会恒为 0 → 必须提示。**
     *
     * <p>头行在 {@code open} 时就写，那时一行数据都还没生成，笔数与合计还不存在。
     * 实测 {@code header: [code:"H", columns:[[value:"count", ...]]]} 产出
     * {@code H00000}——文件里 3 条记录，头行却说 0 条，且不报错不告警。
     * 这两个取值只有 {@code trailer}（close 时回填）才有意义。
     */
    @Test
    void detectsCountOrSumUsedInHeader() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "seq", width: 6
                    output "o", sink: "fixed-file", path: "x.txt", columns: [
                        [field: "a", at: 0, len: 6]
                    ], header: [code: "H", columns: [
                        [value: "count", at: 1, len: 5],
                        [value: "sum:a", at: 6, len: 4]
                    ]]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertTrue(has(issues, "HERMITIX-SEED-SINK16"), "应报 header 用了汇总取值：" + issues);
        long count = issues.stream()
                .filter(i -> i.code().equals("HERMITIX-SEED-SINK16")).count();
        assertEquals(2, count, "count 与 sum: 两处都该报：" + issues);
        assertTrue(issues.stream().filter(i -> i.code().equals("HERMITIX-SEED-SINK16"))
                        .anyMatch(i -> i.message().contains("const:")),
                "提示必须给出替代写法（const: / trailer）：" + issues);
    }

    /** 反向：同样的取值用在 **trailer** 里是标准用法，不许误报。 */
    @Test
    void allowsCountAndSumInTrailer() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "seq", width: 6
                    output "o", sink: "fixed-file", path: "x.txt", columns: [
                        [field: "a", at: 0, len: 6]
                    ], trailer: [code: "T", columns: [
                        [value: "count", at: 1, len: 5],
                        [value: "sum:a", at: 6, len: 4]
                    ]]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-SINK16"), "trailer 的汇总是标准用法：" + issues);
    }

    /** 反向：header 用 {@code const:} 写固定抬头文本是标准用法，不许误报。 */
    @Test
    void allowsConstInHeader() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "seq", width: 6
                    output "o", sink: "fixed-file", path: "x.txt", columns: [
                        [field: "a", at: 0, len: 6]
                    ], header: [code: "H", columns: [
                        [value: "const:抬头", at: 1, len: 3]
                    ]]
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(has(issues, "HERMITIX-SEED-SINK16"), "header 的 const: 是标准用法：" + issues);
    }

    /**
     * `CHECK_ONLY_KEYS` 必须**只收没有任何生成器会读的键**。
     *
     * <p>这一条是给将来的维护者的：§32 的检查看着像"把 check 的子键都列上"，
     * 于是很容易顺手补进 {@code min}/{@code max}——而它们**是** `int`/`decimal`
     * 生成器的合法参数（实测 `min:1, max:9` 产出 1~9 的值）。
     * 补进去的后果是每个用 `min/max` 约束取值范围的合法脚本都被警告一遍。
     *
     * <p>反过来，漏一个真正只属于 check 的键（如 {@code notNull}）则会让
     * §32 出现盲区。故双向钉住：清单里每个键都不能是任何内置生成器的参数，
     * 而 {@code min}/{@code max} 恰恰**必须**是生成器参数（不进清单）。
     */
    @Test
    void checkOnlyKeysNeverCollideWithGeneratorParams() {
        java.util.Set<String> declared = new java.util.HashSet<>();
        for (String type : DefaultPlugins.generators().types()) {
            var g = DefaultPlugins.generators().generator(type);
            if (g == null) {
                continue;
            }
            for (var spec : g.params()) {
                declared.add(spec.key());
            }
        }
        assertFalse(declared.isEmpty(), "应解析出若干生成器参数键，实际是空的——测试本身失效了");

        for (String key : java.util.List.of("onFail", "notNull", "regex")) {
            assertFalse(declared.contains(key),
                    key + " 竟是某个生成器的参数，那 §32 不该把它算作 check 专属键"
                            + "（否则合法脚本会被警告）");
        }
        assertTrue(declared.contains("min") && declared.contains("max"),
                "min/max 是 int/decimal 的合法参数，不该进 CHECK_ONLY_KEYS");
    }

    /**
     * **每一条错误码都必须真的触发过一次**——"代码里有这行"不等于"这条路走过"。
     *
     * <p>起因（2026-11-11）：上一轮把静态校验接到 `run` 的热路径上，
     * 立刻炸出一条潜伏两年的 `InvalidPathException`（见 docs/28 §46）——
     * 那条代码一直躺在 `check` 里，从未被任何输入走到。于是做了这轮扫荡：
     * 对 24 个 `HERMITIX-SEED-*` 码各造一个触发脚本、逐个过真 CLI。
     *
     * <p>结果全部触发成功、码与中文说明俱全、rc 正确（错误 1 / 警告 0）。
     * 这条测试把那个结论固化成机械防呆：**以后新增一个错误码却没人触发它，
     * 这里会红**——那正是"从未被真实路径验证过的代码"的同一形状。
     *
     * <p>注意它只保证"可达 + 有码"，不保证消息可操作（那要逐条人工看）。
     */
    @Test
    void everyErrorCodeIsReachable() {
        // 每个码一个最简触发脚本；新增码时同步加这里。
        java.util.Map<String, String> cases = new java.util.LinkedHashMap<>();

        cases.put("HERMITIX-SEED-SC01", "dataset(\"\") { rows 1 }");
        cases.put("HERMITIX-SEED-SC02",
                "dataset(\"x\") { rows 1 }\ndataset(\"x\") { rows 1 }");
        cases.put("HERMITIX-SEED-SC03",
                "dataset(\"x\") { rows = -5\n field \"a\", type: \"seq\", width: 2 }");
        cases.put("HERMITIX-SEED-SC04",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n field \"a\", type: \"seq\", width: 3 }");
        cases.put("HERMITIX-SEED-SC05",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"nope\" }");
        cases.put("HERMITIX-SEED-SC06",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2, cycle: true }");
        cases.put("HERMITIX-SEED-SINK10",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n output \"o\", sink: \"nope\", path: \"x.csv\" }");
        cases.put("HERMITIX-SEED-SINK11",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n output \"o\", sink: \"fixed-file\", path: \"x.txt\" }");
        cases.put("HERMITIX-SEED-SINK12",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n output \"o\", sink: \"fixed-file\", path: \"x.txt\","
                        + " columns: [[field: \"ghost\", at: 0, len: 2]] }");
        cases.put("HERMITIX-SEED-SINK13",
                "dataset(\"x\") { rows 2\n field \"a\", type: \"seq\", width: 4"
                        + "\n output \"o\", sink: \"fixed-file\", path: \"x.txt\", columns: ["
                        + "[field: \"a\", at: 0, len: 4], [field: \"a\", at: 2, len: 4]] }");
        cases.put("HERMITIX-SEED-SINK14",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n output \"o\", sink: \"csv\", path: \"x.csv\", encoding: \"NoSuch\" }");
        cases.put("HERMITIX-SEED-SINK15",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2"
                        + "\n output \"o\", sink: \"csv\", path: \"C:/tmp/x.csv\" }");
        cases.put("HERMITIX-SEED-SINK16",
                "dataset(\"x\") { rows 3\n field \"a\", type: \"seq\", width: 4"
                        + "\n output \"o\", sink: \"fixed-file\", path: \"x.txt\","
                        + " columns: [[field: \"a\", at: 0, len: 4]], header: [code: \"H\","
                        + " columns: [[value: \"count\", at: 1, len: 3]]] }");
        cases.put("HERMITIX-SEED-SINK17",
                "dataset(\"x\") { rows 3\n field \"a\", type: \"seq\", width: 4"
                        + "\n output \"o\", sink: \"fixed-file\", path: \"x.txt\","
                        + " columns: [[field: \"a\", at: 0, len: 4]], header: [code: \"H\","
                        + " columns: [[value: \"const:20261111\", at: 1, len: 8]]] }");
        cases.put("HERMITIX-SEED-CHK10",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"str\", minLen: 2, maxLen: 3,"
                        + " check: [min: 0, max: 9] }");
        cases.put("HERMITIX-SEED-CHK11",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"int\", min: 1, max: 9,"
                        + " onFail: \"mark\" }");
        cases.put("HERMITIX-SEED-CHK12",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"seq\", width: 2, nullRate: 1.5 }");
        cases.put("HERMITIX-SEED-CUS10",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"custom\" }");
        cases.put("HERMITIX-SEED-CHK13",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"int\", min: 1, max: 9,"
                        + " edgeRate: 2.0 }");
        cases.put("HERMITIX-SEED-CHK14",
                "dataset(\"x\") { rows 1\n field \"a\", type: \"str\", widthMode: \"wide\" }");
        cases.put("HERMITIX-SEED-DICT01",
                "dict(\"d\") { values \"a\" }\ndict(\"d\") { values \"b\" }"
                        + "\ndataset(\"x\") { rows 1\n field \"f\", type: \"dict\", dict: \"d\" }");
        cases.put("HERMITIX-SEED-DICT02",
                "dataset(\"x\") { rows 1\n field \"f\", type: \"dict\" }");
        cases.put("HERMITIX-SEED-DICT03",
                "dataset(\"x\") { rows 1\n field \"f\", type: \"dict\", dict: \"ghost\" }");
        cases.put("HERMITIX-SEED-REL10",
                "dataset(\"x\") { rows 3\n field \"a\", type: \"ref\", field: \"b\" }");
        cases.put("HERMITIX-SEED-REL11",
                "dataset(\"x\") { rows 3\n field \"a\", type: \"ref\","
                        + " from: \"ghost\", field: \"b\" }");
        cases.put("HERMITIX-SEED-REL12",
                "dataset(\"y\") { rows 2\n field \"b\", type: \"seq\", width: 2 }"
                        + "\ndataset(\"x\") { rows 3\n field \"a\", type: \"ref\","
                        + " from: \"y\", field: \"ghost\" }");
        cases.put("HERMITIX-SEED-REL13",
                "dataset(\"y\") { rows 2\n field \"b\", type: \"seq\", width: 2 }"
                        + "\ndataset(\"x\") { rows 3\n field \"a\", type: \"ref\","
                        + " from: \"y\", field: \"b\", by: \"bogus(2)\" }");
        cases.put("HERMITIX-SEED-REL14",
                "dataset(\"y\") { rows 2\n field \"b\", type: \"seq\", width: 2 }"
                        + "\ndataset(\"x\") { rows 3\n field \"a\", type: \"ref\","
                        + " from: \"y\", field: \"b\", by: \"mod(9)\" }");
        cases.put("HERMITIX-SEED-REL20",
                "dataset(\"x\") { rows 3\n field \"a\", type: \"ref\", from: \"x\","
                        + " field: \"b\", by: \"mod(2)\"\n field \"b\", type: \"ref\","
                        + " from: \"x\", field: \"a\", by: \"mod(2)\" }");

        assertEquals(29, cases.size(), "应覆盖全部 29 个错误码/警告码");

        // SC03 必须是 `rows = -5`（带等号）：写成 `rows -5` 时 Groovy 把它解析成
        // "调 rows() 再减 5"的命令链，实测 rows 静默变成 0，压根到不了校验器。
        // 这是 Groovy 语义而非本项目缺陷（负数行数本就是无意义输入，
        // 而带等号的正确写法 `rows = -5` 会被 SC03 正常抓住）。
        assertTrue(cases.get("HERMITIX-SEED-SC03").contains("rows = -5"),
                "SC03 的触发脚本要用 rows = -5（不能用 rows -5，实测解析成 rows=0）");

        java.util.Set<String> unreachable = new java.util.TreeSet<>();
        for (var e : cases.entrySet()) {
            ScriptDef def = new com.bb_docs.hermitix.seed.script.ScriptLoader()
                    .load(writeScript(e.getValue()));
            if (!has(validator().validate(def), e.getKey())) {
                unreachable.add(e.getKey());
            }
        }
        assertTrue(unreachable.isEmpty(), "这些错误码造了触发脚本却没触发（改动把路堵了？）："
                + unreachable);
    }
    /**
     * edgeRate 是引擎级横切参数（值修饰层），不许被 SC06 误报成「生成器不认的参数」。
     * 2026-11-13 实测漏登记进 STRUCTURAL_FIELD_KEYS 时它真被误报过——本测试钉住。
     */
    @Test
    void edgeRateIsNotReportedAsUnknownParam() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "int", min: 1, max: 9, edgeRate: 0.1
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(issues.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-SC06")
                        && i.message().contains("edgeRate")),
                "edgeRate 是结构键，不该被 SC06 点名：" + issues);
    }

    /** width（全半角）同理：引擎级结构键，不是生成器参数。 */
    @Test
    void widthIsNotReportedAsUnknownParam() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 3
                    field "a", type: "str", minLen: 2, maxLen: 8, widthMode: "full"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertFalse(issues.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-SC06")
                        && i.message().contains("width")),
                "width 是结构键，不该被 SC06 点名：" + issues);
    }

    /** custom（逃生舱）：缺 generate 闭包 → CUS10。 */
    @Test
    void customWithoutClosureFails() {
        var script = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(writeScript("""
                dataset("x") {
                    rows 1
                    field "a", type: "custom"
                }
                """));
        List<Issue> issues = validator().validate(script);
        assertTrue(has(issues, "HERMITIX-SEED-CUS10"),
                "缺 generate 闭包应报 CUS10：" + issues);
    }
}
