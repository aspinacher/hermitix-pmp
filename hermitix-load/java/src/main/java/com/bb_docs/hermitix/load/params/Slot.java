package com.bb_docs.hermitix.load.params;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 单个虚拟用户的取值游标。与 Go 版 {@code internal/params.Slot} 对应。
 *
 * <p><b>按用户隔离是 unique 语义的底线</b>：若共享游标，多个用户会取到
 * 同一条数据（如同一手机号），压测结果直接失真。所以每个虚拟用户
 * 持有自己的 Slot（Go 侧 Loader.slots[userID][name] 同一结构）。
 */
public final class Slot {

    private static final Random RAND = new Random();

    private final String name;
    private final String strategy;
    private final List<String> data;
    /** unique 模式下已发出的值。 */
    private final java.util.HashSet<String> issued = new java.util.HashSet<>();

    /** 下一次应取的索引。 */
    private int cursor;

    public Slot(String name, String strategy, List<String> data) {
        this.name = name;
        this.strategy = strategy == null || strategy.isEmpty() ? "sequential" : strategy;
        this.data = data == null ? new ArrayList<>() : data;
    }

    /**
     * 取下一个值。
     *
     * <p>sequential 循环取（数据取尽后从头开始），random 随机取，
     * unique 优先取未发出的，全部发完后退化并在返回值里报错——
     * 静默重复会让"唯一账号"类压测悄悄失效。语义与 Go 版逐条对应。
     */
    public String next() {
        if (data.isEmpty()) {
            throw new IllegalStateException("参数 " + name + " 的数据源为空");
        }
        switch (strategy) {
            case "random":
                return data.get(RAND.nextInt(data.size()));

            case "unique":
                // 最多扫两轮找未发出的值;两轮扫完说明池子真的尽了。
                for (int pass = 0; pass < data.size() * 2; pass++) {
                    String candidate = data.get(cursor % data.size());
                    cursor++;
                    if (!issued.contains(candidate)) {
                        issued.add(candidate);
                        return candidate;
                    }
                }
                // 数据池耗尽：保持服务可用（不抛），但让调用方从错误里看见——
                // "唯一账号用完了"压测结果不可信，必须留痕。
                String fallback = data.get(cursor % data.size());
                cursor++;
                exhaustion = true;
                return fallback;

            default: // sequential
                String v = data.get(cursor % data.size());
                cursor++;
                return v;
        }
    }

    /** unique 池是否已耗尽（压测结果里"唯一账号重复"的标志）。 */
    private boolean exhaustion;

    public boolean exhausted() {
        return exhaustion;
    }
}