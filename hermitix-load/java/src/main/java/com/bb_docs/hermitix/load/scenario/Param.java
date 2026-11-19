package com.bb_docs.hermitix.load.scenario;

import java.util.Map;

/** 参数化声明——与 Go 版 {@code internal/scenario.Param} 逐字段对应。 */
public final class Param {

    public String name;
    /** local | tdm。 */
    public String source;
    public Local local = new Local();
    public Tdm tdm = new Tdm();

    /** 本地参数文件通道（.dat / .csv）。 */
    public static final class Local {
        public String file;
        /** sequential | random | unique。 */
        public String strategy;
        /** 每轮迭代取一次，还是每次引用都取。 */
        public boolean oncePerIteration;
    }

    /** TDM 集中取数通道。 */
    public static final class Tdm {
        public String endpoint;
        public String space;
        /** 支持 ${ENV_VAR} 形式，避免写死。 */
        public String token;
        public int prefetch;
        public int timeoutMs;
        /** strict | degrade。 */
        public String onUnavailable;
        /** degrade 模式必填。 */
        public String fallbackFile;
    }

    /** 兼容 snakeyaml 解出的原始形态（Map 绑定用）。 */
    public static Param fromMap(Map<String, Object> m) {
        Param p = new Param();
        p.name = Str.str(m, "name");
        p.source = Str.str(m, "source");
        if (m.get("local") instanceof Map<?, ?> l) {
            p.local.file = Str.str(l, "file");
            p.local.strategy = Str.str(l, "strategy");
            p.local.oncePerIteration = Str.boolOf(l, "oncePerIteration");
        }
        if (m.get("tdm") instanceof Map<?, ?> t) {
            p.tdm.endpoint = Str.str(t, "endpoint");
            p.tdm.space = Str.str(t, "space");
            p.tdm.token = Str.str(t, "token");
            p.tdm.prefetch = Str.intOf(t, "prefetch");
            p.tdm.timeoutMs = Str.intOf(t, "timeoutMs");
            p.tdm.onUnavailable = Str.str(t, "onUnavailable");
            p.tdm.fallbackFile = Str.str(t, "fallbackFile");
        }
        return p;
    }
}
