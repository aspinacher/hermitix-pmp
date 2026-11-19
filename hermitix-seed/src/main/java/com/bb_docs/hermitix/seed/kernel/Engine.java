package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * 执行引擎：按行号推进，按字段声明顺序逐字段求值，交给 Sink 落盘（见 docs/11 §2）。
 *
 * <p>关联通过取值池按行号解析：引用其它实体某行时按需惰性生成该行（见 docs/11 §5/§6）。
 * 实体生成顺序不影响结果（行号驱动，可乱序/分片）。
 */
public final class Engine {

    private static final int MAX_REF_DEPTH = 64;
    private static final int MAX_REROLL = 20;

    private final GeneratorRegistry generators;
    private final Map<String, String> params;
    private final long runSeed;
    private final Map<String, EntityDef> entities;
    private final DictRegistry dicts;
    private final RowPool pool;

    /** 无关联、无字典场景的便捷构造。 */
    public Engine(GeneratorRegistry generators, Map<String, String> params, long runSeed) {
        this(generators, params, runSeed, List.of(), new DictRegistry(), 100_000);
    }

    /** 有关联、无字典的便捷构造。 */
    public Engine(GeneratorRegistry generators, Map<String, String> params, long runSeed,
                  List<EntityDef> entities, int poolCapacity) {
        this(generators, params, runSeed, entities, new DictRegistry(), poolCapacity);
    }

    public Engine(GeneratorRegistry generators, Map<String, String> params, long runSeed,
                  List<EntityDef> entities, DictRegistry dicts, int poolCapacity) {
        this.generators = generators;
        this.params = params == null ? Map.of() : Map.copyOf(params);
        this.runSeed = runSeed;
        this.entities = new LinkedHashMap<>();
        for (EntityDef e : entities) {
            this.entities.put(e.name(), e);
        }
        this.dicts = dicts == null ? new DictRegistry() : dicts;
        this.pool = new RowPool(poolCapacity);
    }

    /** 取值池的重算统计：未命中即真的重算了一遍。 */
    public double poolMissRate() {
        return pool.missRate();
    }

    /** 取值池命中次数。 */
    public long poolHits() {
        return pool.hits();
    }

    /** 取值池当前驻留的行数（用于诊断与测试：验证 LRU 上界按容量走）。 */
    public int poolSize() {
        return pool.size();
    }

    /** 取值池未命中次数。 */
    public long poolMisses() {
        return pool.misses();
    }

    /** 生成实体的全部行并写入 sink；返回实际行数。 */
    public long run(EntityDef entity, Sink sink, SinkContext sinkContext) {
        sink.open(sinkContext);
        try {
            generate(entity, sink::write);
            sink.flush();
            return entity.rows();
        } finally {
            sink.close();
        }
    }

    /** 逐行生成并交给 consumer：多端输出共用同一趟生成（见 docs/04 §8）。 */
    public void generate(EntityDef entity, java.util.function.Consumer<RowData> consumer) {
        for (long i = 0; i < entity.rows(); i++) {
            consumer.accept(evalRow(entity, i, i));
        }
    }

    /**
     * 分片并行生成，并按行号升序交给 consumer —— 结果与 {@link #generate} **逐字节一致**
     * （见 docs/11 §9）。因为每行的值只由行号派生，与分片方案无关。
     *
     * <p>**不缓冲整片**：早先的实现是「每片算完塞进 List 再按序交给 consumer」，
     * 那会让内存随分片大小增长（实测 200 万行 / 4 片约 808 MB，见 docs/27 §5），
     * 违背「全程流式、内存与行数无关」的承诺——分片本该是用来**省内存**的。
     * 现在改为：分片线程并行**求值**，经 {@link OrderedBarrier} 按片序**逐行交付**，
     * 同一时刻只有少数行在途。
     *
     * @param shardCount 分片数；{@code <= 1} 时退化为串行
     */
    public void generateSharded(EntityDef entity, int shardCount, Consumer<RowData> consumer) {
        if (shardCount <= 1) {
            generate(entity, consumer);
            return;
        }
        List<long[]> ranges = Sharding.split(entity.rows(), shardCount);
        OrderedBarrier barrier = new OrderedBarrier(ranges.size());
        for (int shard = 0; shard < ranges.size(); shard++) {
            final long[] range = ranges.get(shard);
            final int index = shard;
            CompletableFuture.runAsync(() -> {
                try {
                    for (long i = range[0]; i < range[1]; i++) {
                        // 求值在各分片线程并行；交付由 barrier 按片序串行化
                        barrier.submit(index, evalRow(entity, i, i), consumer);
                    }
                    barrier.finish(index);
                } catch (Throwable t) {
                    barrier.fail(t);
                }
            });
        }
        barrier.awaitAll();
    }

    /** 求一行（公开以便单测与预览）。 */
    public RowData evalRow(EntityDef entity, long rowIndex, long globalIndex) {
        return evalRow(entity, rowIndex, globalIndex, 0);
    }

    private RowData evalRow(EntityDef entity, long rowIndex, long globalIndex, int depth) {
        if (depth > MAX_REF_DEPTH) {
            throw new IllegalStateException("关联引用层数过深（疑似循环引用）：" + entity.name());
        }
        RowState state = new RowState(entity.name(), rowIndex, globalIndex, params, runSeed,
                this::resolveRef, dicts::values, depth);
        for (FieldDef f : entity.fields()) {
            state.evaluated.put(f.name(), evaluateField(entity, f, state));
        }
        List<RowData.NamedValue> values = new ArrayList<>(state.evaluated.size());
        state.evaluated.forEach((name, value) -> values.add(new RowData.NamedValue(name, value)));
        return new RowData(entity.name(), rowIndex, globalIndex, values);
    }

    /**
     * 求一个字段的值，并执行字段级校验与失败策略（见 docs/09 §3.1）。
     *
     * <p>重掷（默认策略）用 {@code purpose = "reroll#t"} 派生新种子流，
     * 因此重掷过程确定、可复现（见 docs/11 §4）。
     */
    /**
     * 静态校验单个字段的 {@code check} 配置能否配错（不需要真实值）。
     *
     * <p>给 {@code ScriptValidator}（也就是 {@code check} 命令）用：让
     * 「min/max 配在文本字段上」这类错在**运行之前**就报出来，
     * 而不是等 {@link #evaluateField} 跑到那一行才炸——那时批次已跑了一半。
     *
     * <p>返回中文原因，没问题返回 {@code null}。
     */
    public static String checkConfigError(String generatorType, Map<String, Object> fieldParams) {
        return FieldChecks.configError(generatorType, fieldParams);
    }

    /**
     * 值修饰层（docs/32 MDU-10）：生成器产出、校验通过之后，写盘之前的字段级变换。
     *
     * <p>{@code nullRate}（空值注入率）：按该概率把值置为**逻辑类型保留的空值**
     * （{@code new Value(type, null)}）——JDBC 置 NULL、CSV/定长出空串、JSON 出 null，
     * 各端语义由各自输出端定义。掷骰用 {@code purpose="null"} 的独立种子流：
     * 确定性、可分片、同种子逐字节复现（生成函数纯的约定在这里同样成立）。
     *
     * <p>本来就是空值的不再处理；rate ≤ 0 直接透传（零开销路径）。
     * {@code edgeRate}（边界值注入率）：按概率把值替换为**字段声明区间的边界**
     * （int/decimal 取 min/max、date 取 from/to、enum 取首/末值、str 取
     * minLen/maxLen 长度）——银行测「边界值会不会炸」的常规手段。空值优先于边界
     * （`nullRate` 先判）：一个是「没值」，一个是「极值」，混在一起语义不清。
     * 全半角仍待办（docs/31 #16）。
     */
    private Value decorate(FieldDef field, Value value, RowState state) {
        // 三条独立修饰链（顺序固定）：nullRate → edgeRate → width。
        // 每条各自可单独配置、互不依赖。曾经把 edgeRate 塞进 nullRate 分支内，
        // 导致「只配 edgeRate」时整个修饰层被早退跳过——注入静默不生效
        // （正是 6 个新测试逼出来的产品缺陷）。
        Value result = value;
        if (field.params().get("nullRate") != null) {
            result = applyNullRate(field, value, state);
        }
        result = applyEdge(field, result, state);
        return applyWidth(field, result, state);
    }

    /**
     * widthMode 全半角转换（docs/31 #16 残留项）：三档确定性行为——
     * <ul>
     *   <li>{@code full}：ASCII 可见字符全角化（含空格 → 全角空格），测「全角炸弹」；</li>
     *   <li>{@code half}：全角字符半角化，测「下游只吃 ASCII」；</li>
     *   <li>{@code mixed}：按行号奇偶交替（偶数原样、奇数全角）——真实数据
     *       本来就是混合的，这是最常见的测试诉求。</li>
     * </ul>
     * 转换只作用于**呈现文本**（{@code Value#text}），逻辑类型不变——
     * JDBC 等端按 raw 绑定，不会把全角文本塞进数字列。
     */
    private Value applyWidth(FieldDef field, Value value, RowState state) {
        Object w = field.params().get("widthMode");
        if (w == null || value == null || value.raw() == null) {
            return value;
        }
        String mode = String.valueOf(w).trim().toLowerCase(java.util.Locale.ROOT);
        String text = value.asText();
        if (text == null || text.isEmpty()) {
            return value;
        }
        String converted = switch (mode) {
            case "full" -> toFull(text);
            case "half" -> toHalf(text);
            case "mixed" -> state.rowIndex % 2 == 0 ? text : toFull(text);
            default -> throw new IllegalArgumentException("字段 " + field.name()
                    + " 的 width 必须是 full/half/mixed，当前：" + w + "（check 命令可提前发现）");
        };
        return converted.equals(text) ? value
                : new Value(value.type(), value.raw(), converted);
    }

    /** ASCII 可见字符（含空格）→ 全角对应字符。 */
    private static String toFull(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c == 0x20) {
                sb.append('\u3000');
            } else if (c >= 0x21 && c <= 0x7E) {
                sb.append((char) (c - 0x21 + 0xFF01));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 全角字符 → ASCII 对应字符（全角空格 → 半角空格）。 */
    private static String toHalf(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c == 0x3000) {
                sb.append(' ');
            } else if (c >= 0xFF01 && c <= 0xFF5E) {
                sb.append((char) (c - 0xFF01 + 0x21));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** nullRate 空值注入：概率命中则置为逻辑类型保留的空值。 */
    private Value applyNullRate(FieldDef field, Value value, RowState state) {
        Map<String, Object> params = field.params();
        if (value == null || value.raw() == null) {
            return value;
        }
        Object rateOpt = params.get("nullRate");
        double rate;
        try {
            rate = rateOpt instanceof Number n ? n.doubleValue()
                    : Double.parseDouble(String.valueOf(rateOpt).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("字段 " + field.name()
                    + " 的 nullRate 必须是数字，当前：" + rateOpt + "（check 命令可提前发现）");
        }
        if (rate <= 0) {
            return value;
        }
        if (rate > 1) {
            throw new IllegalArgumentException("字段 " + field.name()
                    + " 的 nullRate 必须在 [0,1] 内，当前：" + rate + "（check 命令可提前发现）");
        }
        GenContext ctx = new GenContextImpl(state, field.name(), params, "null");
        if (ctx.rng().nextDouble() < rate) {
            return new Value(value.type(), null);
        }
        return value;
    }

    /** edgeRate 的解析与掷骰（边界值来源见 {@link #edgeValue}）。 */
    private Value applyEdge(FieldDef field, Value value, RowState state) {
        Map<String, Object> params = field.params();
        Object edgeOpt = params.get("edgeRate");
        if (edgeOpt == null || value == null || value.raw() == null) {
            return value;
        }
        double rate;
        try {
            rate = edgeOpt instanceof Number n ? n.doubleValue()
                    : Double.parseDouble(String.valueOf(edgeOpt).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("字段 " + field.name()
                    + " 的 edgeRate 必须是数字，当前：" + edgeOpt + "（check 命令可提前发现）");
        }
        if (rate <= 0) {
            return value;
        }
        if (rate > 1) {
            throw new IllegalArgumentException("字段 " + field.name()
                    + " 的 edgeRate 必须在 [0,1] 内，当前：" + rate + "（check 命令可提前发现）");
        }
        GenContext ctx = new GenContextImpl(state, field.name(), params, "edge");
        if (ctx.rng().nextDouble() < rate) {
            return edgeValue(field, value, ctx.rng());
        }
        return value;
    }

    /**
     * 边界值注入（docs/31 #31 的 edgeRate 半场）：掷骰命中后把值替换为字段
     * 声明区间的边界。取哪一边由 {@code purpose="edge"} 的独立种子流决定
     * （确定性、可分片、同种子复现——与 nullRate 同一套机制）。
     *
     * <p>没有可认边界的类型（如 dict/ref/name）**原值返回**（不炸）：边界注入是
     * 锦上添花，不该因为某个类型没有 min/max 就让整批跑不动。
     */
    private static Value edgeValue(FieldDef field, Value value, Rng rng) {
        Map<String, Object> p = field.params();
        boolean hi = rng.nextBoolean();
        try {
            switch (field.type()) {
                case "int" -> {
                    Object b = hi ? p.get("max") : p.get("min");
                    if (b != null) {
                        return Value.ofInt(Long.parseLong(String.valueOf(b).trim()));
                    }
                }
                case "decimal" -> {
                    Object b = hi ? p.get("max") : p.get("min");
                    if (b != null) {
                        return Value.ofDecimal(new BigDecimal(String.valueOf(b).trim()));
                    }
                }
                case "date" -> {
                    Object b = hi ? p.get("to") : p.get("from");
                    String format = p.get("format") == null ? "yyyyMMdd"
                            : String.valueOf(p.get("format"));
                    if (b != null) {
                        return Value.ofDate(LocalDate.parse(String.valueOf(b).trim()), format);
                    }
                }
                case "enum" -> {
                    List<String> values = strList(p.get("values"));
                    if (!values.isEmpty()) {
                        return Value.of(hi ? values.get(values.size() - 1) : values.get(0));
                    }
                }
                case "str" -> {
                    Object b = hi ? p.get("maxLen") : p.get("minLen");
                    if (b != null) {
                        int n = Math.max(1, Integer.parseInt(String.valueOf(b).trim()));
                        return Value.of("x".repeat(n));
                    }
                }
                default -> {
                }
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("字段 " + field.name()
                    + " 的边界参数不是数字（min/max/minLen/maxLen）：" + e.getMessage(), e);
        }
        return value;   // 无边界可注入 → 原值
    }

    /** 与 {@code Options.strList} 同口径：List 原样用；字符串按逗号切（去空白、丢空项）。 */
    private static List<String> strList(Object raw) {
        if (raw instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            for (Object o : list) {
                out.add(String.valueOf(o));
            }
            return out;
        }
        if (raw == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String s : String.valueOf(raw).split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private Value evaluateField(EntityDef entity, FieldDef field, RowState state) {
        Generator generator = generators.get(field.type());
        Map<String, Object> fieldParams = field.params();
        String onFail = FieldChecks.onFail(fieldParams);
        String location = "实体 " + entity.name() + " 字段 " + field.name();

        for (int attempt = 0; ; attempt++) {
            String purpose = attempt == 0 ? "value" : "reroll#" + attempt;
            GenContext ctx = new GenContextImpl(state, field.name(), fieldParams, purpose);
            Value value = generator.generate(ctx);
            String failure = FieldChecks.check(fieldParams, value);
            if (failure == null) {
                return decorate(field, value, state);
            }
            switch (onFail) {
                case "mark" -> {
                    return value;   // 保留值，不中止
                }
                case "error" -> throw new IllegalStateException(location + "：" + failure);
                case "skip" -> throw new IllegalStateException(
                        location + "：onFail=skip 暂不支持（见 docs/09 §3.1）");
                default -> {
                    if (attempt >= MAX_REROLL) {
                        throw new IllegalStateException(location + "：重掷 " + MAX_REROLL
                                + " 次仍不满足校验（" + failure + "）");
                    }
                }
            }
        }
    }

    private Value resolveRef(String entityName, String field, long rowIndex, int depth) {
        EntityDef target = entities.get(entityName);
        if (target == null) {
            throw new IllegalArgumentException("关联引用了未声明的实体：" + entityName);
        }
        if (rowIndex < 0 || rowIndex >= target.rows()) {
            throw new IllegalArgumentException("关联越界：" + entityName + " 第 " + rowIndex
                    + " 行，但该实体仅 " + target.rows() + " 行");
        }
        RowData row = pool.get(target, rowIndex, idx -> evalRow(target, idx, idx, depth + 1));
        Value value = row.value(field);
        if (value == null) {
            throw new IllegalArgumentException("关联字段不存在：" + entityName + "." + field);
        }
        return value;
    }

    /**
     * 按分片顺序逐行交付的屏障。
     *
     * <p>规则：第 {@code s} 片的行必须等第 {@code s-1} 片交付完才能交出去，
     * 保证 consumer 收到的仍是行号升序。片内在途的行用一个很小的 FIFO 中转
     * （只在「本片算得快、前一片还没交完」时才积压），不会缓冲整片。
     */
    private static final class OrderedBarrier {

        private final ReentrantLock lock = new ReentrantLock();
        private final Condition advanced = lock.newCondition();
        private int turn;          // 当前允许交付的分片号
        private int alive;         // 还没宣布结束的分片数
        private Throwable failure;

        OrderedBarrier(int shards) {
            alive = shards;
        }

        /**
         * 交一行。**轮到本片**才交给 consumer；没轮到就等待，
         * 由 {@link #finish} 在前一片结束后放行。等待中的线程在失败时也会被唤醒。
         */
        void submit(int shard, RowData row, Consumer<RowData> consumer) {
            lock.lock();
            try {
                while (turn != shard && failure == null) {
                    advanced.await();
                }
                if (failure == null) {
                    consumer.accept(row);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = failure == null ? e : failure;
            } finally {
                lock.unlock();
            }
        }

        /** 本片交付完毕：放行下一片，并唤醒可能在等待的线程。 */
        void finish(int shard) {
            lock.lock();
            try {
                if (turn == shard) {
                    turn++;
                }
                advanced.signalAll();
                alive--;
            } finally {
                lock.unlock();
            }
        }

        void fail(Throwable t) {
            lock.lock();
            try {
                if (failure == null) {
                    failure = t;
                }
                advanced.signalAll();
            } finally {
                lock.unlock();
            }
        }

        void awaitAll() {
            lock.lock();
            try {
                while (alive > 0 && failure == null) {
                    advanced.await();
                }
                if (failure != null) {
                    throw new IllegalStateException("分片并行生成失败", failure);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("分片并行生成被中断", e);
            } finally {
                lock.unlock();
            }
        }
    }
}
