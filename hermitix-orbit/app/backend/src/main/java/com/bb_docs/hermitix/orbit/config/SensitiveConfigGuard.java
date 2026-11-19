package com.bb_docs.hermitix.orbit.config;

import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * **敏感配置键的形状自检**（S-170）：写 `sys_config` 时挡掉「把平台登录凭据写成了存储 / 邮件 /
 * 样本汇的密钥」这一类错误。
 *
 * <p>2026-11-01 的事故里 5 对键（`storage.s3.accessKey/secretKey`、`notify.smtp.username/password`、
 * `perf.sink.username/secret`）被写成 `admin` / `Admin@123456`，而覆盖层（{@link SysConfigOverrides}）
 * 只管「非空就生效」——于是一处写错，存储签 SigV4 失败、邮件发不出、样本汇写不进去，**三个域静默全坏，
 * 启动还不报错**。根因是**覆盖层没有校验层**。</p>
 *
 * <p><b>为什么判「等于平台登录名」而不是只判空</b>：这几个键的唯一合法形态是**外部系统的凭据**
 * （rustfs 的 accessKey、SMTP 账号、InfluxDB 账号），与本平台的用户账号是两套互不相干的东西。
 * 平台登录名出现在这里只有一种解释——**复制错了输入框**。这不是启发式，是一条可机械判定的不变式。</p>
 *
 * <p><b>为什么拒写而不是降级</b>：降级（写进去、只 warn）正是事故本来的形态——错误值已进库生效，
 * 下次 reload 照旧用它。而这几个键写错没有「半对」的可能。</p>
 *
 * <p><b>不做的事</b>：① 不做**连通性**探活——那让保存配置卡十几秒，且 SMTP / sink 的可用性是运行时状态，
 * 不是配置对错；② 不覆盖插件自己的渠道 / 场景层同名字段——那里由各插件校验（且那两层是「优先于平台配置」的）。</p>
 */
public final class SensitiveConfigGuard {

    /** 平台内置管理员的默认登录名（账号初始化时用；比对时小写化）。 */
    private static final String BUILTIN_ADMIN = "admin";

    /** `env:名字` 引用前缀（TD-4 口令外置指针形态，明文根本不进库）。 */
    private static final String ENV_PREFIX = "env:";

    /**
     * 受校验的敏感键 → 人类可读用途（报错文案用）。
     *
     * <p>**一处定义**：新增一类「外部系统凭据」只改这一处，报错文案与测试都从同一份取。</p>
     */
    private static final Map<String, String> SENSITIVE_KEYS = new LinkedHashMap<>();

    static {
        SENSITIVE_KEYS.put("storage.s3.accessKey", "对象存储 accessKey");
        SENSITIVE_KEYS.put("storage.s3.secretKey", "对象存储 secretKey");
        SENSITIVE_KEYS.put("notify.smtp.username", "SMTP 用户名");
        SENSITIVE_KEYS.put("notify.smtp.password", "SMTP 口令");
        SENSITIVE_KEYS.put("perf.sink.username", "样本汇用户名");
        SENSITIVE_KEYS.put("perf.sink.secret", "样本户口令");
    }

    private SensitiveConfigGuard() {
    }

    /** 受校验的敏感键集合（测试 / `describe` 用）。 */
    public static Set<String> sensitiveKeys() {
        return Set.copyOf(SENSITIVE_KEYS.keySet());
    }

    /**
     * 校验一批待写入的配置值。
     *
     * @param values   待写入的键 → 值
     * @param database 平台数据源（用来读当前全部登录名）；**允许为 null**（此时只判内置管理员名——
     *                 给不接库的单测用）
     * @return 不合规项的说明；空列表 = 通过
     */
    public static List<String> check(Map<String, String> values, Database database) {
        List<String> problems = new ArrayList<>();
        if (values == null || values.isEmpty()) {
            return problems;
        }
        Set<String> loginNames = database == null ? Set.of() : loginNames(database);
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            if (!SENSITIVE_KEYS.containsKey(key)) {
                continue;
            }
            String value = entry.getValue();
            // 空 = 清除该项（让环境变量 / 默认重新生效）——合法操作，不拦
            if (value == null || value.isBlank()) {
                continue;
            }
            String trimmed = value.trim();
            // 口令外置指针：明文不进库，没有「写错成登录名」的可能，放行
            if (trimmed.startsWith(ENV_PREFIX)) {
                continue;
            }
            String label = SENSITIVE_KEYS.get(key);
            if (BUILTIN_ADMIN.equalsIgnoreCase(trimmed)) {
                problems.add(key + "（" + label + "）填了平台内置管理员名「" + BUILTIN_ADMIN
                        + "」——这个键要填**外部系统**的凭据，不是本平台登录账号");
                continue;
            }
            if (loginNames.contains(trimmed.toLowerCase(Locale.ROOT))) {
                problems.add(key + "（" + label + "）填了本平台已有登录名「" + trimmed
                        + "」——这个键要填**外部系统**的凭据，不是本平台登录账号");
            }
        }
        return problems;
    }

    /** 当前全部登录名（小写，供比对）。 */
    private static Set<String> loginNames(Database database) {
        List<String> names = new ArrayList<>();
        for (String name : new com.bb_docs.hermitix.orbit.data.UserStore(database).usernames()) {
            if (name != null && !name.isBlank()) {
                names.add(name.trim().toLowerCase(Locale.ROOT));
            }
        }
        return Set.copyOf(names);
    }
}
