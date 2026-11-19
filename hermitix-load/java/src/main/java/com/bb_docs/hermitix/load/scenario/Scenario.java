package com.bb_docs.hermitix.load.scenario;

/**
 * 一份完整的压测场景描述——<b>与 Go 版 {@code internal/scenario.Scenario}
 * 逐字段对应</b>（同样的 yaml 键），两版必须能读同一份 scenario.yaml。
 *
 * <p>默认值语义与 Go 完全一致：{@code ScenarioLoader} 先按
 * {@link #defaults()} 预填，再把"用户写了的"覆盖上去；
 * 因为 Go 侧把 0 一律按未写处理（0 用户/0 队列本身不是合法配置），
 * 所以"解析新对象 + 补零值默认"与 Go 的"预填默认再解析"最终状态等价。
 */
public final class Scenario {

    public String name;

    public Script script = new Script();
    public Pool pool = new Pool();
    public Throttle throttle = new Throttle();
    public Rampup rampup = new Rampup();
    public Run run = new Run();
    public java.util.List<Param> params = new java.util.ArrayList<>();
    public java.util.List<Sink> sinks = new java.util.ArrayList<>();
    public java.util.List<Sla> sla = new java.util.ArrayList<>();

    /** 运行模式常量（与 Go 同名常量一致）。 */
    public static final String MODE_OPEN = "open";
    public static final String MODE_FIXED = "fixed";
    public static final String MODE_CLOSED = "closed";
    public static final String MODE_DURATION = "duration";
    public static final String MODE_ITERATIONS = "iterations";
    public static final String MODE_MANUAL = "manual";
    public static final String MODE_ALL = "all";
    public static final String MODE_RAMPUP = "rampup";
    public static final String MODE_STEP = "step";

    /**
     * Go 版 {@code Defaults()} 的 Java 对应："不写也能跑"的可用配置。
     */
    public static Scenario defaults() {
        Scenario s = new Scenario();
        s.pool.workers.compose = 16;
        s.pool.workers.send = 32;
        s.pool.users = 100;
        s.pool.queue.request = 4096;
        s.pool.queue.response = 4096;
        s.throttle.mode = MODE_CLOSED;
        s.rampup.mode = MODE_ALL;
        s.run.mode = MODE_DURATION;
        s.run.durationSec = 60;
        return s;
    }

    /**
     * 补"整段子结构未写"的默认值。
     * 与 Go {@code applyZeroValueDefaults} 同一条注释成立：
     * 无法区分"写了 0"和"没写"，0 一律按未写处理。
     */
    public void applyZeroValueDefaults() {
        Scenario d = defaults();
        pool.applyDefaults(d.pool);
        if (rampup.mode == null || rampup.mode.isEmpty()) {
            rampup.mode = d.rampup.mode;
        }
        if (run.mode == null || run.mode.isEmpty()) {
            run.mode = d.run.mode;
        }
        if (run.durationSec <= 0 && MODE_DURATION.equals(run.mode)) {
            run.durationSec = d.run.durationSec;
        }
        if (throttle.mode == null || throttle.mode.isEmpty()) {
            throttle.mode = d.throttle.mode;
        }
        if (script.type == null || script.type.isEmpty()) {
            script.type = "lua";
        }
        if (script.protocol.driver == null || script.protocol.driver.isEmpty()) {
            script.protocol.driver = "http";
        }
        if (script.protocol.mode == null || script.protocol.mode.isEmpty()) {
            script.protocol.mode = "api";
        }
    }

    /**
     * Go 版 {@code minUsersForTPS}：假设每用户单轮迭代平均耗时下界
     * 100ms（单用户至多 10 QPS）——保守下限，实际 SUT 更快时同样 TPS
     * 需要更多用户同时在线才能撑住 I/O 并发。
     */
    public int minUsersForTps() {
        final int minPerUserQps = 10;
        int min = throttle.tps / minPerUserQps;
        if (throttle.tps % minPerUserQps != 0) {
            min++;
        }
        return Math.max(min, pool.users);
    }

    /**
     * 校验场景自洽性——Go 版 {@code Validate} 的核心规则移植。
     *
     * <b>阶段 4 待补</b>：validateParams / validateSinks / validateSLA
     * 的细则（Java 侧尚未消费这三段的功能，先不做假实现）。
     * 让"配错了"在启动时报错，而不是压到一半才发现数字对不上——这个目标
     * 与 Go 版一致。
     */
    public void validate() {
        if (name == null || name.isEmpty()) {
            throw new ScenarioLoader.ScenarioException("缺少 name");
        }

        // 脚本类型(docs/23 §3 的三态):jar(编译产物)/groovy/lua 都按
        // 包内相对路径取;go 是旧取值(编译产物的注册名形式),继续认以兼容
        // 备份分支写法的场景。
        switch (script.type) {
            case "jar", "groovy", "lua", "yaml" -> {
                if (script.path == null || script.path.isEmpty()) {
                    throw new ScenarioLoader.ScenarioException(
                            script.type + " 模式必须指定 script.path");
                }
            }
            case "go" -> {
                // go/jar 的旧写法要注册名;新写法要 jar 路径。
                // 两者都要能过——用户在两种形态间迁移时不该被校验拦下。
                if ((script.path == null || script.path.isEmpty())
                        && (script.name == null || script.name.isEmpty())) {
                    throw new ScenarioLoader.ScenarioException(
                            "go 模式必须指定 script.path（jar 路径）"
                                    + " 或 script.name（脚本注册名）");
                }
            }
            default -> throw new ScenarioLoader.ScenarioException(
                    "script.type 仅支持 jar | groovy | lua（go 兼容旧写法），"
                            + "实得 \"" + script.type + "\"");
        }

        if (pool.users <= 0) {
            throw new ScenarioLoader.ScenarioException(
                    "pool.users 必须大于 0，实得 " + pool.users);
        }
        if (pool.workers.compose <= 0 || pool.workers.send <= 0) {
            throw new ScenarioLoader.ScenarioException(
                    "pool.workers.compose / send 必须大于 0");
        }
        if (pool.workers.compose > pool.users) {
            throw new ScenarioLoader.ScenarioException(
                    "pool.workers.compose(" + pool.workers.compose + ") 大于 pool.users("
                            + pool.users + ")：组装线程多于用户槽位会导致部分线程空转，请调小或增大 users");
        }

        switch (throttle.mode) {
            case MODE_OPEN -> {
                // 无额外要求。
            }
            case MODE_FIXED -> {
                if (throttle.tps <= 0) {
                    throw new ScenarioLoader.ScenarioException(
                            "fixed 模式必须指定 throttle.tps 且大于 0");
                }
                // fixed 模式下 users 是"同时存活的用户上限"，必须够大。
                int minUsers = minUsersForTps();
                if (pool.users < minUsers) {
                    throw new ScenarioLoader.ScenarioException(
                            "fixed 模式目标 " + throttle.tps + " TPS 至少需要 " + minUsers
                                    + " 个用户槽位（按每用户最少 1 QPS 估算），实得 "
                                    + pool.users + "；请增大 pool.users");
                }
            }
            case MODE_CLOSED -> {
                // closed 模式由 users 决定并发，无需 tps。
            }
            default -> throw new ScenarioLoader.ScenarioException(
                    "throttle.mode 仅支持 open | fixed | closed，实得 \"" + throttle.mode + "\"");
        }

        switch (rampup.mode) {
            case MODE_ALL -> {
            }
            case MODE_RAMPUP -> {
                if (rampup.rampupSec <= 0) {
                    throw new ScenarioLoader.ScenarioException(
                            "rampup 模式必须指定 rampup.rampupSec 且大于 0");
                }
            }
            case MODE_STEP -> {
                if (rampup.step.everySec <= 0 || rampup.step.addUsers <= 0) {
                    throw new ScenarioLoader.ScenarioException(
                            "step 模式必须指定 rampup.step.everySec 与 addUsers，且均大于 0");
                }
            }
            default -> throw new ScenarioLoader.ScenarioException(
                    "rampup.mode 仅支持 all | rampup | step，实得 \"" + rampup.mode + "\"");
        }

        switch (run.mode) {
            case MODE_DURATION -> {
                if (run.durationSec <= 0) {
                    throw new ScenarioLoader.ScenarioException(
                            "duration 模式必须指定 run.durationSec 且大于 0");
                }
            }
            case MODE_ITERATIONS -> {
                if (run.iterations <= 0) {
                    throw new ScenarioLoader.ScenarioException(
                            "iterations 模式必须指定 run.iterations 且大于 0");
                }
            }
            case MODE_MANUAL -> {
                // 无额外要求。
            }
            default -> throw new ScenarioLoader.ScenarioException(
                    "run.mode 仅支持 duration | iterations | manual，实得 \"" + run.mode + "\"");
        }
    }

    /** ${VAR} 环境变量展开。变量未定义归一为空串，由后续校验另行报错。 */
    public void expandEnvVars() {
        name = expandEnv(name);
        for (Param p : params) {
            p.name = expandEnv(p.name);
            p.local.file = expandEnv(p.local.file);
            p.tdm.endpoint = expandEnv(p.tdm.endpoint);
            p.tdm.space = expandEnv(p.tdm.space);
            p.tdm.token = expandEnv(p.tdm.token);
            p.tdm.fallbackFile = expandEnv(p.tdm.fallbackFile);
        }
    }

    static String expandEnv(String s) {
        if (s == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\$\\{([^}]+)\\}").matcher(s);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.append(s, last, m.start());
            String val = System.getenv(m.group(1));
            out.append(val == null ? "" : val);
            last = m.end();
        }
        out.append(s.substring(last));
        // YAML 里 `token: "${VAR}"` 展开后得到字面量引号——归一为空串。
        String r = out.toString();
        if (r.equals("\"\"") || r.equals("''")) {
            return "";
        }
        return r;
    }
}
