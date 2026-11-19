package com.bb_docs.hermitix.load.agent;

import java.nio.file.Path;
import java.util.Map;

import com.bb_docs.hermitix.load.api.Result;
import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.json.Json;

/**
 * 插件协议接线的两个辅助：找插件目录、把插件响应解析成 engine 的 Result。
 *
 * <p>独立成文件而不是塞进 Runner：Runner 已经很长，而这两件事
 * （路径发现 + 扁平 JSON 读取）都不依赖引擎状态，单独可测。
 *
 * <p>P2 起 JSON 解析统一走 {@link Json}（Jackson 3，统一规范 §2），
 * 旧手写字符扫描器（indexOf+逐字符定位）下线。兼容口径保持：
 * Go 的 proto.Result 没有 json tag、字段大写开头（ErrKind/StatusCode/
 * Step/Body/Err），键按「原样 + 首字母大写」双试；响应不是合法 JSON
 * 时按「所有字段缺失」软失败（不抛异常）——与旧扫描器"找不到键"
 * 的对外行为一致。
 */
public final class DriverJson {

    private DriverJson() {
    }

    /**
     * 插件目录：{@code <仓库根>/plugins}。
     *
     * <p>与 Go 的 {@code proto.PluginDirName} 同一个位置——Go 的
     * {@code tools/lib/buildprotocols} 就编到那里。共用一份目录，
     * 两版用的是同一批 DLL（这正是 C ABI 选型的收益）。
     */
    public static Path pluginsDir() {
        Path fromRepo = repoRoot();
        if (fromRepo != null) {
            // <仓库根>/bin/plugins —— Go 侧的实际位置(bin/ 是 exe 所在,
            // 插件按"相对可执行文件"找;tools/lib/buildprotocols 就编到这里)。
            // 我第一版找的是 <仓库根>/plugins,一个不存在的路径——
            // 症状是"插件装上却没生效",而报错只说空列表。
            Path binPlugins = fromRepo.resolve("bin").resolve("plugins");
            if (java.nio.file.Files.isDirectory(binPlugins)) {
                return binPlugins;
            }
            Path rootPlugins = fromRepo.resolve("plugins");
            if (java.nio.file.Files.isDirectory(rootPlugins)) {
                return rootPlugins;
            }
        }
        // 兜底:类路径同级的 plugins/(与 Go 的相对可执行文件规则一致)
        try {
            Path exe = Path.of(DriverJson.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path near = exe.getParent() == null ? null : exe.getParent().resolve("plugins");
            if (near != null && java.nio.file.Files.isDirectory(near)) {
                return near;
            }
        } catch (Exception ignored) {
        }
        // 都没有:返回一个不存在的路径,注册表会返回空(不是错误——
        // 用户可能一个插件都没装)。
        return fromRepo == null ? Path.of("bin").resolve("plugins")
                : fromRepo.resolve("bin").resolve("plugins");
    }

    /** 向上找到 go.mod 即仓库根。 */
    private static Path repoRoot() {
        try {
            Path dir = Path.of("").toAbsolutePath();
            while (dir != null) {
                if (java.nio.file.Files.isRegularFile(dir.resolve("go.mod"))) {
                    return dir;
                }
                dir = dir.getParent();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 把插件返回的 JSON 响应解析成 engine 的 Result。
     *
     * <p>字段与 Go 的 {@code proto.Result} 逐字对应：step / statusCode /
     * body / err / errKind。
     *
     * <p><b>耗时（duration）</b>：插件响应 JSON 可带 {@code durationMs}
     * 字段（插件自己测的请求耗时）；没带时用宿主侧实测的 elapsed 兜底。
     * 早先这里固定 Duration.ZERO——插件路径的 netMs 样本因此全为 0，
     * 报表里"发送段耗时"恒 0，看起来像插件测不出耗时（真实缺陷）。
     */
    /** 旧入口（无宿主实测耗时）：duration 取插件自报值，没有则 0。 */
    public static Result parse(String json, String fallbackStep) {
        return parse(json, fallbackStep, null);
    }

    public static Result parse(String json, String fallbackStep, java.time.Duration elapsedFallback) {
        if (json == null || json.isBlank()) {
            return Result.failed(fallbackStep,
                    new IllegalStateException("插件返回空响应"),
                    ErrKind.TRANSPORT_ERROR);
        }
        Map<String, Object> m = tryParse(json);
        String step = strIn(m, "step");
        if (step == null || step.isEmpty()) {
            step = fallbackStep;
        }
        int status = intIn(m, "statusCode");
        String body = strIn(m, "body");
        String errKind = strIn(m, "errKind");
        String err = strIn(m, "err");
        boolean hasErr = err != null && !err.isEmpty();
        return new Result(
                step, status, body == null ? "" : body, Map.of(),
                hasErr ? new IllegalStateException(err) : null,
                errKind == null || errKind.isEmpty()
                        ? (hasErr ? ErrKind.TRANSPORT_ERROR : ErrKind.OK)
                        : errKind,
                durationOf(m, elapsedFallback));
    }

    /**
     * 耗时：优先取插件自报的 durationMs，没有就用宿主实测兜底。
     *
     * <p>兜底不是"凑数"——插件没带耗时字段时，宿主至少知道这次调用
     * 花了多久；恒 0 才是把"没测"谎报成"瞬时完成"。
     */
    private static java.time.Duration durationOf(Map<String, Object> m, java.time.Duration fallback) {
        int ms = intIn(m, "durationMs");
        if (ms > 0) {
            return java.time.Duration.ofMillis(ms);
        }
        return fallback == null ? java.time.Duration.ZERO : fallback;
    }

    /** 解析失败（含格式非法）一律按空对象处理——与旧扫描器"找不到键"同语义。 */
    private static Map<String, Object> tryParse(String json) {
        try {
            return Json.parseObject(json);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    /**
     * 在扁平 JSON 里读一个字符串字段（公开测试入口）。
     * 大小写双试：Go 的 proto.Result 字段大写开头（无 json tag）。
     */
    public static String str(String json, String key) {
        return strIn(tryParse(json), key);
    }

    /** 在扁平 JSON 里读一个整数字段（公开测试入口）。 */
    public static int intField(String json, String key) {
        return intIn(tryParse(json), key);
    }

    private static String strIn(Map<String, Object> m, String key) {
        for (String k : new String[]{key, cap(key)}) {
            Object v = m.get(k);
            if (v instanceof String s) {
                return s;
            }
        }
        return null;
    }

    private static int intIn(Map<String, Object> m, String key) {
        for (String k : new String[]{key, cap(key)}) {
            Object v = m.get(k);
            if (v instanceof Number n) {
                return n.intValue();
            }
        }
        return 0;
    }

    /** 首字母大写。 */
    private static String cap(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
