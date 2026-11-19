package com.bb_docs.hermitix.load.scenario;

import java.util.Map;

/**
 * 数据出口声明——与 Go 版 {@code internal/scenario.Sink} 逐字段对应。
 *
 * <b>已知范围限制（阶段 4 补齐）</b>：Go 版用自定义 UnmarshalYAML 兼容
 * {@code sinks: [term, json]} 的纯字符串简写；Java 版的绑定器同样处理
 * （见 {@code ScenarioLoader#bindSinks}），行为对齐。
 */
public final class Sink {

    /** term / json / html / jsonl / prometheus / controller / otlp。 */
    public String type;
    /** json / html / jsonl 的输出目录。 */
    public String dir;
    /** prometheus / controller / otlp 的目标地址。 */
    public String url;
    /** 远程 sink 的推送间隔，默认 1s；落盘型 sink 不读它。 */
    public int intervalSec;

    public static Sink of(String type) {
        Sink s = new Sink();
        s.type = type;
        return s;
    }

    public static Sink fromMap(Map<String, Object> m) {
        Sink s = new Sink();
        s.type = Str.str(m, "type");
        s.dir = Str.str(m, "dir");
        s.url = Str.str(m, "url");
        s.intervalSec = Str.intOf(m, "intervalSec");
        return s;
    }
}
