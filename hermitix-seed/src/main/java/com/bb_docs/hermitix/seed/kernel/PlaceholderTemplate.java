package com.bb_docs.hermitix.seed.kernel;

import java.time.format.DateTimeFormatter;
import java.math.BigDecimal;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 占位符模板引擎（docs/32 MDU-2，公共件之一）：把 {@code {占位符}} 替换为实际值。
 *
 * <p>从 {@link NamingTemplate}（文件名渲染）泛化而来，是 XML / JSON / MT940 / CAMT /
 * Word / 对账单 PDF / Excel 模板填充七种「结构模板」形式的共同底座——
 * 它们都是「一份带占位符的模板 + 一种填充时机」，不再各写一套格式化器。
 *
 * <p>两种渲染时机（与定长的 header/body/trailer 生命周期同构）：
 * <ul>
 *   <li>{@link #renderRow} —— 行级：每条数据渲染一次，可用
 *       {@code {值:字段}} {@code {param:名}} {@code {date:格式}} {@code {seq:宽度}}
 *       {@code {entity}} {@code {script}} {@code {runId}} {@code {batch}}；</li>
 *   <li>{@link #renderFile} —— 文件级（close 时）：在行级基础上多支持
 *       {@code {汇总:count}} {@code {汇总:sum:字段}}——那两个值只有写完全部行才存在，
 *       行级见到直接报错（同 docs/12 §5.2 头行写 count 的坑，不能等它静默变 0）。</li>
 * </ul>
 *
 * <p>转义策略由调用方注入（{@code UnaryOperator<String>}）：XML sink 注入 XML 转义、
 * JSON sink 注入 JSON 转义、文件名渲染注入恒等——**替换的值**一律过转义，
 * 模板字面部分原样保留，这样同一份模板在不同 sink 下语义一致。
 *
 * <p>纯函数：不读时钟（时间一律走冻结的 {@code vars.now()}）、不取随机，
 * 保证同种子逐字节可复现（CLAUDE.md 生成函数纯的约定）。
 *
 * <p>跨实体循环体（{@code {#each}}）**刻意未做**：引擎按实体顺序处理，
 * 嵌套需要按父行缓存子实体行，复杂度高；等 MDU-7 报文模板有真实样本需要时
 * 再评估，不造没人用的轮子（docs/32 §5 决策 2 的修订，2026-11-12）。
 */
public final class PlaceholderTemplate {

    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]+)}");
    private static final String AGG = "汇总";

    private PlaceholderTemplate() {
    }

    /** 行级渲染：占位符取值后过 {@code escape}，模板字面部分原样保留。 */
    public static String renderRow(String template, NamingVars vars, UnaryOperator<String> escape) {
        return render(template, vars, null, 0L, escape);
    }

    /**
     * 文件级渲染（close 时）：额外支持 {@code {汇总:count}} 与 {@code {汇总:sum:字段}}。
     *
     * @param count   已写出的明细行数
     * @param sums    各字段合计；未累计到的字段按 "0"（与定长 trailer 同口径）
     */
    public static String renderFile(String template, NamingVars vars, long count,
                                    Map<String, BigDecimal> sums, UnaryOperator<String> escape) {
        return render(template, vars, sums == null ? Map.of() : sums, count, escape);
    }

    /**
     * 运行期预渲染（控制节点派发前用）：只解析**与行无关**的占位符
     * （param/date/time/datetime/seq/batch/runId/entity/script），
     * {@code {值:…}} 与 {@code {汇总:…}} **原样保留**——它们分别归行级与文件级渲染。
     * 未知占位符同样保留：到真正的渲染阶段再报错，错误定位才指着真出事的那行。
     */
    public static String renderRunScoped(String template, NamingVars vars) {
        Matcher m = TOKEN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String token = m.group(1).trim();
            String name = token.indexOf(':') >= 0 ? token.substring(0, token.indexOf(':')) : token;
            String out = switch (name) {
                case "param", "date", "time", "datetime", "seq", "batch", "runId", "entity",
                        "script" -> resolveRow(token, vars);
                default -> null;
            };
            m.appendReplacement(sb, Matcher.quoteReplacement(out == null ? m.group(0) : out));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String render(String template, NamingVars vars,
                                 Map<String, BigDecimal> sums, long count,
                                 UnaryOperator<String> escape) {
        Matcher m = TOKEN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String token = m.group(1).trim();
            String value = sums == null
                    ? resolveRow(token, vars)
                    : resolveFile(token, vars, sums, count);
            m.appendReplacement(sb, Matcher.quoteReplacement(escape.apply(value)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String resolveRow(String token, NamingVars vars) {
        int colon = token.indexOf(':');
        String name = colon < 0 ? token : token.substring(0, colon);
        String arg = colon < 0 ? null : token.substring(colon + 1);
        return switch (name) {
            case AGG -> throw new IllegalArgumentException(
                    "汇总占位符 {" + token + "} 只有文件级渲染（收尾/close 时）可用："
                            + "此时一行数据都还没生成，笔数与合计尚不存在；"
                            + "请把含 {汇总:…} 的段落放到收尾模板（或定长的 trailer）里");
            case "entity" -> vars.entity();
            case "script" -> vars.script();
            case "runId" -> vars.runId();
            case "batch" -> vars.batch();
            case "date" -> format(vars, arg, "yyyy-MM-dd");
            case "time" -> format(vars, arg, "HHmmss");
            case "datetime" -> format(vars, arg, "yyyyMMddHHmmss");
            case "seq" -> seq(vars.seq(), arg);
            case "param" -> {
                String v = vars.params().get(arg);
                if (v == null) {
                    throw new IllegalArgumentException("模板引用了未定义的参数：{param:" + arg + "}");
                }
                yield v;
            }
            case "值" -> {
                // {值:字段} 或 {值:字段:格式}——格式段用 java.util.Formatter 语义
                // （Locale.ROOT 固定，防平台区域差异破坏逐字节复现），仅支持数值
                if (arg == null || arg.isBlank()) {
                    throw new IllegalArgumentException("无法解析的占位符：{值}（应为 {值:字段} 或 {值:字段:格式}）");
                }
                String field = arg;
                String pattern = null;
                if (arg != null && arg.indexOf(':') >= 0) {
                    int second = arg.indexOf(':');
                    field = arg.substring(0, second);
                    pattern = arg.substring(second + 1);
                }
                String v = vars.rowValues().get(field);
                if (v == null) {
                    throw new IllegalArgumentException("模板引用了本行不存在的字段：{值:" + field + "}");
                }
                if (pattern == null) {
                    yield v;
                }
                try {
                    // %d 等整数转换不收 BigDecimal；按值形态选包装类型
                    Number number = v.indexOf('.') < 0 && v.indexOf('e') < 0 && v.indexOf('E') < 0
                            ? Long.parseLong(v)
                            : new BigDecimal(v);
                    yield String.format(java.util.Locale.ROOT, pattern, number);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("占位符 {值:" + field + ":" + pattern
                            + "} 的格式化要求字段值是数字，实际：「" + v + "」");
                }
            }
            default -> throw new IllegalArgumentException("无法解析的占位符：{" + token + "}");
        };
    }

    private static String resolveFile(String token, NamingVars vars,
                                      Map<String, BigDecimal> sums, long count) {
        if (token.startsWith(AGG + ":")) {
            String spec = token.substring(AGG.length() + 1);
            if (spec.equals("count")) {
                return Long.toString(count);
            }
            if (spec.startsWith("sum:")) {
                BigDecimal total = sums.get(spec.substring(4));
                return total == null ? "0" : total.toPlainString();
            }
            throw new IllegalArgumentException("无法识别的汇总取值：{" + token + "}"
                    + "（支持 {汇总:count} 与 {汇总:sum:字段}）");
        }
        return resolveRow(token, vars);
    }

    /**
     * 按格式串渲染时间；**空格式串回落到 defaultValue**。
     *
     * <p>不能按 {@code ""} 解析：那会渲染出**空串**，于是文件名里出现连续下划线、
     * 甚至空文件名——安静且难查。{@code {date:}} 这种写法通常是笔误，按各自默认格式
     * 产出比产出空串更符合预期。
     */
    private static String format(NamingVars vars, String pattern, String defaultValue) {
        String effective = pattern == null || pattern.isBlank() ? defaultValue : pattern;
        return vars.now().format(DateTimeFormatter.ofPattern(effective));
    }

    private static String seq(long value, String widthArg) {
        String s = Long.toString(value);
        if (widthArg == null) {
            return s;
        }
        int width = Integer.parseInt(widthArg);
        return width > s.length() ? "0".repeat(width - s.length()) + s : s;
    }
}
