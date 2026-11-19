package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.plugin.builtin.Columns;
import com.bb_docs.hermitix.seed.plugin.builtin.FixedLayout;
import com.bb_docs.hermitix.seed.plugin.builtin.SummaryBlock;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.DictDef;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 脚本校验器（见 docs/09 §3）：静态校验 + 语义校验，把错误拦在运行之前。
 *
 * <p>错误码前缀：{@code SC} 脚本结构、{@code REL} 关联、{@code SINK} 输出、
 * {@code DICT} 字典、{@code CHK} 字段 {@code check:} 配置。
 */
public final class ScriptValidator {

    private final GeneratorRegistry generators;
    private final SinkRegistry sinks;

    public ScriptValidator(GeneratorRegistry generators, SinkRegistry sinks) {
        this.generators = generators;
        this.sinks = sinks;
    }

    public List<Issue> validate(ScriptDef script) {
        List<Issue> issues = new ArrayList<>();
        Map<String, EntityDef> byName = new HashMap<>();

        for (EntityDef entity : script.entities()) {
            if (entity.name() == null || entity.name().isBlank()) {
                issues.add(Issue.error("HERMITIX-SEED-SC01", "实体名不能为空"));
            } else if (byName.putIfAbsent(entity.name(), entity) != null) {
                issues.add(Issue.error("HERMITIX-SEED-SC02", "实体名重复：" + entity.name()));
            }
            if (entity.rows() < 0) {
                issues.add(Issue.error("HERMITIX-SEED-SC03",
                        "实体 " + entity.name() + " 的行数不能为负：" + entity.rows()));
            }
        }

        Set<String> dictNames = new HashSet<>();
        for (DictDef dict : script.dicts()) {
            if (!dictNames.add(dict.name())) {
                issues.add(Issue.error("HERMITIX-SEED-DICT01", "字典名重复：" + dict.name()));
            }
        }

        for (EntityDef entity : script.entities()) {
            validateEntity(entity, byName, dictNames, issues);
        }
        validateRefCycles(script, byName, issues);
        return issues;
    }

    /**
     * 检测实体间的**循环引用**（HERMITIX-SEED-REL20）。
     *
     * <p>{@code ref} 是惰性求值的：A 引用 B 的某一行时，B 那一行会被现算出来，
     * 而它自己也可能引用别的实体。一旦成环，运行期要递归到
     * {@code MAX_REF_DEPTH} 才报错——那时批次已经跑了一半、留下半成品。
     *
     * <p>这是纯静态可判的：只看法间的 {@code from} 指向就能画出一张有向图，
     * 有没有环与行数、种子都无关。{@code check} 的职责正是「不运行就发现问题」，
     * 所以这一类必须在这里拦住，不能留给运行期。
     */
    private void validateRefCycles(ScriptDef script, Map<String, EntityDef> byName,
                                   List<Issue> issues) {
        // 邻接表：实体 -> 它直接引用的实体（去重，忽略指向不存在实体的边——
        // 那种边已由 REL11 报过，这里不重复）
        Map<String, Set<String>> edges = new HashMap<>();
        for (EntityDef entity : script.entities()) {
            Set<String> to = edges.computeIfAbsent(entity.name(), k -> new HashSet<>());
            for (FieldDef field : entity.fields()) {
                if (!"ref".equals(field.type())) {
                    continue;
                }
                String from = text(field.params().get("from"));
                if (from != null && byName.containsKey(from)) {
                    to.add(from);
                }
            }
        }

        Set<String> safe = new HashSet<>();      // 已验证无环的实体，避免重复搜索
        for (String start : edges.keySet()) {
            if (safe.contains(start)) {
                continue;
            }
            // 从 start 沿边走，看能否回到 start；走到已证安全的节点即可停
            Deque<String> stack = new java.util.ArrayDeque<>();
            Set<String> onPath = new HashSet<>();
            stack.push(start);
            while (!stack.isEmpty()) {
                String node = stack.pop();
                if (node.equals(start) && !onPath.isEmpty()) {
                    issues.add(Issue.error("HERMITIX-SEED-REL20",
                            "实体 " + start + " 及其引用链构成循环引用；"
                                    + "ref 是惰性求值的，成环会在运行期递归到上限才失败"));
                    break;
                }
                if (!onPath.add(node)) {
                    continue;                   // 已在本条路径上，跳过
                }
                for (String next : edges.getOrDefault(node, Set.of())) {
                    if (safe.contains(next)) {
                        continue;
                    }
                    stack.push(next);
                }
            }
            safe.add(start);
        }
    }

    private void validateEntity(EntityDef entity, Map<String, EntityDef> byName,
                                Set<String> dictNames, List<Issue> issues) {
        Set<String> fieldNames = new HashSet<>();
        for (FieldDef field : entity.fields()) {
            String location = "实体 " + entity.name() + " 字段 " + field.name();
            if (!fieldNames.add(field.name())) {
                issues.add(Issue.error("HERMITIX-SEED-SC04", "实体 " + entity.name()
                        + " 字段名重复：" + field.name()));
            }
            if (!generators.types().contains(field.type())) {
                issues.add(Issue.error("HERMITIX-SEED-SC05", location
                        + " 使用了未注册的生成器类型：" + field.type()));
            }
            // check 配置的静态部分也在此查：min/max 配在非数值字段上，
            // 此前只能等 run 跑到那一行才炸（批次已跑一半，且 check 命令 rc=0）。
            String checkErr = com.bb_docs.hermitix.seed.kernel.Engine.checkConfigError(
                    field.type(), field.params());
            if (checkErr != null) {
                issues.add(Issue.error("HERMITIX-SEED-CHK10", location + "：" + checkErr));
            }
            validateCheckKeyPlacement(field, location, issues);
            validateUnknownFieldParams(field, location, issues);
            validateNullRate(field, location, issues);
            validateEdgeRate(field, location, issues);
            validateWidth(field, location, issues);
            validateCustom(field, location, issues);
            if ("dict".equals(field.type())) {
                String dictName = text(field.params().get("dict"));
                if (dictName == null) {
                    issues.add(Issue.error("HERMITIX-SEED-DICT02", location + "：dict 生成器缺少 dict 参数"));
                } else if (!dictNames.contains(dictName)) {
                    issues.add(Issue.error("HERMITIX-SEED-DICT03", location + "：引用了未声明的字典 " + dictName));
                }
            }
            validateRef(entity, field, byName, issues);
        }
        for (OutputDef output : entity.outputs()) {
            validateOutput(entity, output, fieldNames, issues);
        }
    }

    /**
     * **字段层写了该生成器不认识的参数 → 必须提示**（坑 11 的"写了没人读"方向）。
     *
     * <p>实测（2026-11-11）：把 docs/26 §23 登记为虚构的 12 个参数写成脚本字段，
     * {@code check} 报「共 0 条问题」、{@code run} 照常产出、退出码全 0——
     * {@code str.charset}/{@code str.lengthRange}/{@code str.pattern}、
     * {@code int.range}/{@code int.scale}/{@code int.unit}、{@code name.gender}/
     * {@code name.lang}、{@code address.region}/{@code address.level}、
     * {@code seq.cycle}、{@code date.freeze}、{@code idcard.age} 全部静默。
     * 用户照文档配了，一个字都不生效，也没有一处会为它变红。
     *
     * <p>而 §23 的表说明这不是孤例，是**整类**——文档与实现脱节时用户按文档写，
     * 静默空转是最坏结果（比报错难发现得多）。
     *
     * <p>三条刻意的收敛：
     * <ul>
     *   <li>**只警告不报错**：这些脚本照样能跑、产物也合理，
     *       不该让 CI 红（与 {@link #validateCheckKeyPlacement} 同一判据）；</li>
     *   <li>**跳过没实现 {@code params()} 自描述的生成器**：那时无从判断，
     *       报错会把合法写入全挡住——宁可漏报，不要误报；</li>
     *   <li>**不判 {@code check}/{@code from}/{@code field} 这些结构性键**，
     *       它们由别的逻辑消费，不属于"生成器参数"。</li>
     * </ul>
     */
    /**
     * **{@code nullRate}（空值注入率，docs/32 MDU-10）的静态校验**。
     *
     * <p>值修饰层是字段级横切能力（Engine 消费，非生成器参数），所以它进了
     * {@link #STRUCTURAL_FIELD_KEYS}；此处只管「配了就得配对」：必须是
     * [0,1] 内的数字。配在 {@code ref} 字段上额外**警告**——空引用会破坏
     * 勾稽（docs/09 §3.2），那是使用者的测试意图，只提示不拦。
     */
    private void validateNullRate(FieldDef field, String location, List<Issue> issues) {
        Object raw = field.params().get("nullRate");
        if (raw == null) {
            return;
        }
        double rate = -1;
        boolean numeric = raw instanceof Number n
                || String.valueOf(raw).trim().matches("-?\\d+(\\.\\d+)?([eE]-?\\d+)?");
        if (numeric) {
            rate = raw instanceof Number n ? n.doubleValue()
                    : Double.parseDouble(String.valueOf(raw).trim());
        }
        if (!numeric || rate < 0 || rate > 1) {
            issues.add(Issue.error("HERMITIX-SEED-CHK12", location + "：nullRate 必须是 [0,1] 内的数字"
                    + "（空值注入概率），当前：" + raw));
            return;
        }
        if ("ref".equals(field.type())) {
            issues.add(Issue.warn("HERMITIX-SEED-CHK12", location + "：ref 字段注入空值会破坏勾稽"
                    + "（docs/09 §3.2），下游对账会缺行——若确为测试意图可忽略本提示"));
        }
    }

    /**
     * **edgeRate（边界值注入率，docs/32 MDU-10 横切）**：数字范围校验 +
     * 类型有无可取边界的提示。边界来源见 Engine.edgeValue：
     * int/decimal 取 min/max、date 取 from/to、enum 取首末 values、str 取 minLen/maxLen。
     */
    private void validateEdgeRate(FieldDef field, String location, List<Issue> issues) {
        Object raw = field.params().get("edgeRate");
        if (raw == null) {
            return;
        }
        double rate = -1;
        boolean numeric = raw instanceof Number n
                || String.valueOf(raw).trim().matches("-?\\d+(\\.\\d+)?([eE]-?\\d+)?");
        if (numeric) {
            rate = raw instanceof Number n ? n.doubleValue()
                    : Double.parseDouble(String.valueOf(raw).trim());
        }
        if (!numeric || rate < 0 || rate > 1) {
            issues.add(Issue.error("HERMITIX-SEED-CHK13", location + "：edgeRate 必须是 [0,1] 内的数字"
                    + "（边界值注入概率），当前：" + raw));
            return;
        }
        if (!hasEdgeSources(field)) {
            issues.add(Issue.warn("HERMITIX-SEED-CHK13", location + "：edgeRate 已配，但该字段类型"
                    + "没有可取的边界参数（min/max/from/to/values/minLen/maxLen），注入不会生效"));
        }
    }

    /** 该字段类型有没有可取的边界参数（与 Engine.edgeValue 的口径一致）。 */
    private static boolean hasEdgeSources(FieldDef field) {
        Map<String, Object> p = field.params();
        return switch (field.type()) {
            case "int", "decimal" -> p.containsKey("min") || p.containsKey("max");
            case "date" -> p.containsKey("from") || p.containsKey("to");
            case "enum" -> p.containsKey("values");
            case "str" -> p.containsKey("minLen") || p.containsKey("maxLen");
            default -> false;
        };
    }

    /** widthMode（全半角，docs/31 #16）：枚举三档，错值直接报错（不猜意图）。
     * 命名带 Mode 后缀：定长布局已有数字型的 {@code width}（列宽），
     * 2026-11-13 曾因撞名把 {@code width: 4} 误报成 CHK14。 */
    private void validateWidth(FieldDef field, String location, List<Issue> issues) {
        Object raw = field.params().get("widthMode");
        if (raw == null) {
            return;
        }
        String mode = String.valueOf(raw).trim().toLowerCase(java.util.Locale.ROOT);
        if (!mode.equals("full") && !mode.equals("half") && !mode.equals("mixed")) {
            issues.add(Issue.error("HERMITIX-SEED-CHK14", location + "：widthMode 必须是 full/half/mixed"
                    + "（全角/半角/按行号交替），当前：" + raw));
        }
    }

    private void validateUnknownFieldParams(FieldDef field, String location, List<Issue> issues) {
        var generator = generators.generator(field.type());
        if (generator == null || generator.params().isEmpty()) {
            return;   // 类型未注册、或没做自描述：无从判断，放行
        }
        java.util.Set<String> known = new java.util.HashSet<>();
        for (var spec : generator.params()) {
            known.add(spec.key());
        }
        java.util.List<String> unknown = new java.util.ArrayList<>();
        for (String key : field.params().keySet()) {
            if (!known.contains(key) && !STRUCTURAL_FIELD_KEYS.contains(key)) {
                unknown.add(key);
            }
        }
        if (unknown.isEmpty()) {
            return;
        }
        java.util.List<String> usable = new java.util.ArrayList<>(known);
        java.util.Collections.sort(usable);
        issues.add(Issue.warn("HERMITIX-SEED-SC06", location + "：" + field.type()
                + " 不认这些参数 " + unknown + "（写了也不会生效，且不报错）；"
                + "可用参数：" + usable));
    }

    /**
     * 字段声明里的**结构性**键，不由生成器消费，故不该参与"认不认得"的判定。
     *
     * <p>只有 {@code check}：它由 {@code FieldChecks} 读（与生成器无关），
     * 且它的子键另有一处专门校验（{@link #validateCheckKeyPlacement}）。
     * {@code from}/{@code field} **不在此列**是刻意的——它们虽由 {@code RefGenerator}
     * 消费，但也**登记在那个生成器的 {@code params()} 里**，所以会被
     * {@code known} 自动豁免，不需要额外开洞。（这种"别提前开洞"正是
     * §35 的教训：scale/unit 曾被误列进 check 专属清单。）
     */
    private static final java.util.Set<String> STRUCTURAL_FIELD_KEYS =
            java.util.Set.of("type", "check", "nullRate", "edgeRate", "widthMode");

    /**
     * **{@code check} 的子键被误写到字段层** → 必须报出来。
     *
     * <p>{@code onFail} 是 {@code check} 块的子键（见 docs/09 §3.1），写成
     * {@code field "x", ..., check: [min: 100], onFail: "mark"} 时它会被
     * 当成一个普通字段参数**静静地留在那儿**：既不报错、也不生效。
     * 实测「想用 mark 保留越界值」写成字段层，行为退回默认 {@code reroll}，
     * 于是重掷 20 次后失败——而 {@code check} 命令报 0 条问题，用户看不出所以然。
     *
     * <p>与 param set 那条（CLAUDE.md 坑 11 反方向）同一形状：**写了个没人读的键，
     * 且没有任何一处会为它变红**。
     *
     * <p>只查这几个**确实属于 check 块**的键，不做"未知字段参数"的通用检查——
     * 字段层的任意键是插件参数的合法通道，一刀切会砍掉可扩展性。
     */
    private void validateCheckKeyPlacement(FieldDef field, String location, List<Issue> issues) {
        for (String key : CHECK_ONLY_KEYS) {
            if (field.params().containsKey(key)) {
                issues.add(Issue.warn("HERMITIX-SEED-CHK11", location + "：" + key
                        + " 是 check 块的子键，写在字段层不生效（已按默认值 reroll 处理）；"
                        + "请改成 check: [" + key + ": ...]"));
            }
        }
    }

    /** 只属于 {@code check} 块的键（docs/09 §3.1）。 */
    private static final java.util.Set<String> CHECK_ONLY_KEYS =
            java.util.Set.of("onFail", "notNull", "regex");

    private void validateRef(EntityDef entity, FieldDef field, Map<String, EntityDef> byName,
                             List<Issue> issues) {
        if (!"ref".equals(field.type())) {
            return;
        }
        String location = "实体 " + entity.name() + " 字段 " + field.name();
        String from = text(field.params().get("from"));
        if (from == null) {
            issues.add(Issue.error("HERMITIX-SEED-REL10", location + "：ref 缺少 from 参数"));
            return;
        }
        EntityDef target = byName.get(from);
        if (target == null) {
            issues.add(Issue.error("HERMITIX-SEED-REL11", location + "：引用了不存在的实体 " + from));
            return;
        }
        String targetField = text(field.params().get("field"));
        if (targetField == null
                || target.fields().stream().noneMatch(f -> f.name().equals(targetField))) {
            issues.add(Issue.error("HERMITIX-SEED-REL12",
                    location + "：引用 " + from + " 不存在的字段 " + targetField));
        }

        String by = text(field.params().get("by"));
        Long maxIndex = maxMappedIndex(by, entity.rows());
        if (maxIndex == null) {
            issues.add(Issue.error("HERMITIX-SEED-REL13", location + "：无法识别的关联映射 "
                    + describeBy(by) + "（必须是**字符串**，且为 mod(n) / div(n) / "
                    + "fixed(k) / randomIn(n) 之一，如 by: \"mod(1000)\"）"));
        } else if (maxIndex >= target.rows()) {
            issues.add(Issue.error("HERMITIX-SEED-REL14", location + "：映射 " + by
                    + " 最大取到 " + from + " 第 " + maxIndex + " 行，但该实体仅 "
                    + target.rows() + " 行"));
        }
    }

    /**
     * 把用户给的 {@code by} 值描述成**看得懂**的形式。
     *
     * <p>{@code by} 到这里已经是字符串（{@code text()} 做过 {@code String.valueOf}），
     * 所以问题不在类型，而在**字符串内容**：写成闭包/表达式时，Groovy 对象的
     * {@code toString()} 形如 {@code xxx$_run_closure2$_closure3@44a2b17b}——
     * 用户既不知道那是什么，也不知道自己错在哪儿（实测原报错就是把这串原文打出来）。
     *
     * <p>故按内容分流：看着像 Groovy 生成的类名就说"给了闭包/表达式，
     * 而 by 只接受字符串"；否则照原样给出，人自己看得出来错在哪。
     */
    private static String describeBy(String by) {
        if (by == null || by.isBlank()) {
            return "（未给，默认 oneToOne）";
        }
        // Groovy 闭包/脚本类的 toString() 特征：含 "$" 且带 "@" + 十六进制身份哈希
        boolean looksGenerated = by.contains("$_run_") || by.contains("$_closure")
                || (by.contains("@") && by.matches(".*@[0-9a-fA-F]{4,}$"));
        if (looksGenerated) {
            return "「" + by + "」是 Groovy 生成的对象名——看着像把 by 写成了"
                    + "闭包或表达式，而 by 只接受字符串";
        }
        return by;
    }

    /**
     * 输出路径里的**字面量** {@code ../} 与绝对路径，在静态阶段就能判（SINK15）。
     *
     * <p>此前 {@code check} 对这类错完全放行：{@code path: "../逃逸.csv"} 走到
     * {@code RunService.resolveTarget} 才被 {@code startsWith(base)} 拦下，
     * 于是"不运行就发现问题"这个承诺在输出路径上破了半——
     * 用户要跑到 {@code run} 才知道路径写错（实测：check rc=0、run rc=2）。
     *
     * <p><b>只判字面量，不判渲染后的结果</b>：路径模板可含 {@code {param:x}} /
     * {@code {值:字段}}，其值来自命令行与生成器，静态阶段拿不到，
     * 那部分仍由运行期的 {@code startsWith} 兜底（见 docs/26 §19 的数据驱动越界）。
     * 这里覆盖的是**最常见也最该早报**的那一半：手写脚本时写错的 {@code ../}。
     *
     * <p>判据只看**路径段**，不做整串 normalize：模板里的 {@code {seq}} 等占位符
     * 不是路径段，不会误判；而 {@code ..}、{@code .}、以 {@code /} 或盘符开头
     * 都是明确的越界意图。
     */
    /**
     * 输出路径的**字面量**越界：字面 {@code ../} 段与绝对路径，静态阶段就能判（SINK15）。
     *
     * <p>此前 {@code check} 对这类错完全放行：{@code path: "../逃逸.csv"} 走到
     * {@code RunService.resolveTarget} 才被 {@code startsWith(base)} 拦下，
     * 于是"不运行就发现问题"这个承诺在输出路径上破了半——
     * 用户要跑到 {@code run} 才知道路径写错（实测：check rc=0、run rc=2）。
     *
     * <p><b>只判字面量，不判渲染后的结果</b>：路径模板可含 {@code {param:x}} /
     * {@code {值:字段}}，其值来自命令行与生成器，静态阶段拿不到，
     * 那部分仍由运行期的 {@code startsWith} 兜底（见 docs/26 §19 的数据驱动越界）。
     * 这里覆盖的是**最常见也最该早报**的那一半：手写脚本时写错的 {@code ../}。
     *
     * <p><b>绝对路径的判定不能用 {@code Path.of(path).isAbsolute()}</b>：
     * 2026-11-11 实测，带 {@code {seq:2}} 这种最常见模板的路径会让
     * {@code Path.of} 在 Windows 上抛 {@code InvalidPathException}
     * （{@code Illegal char <:>}）——那既是裸 JDK 异常（无 HERMITIX-SEED-码、
     * 中文说明），又把"完全合法的模板路径"判成故障。故改用纯字符串判定。
     */
    private void validateOutputPath(EntityDef entity, OutputDef output, String location,
                                    List<Issue> issues) {
        String path = output.path();
        if (path == null || path.isBlank()) {
            return;
        }
        for (String seg : path.replace('\\', '/').split("/")) {
            if (seg.equals("..")) {
                issues.add(Issue.error("HERMITIX-SEED-SINK15", location
                        + "：输出路径含越界段 " + seg + "（" + path
                        + "）会写出批次目录之外；产物一律落在批次目录内，"
                        + "请从 path 里去掉 " + seg + "（把子目录改成相对批次目录的路径）"));
                return;
            }
        }
        // 纯字符串判绝对路径：Windows 盘符（C:\ 或 C:/）、UNC（\\）与 POSIX（/）。
        // 不用 Path.of——模板里的 {seq:2} 含冒号，在 Windows 上会抛
        // InvalidPathException（实测），把合法模板路径判成崩溃。
        boolean absolute = path.startsWith("/") || path.startsWith("\\\\")
                || path.matches("(?i)^[a-z]:[\\\\/].*");
        if (absolute) {
            issues.add(Issue.error("HERMITIX-SEED-SINK15", location
                    + "：输出路径不应为绝对路径（" + path
                    + "）；产物一律落在批次目录内，请改用相对路径"));
        }
    }

    private void validateOutput(EntityDef entity, OutputDef output, Set<String> fieldNames,
                                List<Issue> issues) {
        String location = "实体 " + entity.name() + " 输出 " + output.name();
        if (!sinks.types().contains(output.sink())) {
            issues.add(Issue.error("HERMITIX-SEED-SINK10",
                    location + "：使用了未注册的输出端 " + output.sink()));
        }
        validateOutputPath(entity, output, location, issues);
        validateSummaryBlocks(entity, output, location, issues);

        Object encoding = output.options().get("encoding");
        if (encoding != null) {
            try {
                Charset.forName(String.valueOf(encoding));
            } catch (Exception e) {
                issues.add(Issue.error("HERMITIX-SEED-SINK14", location + "：不支持的编码 " + encoding));
            }
        }

        if (!"fixed-file".equals(output.sink())) {
            return;
        }
        Object columns = output.options().get("columns");
        if (columns == null) {
            issues.add(Issue.error("HERMITIX-SEED-SINK11", location + "：定长输出缺少 columns"));
            return;
        }
        for (ColumnSpec spec : Columns.parse(columns)) {
            if (!fieldNames.contains(spec.field())) {
                issues.add(Issue.error("HERMITIX-SEED-SINK12",
                        location + "：列引用了不存在的字段 " + spec.field()));
            }
        }
        try {
            FixedLayout.fromOptions(output.options());
        } catch (IllegalArgumentException e) {
            issues.add(Issue.error("HERMITIX-SEED-SINK13", location + "：" + e.getMessage()));
        }
        validateSegmentWidths(entity, output, location, issues);
    }

    /**
     * **头/尾行宽与正文不一致且未声明 {@code ownWidth} 时必须提示（SINK17，警告）。**
     *
     * <p>docs/12 §5.1 的原则：真正要做多段布局（头 9 字节 + 明细 46 字节）的用户
     * 不该被挡住，但「列定义写漏了」导致意外多种行宽的场景实测更常见——
     * 下游按偏移解析整体错位且不报错。故：不一致本身不拦，但要点名，
     * 并给出两条出路（补 ownWidth 声明意图 / 检查列定义写漏）。
     *
     * <p>宽度解析复用 {@link SummaryBlock#parse}——那是渲染用的同一份逻辑，
     * 校验器自己再算一遍必然漂移。
     */
    private void validateSegmentWidths(EntityDef entity, OutputDef output, String location,
                                       List<Issue> issues) {
        int bodyWidth;
        try {
            bodyWidth = FixedLayout.fromOptions(output.options()).width();
        } catch (IllegalArgumentException e) {
            return;   // 布局本身的错已由 SINK13 报过，这里不重复
        }
        for (String name : List.of("header", "trailer")) {
            if (!(output.options().get(name) instanceof Map<?, ?>)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> block = (Map<String, Object>) output.options().get(name);
            SummaryBlock parsed;
            try {
                parsed = SummaryBlock.parse(block);
            } catch (IllegalArgumentException e) {
                continue;   // 块定义的错由运行期报，这里只管宽度一致性
            }
            if (parsed.ownWidth() || parsed.width() == bodyWidth) {
                continue;
            }
            issues.add(Issue.warn("HERMITIX-SEED-SINK17", location + "：" + name
                    + " 行宽 " + parsed.width() + " 字节，与正文 " + bodyWidth
                    + " 字节不一致，同一文件将出现多种行宽（下游按偏移解析会错位）。"
                    + "若这是刻意的多段布局（头/尾与明细不同宽，见 docs/12 §5.1），"
                    + "请给 " + name + " 加 ownWidth: true；否则请检查 " + name + " 的列定义是否写漏"));
        }
    }

    /**
     * **{@code header} 里用 {@code count}/{@code sum:}} 会静默写成 0。**
     *
     * <p>头行在 {@code open} 时就写，那时一行数据都还没生成——笔数与合计
     * 根本还不存在。实测 {@code header: [code: "H", columns: [[value: "count", ...]]]}
     * 产出 {@code H00000}：文件里明明有 3 条记录，头行却说 0 条。
     * 不报错、不告警，只有人去读那个字段时才发现。
     *
     * <p>这两个取值只有 {@code trailer}（{@code close} 时回填）才有意义。
     * 故在头行里见到它们就提示：要么改用 {@code const:}（固定抬头文本），
     * 要么把汇总挪到尾行。
     *
     * <p>用**警告**而非错误：这样的文件仍然产得出来、结构也合法，
     * 只是那个字段的值不是用户以为的——不该让 CI 红。
     */
    private void validateSummaryBlocks(EntityDef entity, OutputDef output, String location,
                                       List<Issue> issues) {
        Object header = output.options().get("header");
        if (!(header instanceof Map<?, ?> h)) {
            return;
        }
        Object columns = h.get("columns");
        if (!(columns instanceof List<?> list)) {
            return;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> cell)) {
                continue;
            }
            Object value = cell.get("value");
            if (value == null) {
                continue;
            }
            String spec = String.valueOf(value).trim();
            boolean isCount = spec.equals("count");
            boolean isSum = spec.startsWith("sum:");
            if (!isCount && !isSum) {
                continue;
            }
            issues.add(Issue.warn("HERMITIX-SEED-SINK16", location
                    + "：header 里用了 " + (isCount ? "count" : "sum:" + spec.substring(4))
                    + "，但头行在 open 时就写出，那时还没有任何数据——该字段会恒为 0"
                    + "（笔数与合计只有 trailer 在 close 时才知道）；"
                    + "如需抬头文本请用 const:，如需汇总请挪到 trailer"));
        }
    }

    /** 关联映射在本实体行数下能取到的最大目标行号；无法识别返回 {@code null}。 */
    static Long maxMappedIndex(String by, long rows) {
        if (rows <= 0) {
            return 0L;
        }
        String s = by == null ? "oneToOne" : by.trim();
        if (s.isEmpty() || "oneToOne".equals(s)) {
            return rows - 1;
        }
        int lp = s.indexOf('(');
        if (lp < 0 || !s.endsWith(")")) {
            return null;
        }
        long arg;
        try {
            arg = Long.parseLong(s.substring(lp + 1, s.length() - 1).trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return switch (s.substring(0, lp).trim()) {
            case "mod" -> Math.min(rows - 1, arg - 1);
            case "div" -> (rows - 1) / arg;
            case "fixed" -> arg;
            case "randomIn" -> arg - 1;
            default -> null;
        };
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * custom（逃生舱）的静态校验：必须带 generate 闭包。
     *
     * <p>闭包随脚本整体过编译期沙箱（SandboxTest 有 custom 专用载荷断言）；
     * 此处只管「配置形态对不对」。逻辑类型默认 STRING——需要其它类型
     * 就在闭包里返回 spi.model.Value。
     */
    private void validateCustom(FieldDef field, String location, List<Issue> issues) {
        if (!"custom".equals(field.type())) {
            return;
        }
        Object generate = field.params().get("generate");
        if (generate == null) {
            issues.add(Issue.error("HERMITIX-SEED-CUS10", location
                    + "：custom 字段缺少 generate 闭包（写法：type: \"custom\", generate: { f -> ... }）"));
        } else if (!(generate instanceof groovy.lang.Closure)) {
            issues.add(Issue.error("HERMITIX-SEED-CUS10", location
                    + "：generate 必须是闭包（{ f -> ... }），实际：" + generate.getClass().getName()));
        }
    }
}