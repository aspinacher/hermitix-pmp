package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 运维中心（ops）的公共底座：**目标解析**（单台机器 / 一组机器）、**本机进程执行**、
 * **远程任务下发**（经执行机的 PULL 通道）、占位符替换与状态回填。
 *
 * <p>设备分两类执行路径（S-189：原 `kind` 两值已废除，改由**设备类型**推导）：</p>
 * <ul>
 *   <li><b>本机执行</b>——设备类型**自己声明**了 `local_exec`（即「这种接入方式在本机同步执行」，
 *       如「平台本机」）：直接起子进程（平台跑在容器里就在容器里执行）；</li>
 *   <li><b>远程执行</b>——其余（`SSH` / `AGENT` / `DOCKER` / `K8S`…）：经对应通道，
 *       跑 AGENT 的那台机器经 PULL 通道领取并执行。</li>
 * </ul>
 *
 * <p>「一组机器」= 标签匹配（{@code ops_node.tags} 逗号分隔）——单台与一组的
 * **执行路径完全一样**，只是循环若干台。新模型不再有组表 + 成员表。</p>
 */
final class OpsSupport {

    /** 回存日志的最大长度（字符）：一次命令的输出可能很大，库里只留尾部。 */
    private static final int MAX_OUTPUT = 8000;

    private OpsSupport() {
    }

    /** 一次命令执行的结果。 */
    record Exec(int exitCode, String output) {

        boolean ok() {
            return exitCode == 0;
        }
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return 0L;
        }
        String text = value.toString().trim();
        return text.matches("-?\\d+") ? Long.parseLong(text) : 0L;
    }

    static Integer asIntOrNull(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    static String text(Object value) {
        return value == null ? null : value.toString().trim();
    }

    static String nonEmpty(Object value, String fallback) {
        String text = text(value);
        return text == null || text.isEmpty() ? fallback : text;
    }

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    static String render(String template, Object params, Map<String, String> vars) {
        return render(template, params, vars, null);
    }

    /**
     * 渲染命令模板：先填步骤参数 {@code {param}}，再填运行时变量 {@code {{var}}}。
     *
     * 两级替换是有意的——参数来自本步声明（编辑时确定），变量来自上游步骤捕获的
     * 输出（运行时才有），后者可能恰好包含前者写不出的字符（如换行）。
     * 找不到的占位符**原样留下**，交给执行时报错，而不是静默替换成空串
     * （空串会让 "rm -rf {dir}/" 变成 "rm -rf /"）。
     *
     * <p><b>缺参兜底**（S-234 P1）：{@code declarations} 是动作的**参数声明**
     * （{@code [{name, required, defaultValue}]}）——调用方没给某个参数时，
     * 用它的 {@code defaultValue} 顶上。
     *
     * <p><b>为什么后端必须兜底</b>：此前 {@code defaultValue} **只有前端读**
     * （前端把它填进 {@code params} 再提交），后端渲染时**完全不看它** ⇒
     * <b>绕过前端直调 API 时，缺参不兜底</b>，{@code {jar}} 原样留在命令里
     * （内置动作的参数声明里明明写着 {@code defaultValue: disguiser.jar}）。
     * 那条模板现在靠 mock 前端每次都把 {@code jar} 传进来才不炸——**调用方一漏就炸**。
     *
     * <p><b>「没给」与「给了空串」要分清</b>（与前端 {@code ??} 的语义对齐）：
     * 空串是**故意留空**（如 kubectl 探测的 {@code {上下文}} 默认就是空），
     * 只有**没这个键**或**值为 null** 才回落 {@code defaultValue}。</p>
     */
    static String render(String template, Object params, Map<String, String> vars, String declarations) {
        if (template == null) {
            return null;
        }
        String out = template;
        // **先补缺省**：把「调用方没给、但声明里有 defaultValue」的参数补进一份 params 副本。
        // 不能直接改传入的 params（那是步骤数据，渲染不该改它）。
        Map<String, Object> effective = null;
        if (declarations != null && !declarations.isBlank()) {
            Map<String, Object> defaults = defaultValuesOf(declarations);
            if (!defaults.isEmpty()) {
                effective = new LinkedHashMap<>();
                if (params instanceof Map<?, ?> given) {
                    for (Map.Entry<?, ?> e : given.entrySet()) {
                        effective.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
                for (Map.Entry<String, Object> e : defaults.entrySet()) {
                    Object given = effective.get(e.getKey());
                    // **没这个键**或**值为 null** 才用缺省；空串算「故意留空」，不覆盖。
                    if (given == null && !effective.containsKey(e.getKey())) {
                        effective.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        Object source = effective != null ? effective : params;
        if (source instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) source).entrySet()) {
                if (e.getValue() == null) {
                    continue;
                }
                out = out.replace("{" + e.getKey() + "}", String.valueOf(e.getValue()));
            }
        }
        if (vars != null) {
            for (Map.Entry<String, String> e : vars.entrySet()) {
                out = out.replace("{{" + e.getKey() + "}}", e.getValue());
            }
        }
        return out;
    }

    /**
     * 从参数声明里取各参数的缺省值（{@code {name: defaultValue}}）。
     *
     * <p>声明是 JSON 数组 {@code [{name, required, defaultValue}]}——解析失败就当没有缺省
     * （**不猜、不抛**：参数声明是用户填的，坏了就当没缺省，渲染照原样走，
     * 缺参的位置仍原样留下——那是既有语义，错误在执行时才显形）。</p>
     */
    private static Map<String, Object> defaultValuesOf(String declarations) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        try {
            // **Jackson 3**：`readTree` 回的是 `Object`（不是旧版的 JsonNode），
            // 且树遍历 API 变了 ⇒ 直接 `readValue` 成 List<Map>，最省事也最稳。
            Object parsed = JSON_MAPPER.readValue(declarations, List.class);
            if (!(parsed instanceof List<?> rows)) {
                return defaults;
            }
            for (Object item : rows) {
                if (!(item instanceof Map<?, ?> row)) {
                    continue;
                }
                Object name = row.get("name");
                Object value = row.get("defaultValue");
                if (name == null || value == null) {
                    continue;
                }
                defaults.put(String.valueOf(name), String.valueOf(value));
            }
        } catch (Exception ignored) {
            // 参数声明坏了：没有缺省可用，缺参的位置原样留下（既有语义）
        }
        return defaults;
    }

    /**
     * 把任意值序列化成 JSON 文本入库（steps / params / expectation 等内联字段）。
     *
     * null 与空串原样返回 null（表示"没配"），而不是写个 "null" 进去——
     * 读出来再 parse 会对 "null" 报错。
     */
    static String json(Object value) {
        if (value == null) {
            return null;
        }
        String asText = value.toString();
        if (asText.isEmpty()) {
            return null;
        }
        // 判断「是不是已经是 JSON 文本」必须真解析，不能看首尾字符：
        // Java 的 List/Map.toString() 也是以 [ ] / { } 包围（[{seq=1, actionId=1}]），
        // 靠首尾字符猜会把它当成 JSON 原样存库，读取端再 parse 就失败——表现为
        // 「编排明明有步骤，跑起来说没有步骤」。
        if (value instanceof String && isJSON((String) value)) {
            return ((String) value).trim();
        }
        try {
            return JSON_MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            // 序列化失败不该让整条请求崩：退回原文本，读取端按解析失败处理
            return asText;
        }
    }

    /** 是否是一段能解析的 JSON 文本（对象或数组）。 */
    private static boolean isJSON(String text) {
        String trimmed = text.trim();
        if (!(trimmed.startsWith("[") || trimmed.startsWith("{"))) {
            return false;
        }
        try {
            return JSON_MAPPER.readTree(trimmed) != null;
        } catch (Exception e) {
            return false; // 不是合法 JSON：交给下面的 writeValueAsString 处理
        }
    }


    static String operator(ScriptContext ctx) {
        return ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
    }

    /** 截断日志（保留尾部——报错信息通常在最后）。 */
    static String clip(String output) {
        if (output == null) {
            return null;
        }
        return output.length() <= MAX_OUTPUT ? output : "...（已截断）\n" + output.substring(output.length() - MAX_OUTPUT);
    }

    // ───────────────────── 目标解析 ─────────────────────

    /**
     * 解析目标机器清单：给 {@code nodeId} 是**单台**；给 {@code tags} 是**匹配该标签的全部机器**。
     *
     * 新模型不再有「机器组」表——组就是标签匹配（{@code ops_node.tags} 逗号分隔）。
     * 两个都给时以单台为准；都不给返回空表（调用方据此报错）。
     */
    static List<Map<String, Object>> resolveTargets(ScriptContext ctx, Object nodeId, Object tags) {
        // S-309 R5-3：目标解析切 Machine 资源（ops_resource kind=Machine）——旧 ops_node 表退役。
        // spec 携带 address/deviceType/deviceParams/localExec/tags；status JSON 的 phase 即在线态。
        List<Map<String, Object>> machines = new ArrayList<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("ops.resource.byKind"), List.of("Machine"))) {
            machines.add(flattenMachineResource(row));
        }
        long single = asLong(nodeId);
        if (single > 0) {
            for (Map<String, Object> item : machines) {
                if (asLong(item.get("id")) == single) {
                    return List.of(item);
                }
            }
            return List.of();
        }
        String tag = tags == null ? null : tags.toString().trim();
        if (tag != null && !tag.isEmpty()) {
            List<Map<String, Object>> matched = new ArrayList<>();
            for (Map<String, Object> item : machines) {
                String its = item.get("tags") == null ? "" : String.valueOf(item.get("tags"));
                for (String one : its.split(",")) {
                    if (one.trim().equals(tag)) {
                        matched.add(item);
                        break;
                    }
                }
            }
            return matched;
        }
        return List.of();
    }

    /** Machine 资源行 → 执行链目标视图：spec 字段拍平到顶层（id/name/address/localExec/tags/status）。 */
    static Map<String, Object> flattenMachineResource(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("name", row.get("name"));
        Map<String, Object> spec = parseResourceJson(row.get("spec"));
        for (String key : new String[]{"address", "deviceType", "deviceParams", "localExec", "tags",
                "description", "concurrency", "status", "lastSeen"}) {
            if (spec.get(key) != null) {
                out.put(key, spec.get(key));
            }
        }
        out.put("status", row.get("status"));
        return out;
    }

    /**
     * 目标是不是「平台本机」（同步执行）。
     *
     * <p><b>判据＝设备类型自己声明的 {@code local_exec}</b>（S-227）——
     * 此前是**代码里写死的白名单**（{@code LOCAL_ACCESSES = {"LOCAL"}}），
     * 后果：用户自定义一种接入方式后，平台**不认**（要么全判远程、要么得改代码重新发版）。
     * 「哪种接入方式在本机同步执行」是**类型的属性**，该由类型自己声明。</p>
     *
     * <p>{@code local_exec} 由 {@code node.list} 联表带出来（见 ops.sql），这里只做查表，
     * **不另查库**（否则每步一次查询）。</p>
     *
     * <p><b>判不出（列为空 / 未声明）时默认按远程</b>：宁可多走一次 PULL，
     * 也不在平台容器里误起子进程。</p>
     */
    static boolean isLocal(Map<String, Object> host) {
        Object flag = host.get("localExec");
        if (flag == null) {
            return false;
        }
        if (flag instanceof Boolean bool) {
            return bool;
        }
        if (flag instanceof Number number) {
            return number.intValue() != 0;
        }
        String value = String.valueOf(flag).trim();
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    /** 目标展示名（「平台本机」或「执行机名（地址）」）。 */
    static String targetName(Map<String, Object> host) {
        String name = String.valueOf(host.get("name"));
        String address = host.get("address") == null ? null : String.valueOf(host.get("address"));
        return address == null || address.isEmpty() ? name : name + "（" + address + "）";
    }

    // ───────────────────── 本机执行 ─────────────────────

    /**
     * **平台本机**执行一条命令并等它结束（同步），返回退出码与合并后的输出。
     *
     * <p>POSIX 下用 {@code sh -c}、Windows 下用 {@code cmd /c}——命令按 shell 语义解析，
     * 写重定向 / 管道 / 变量展开都按各自平台的习惯。超时则强杀进程并返回退出码 -1。</p>
     */
    static Exec runLocal(String command, String workDir, int timeoutSec) {
        if (command == null || command.isBlank()) {
            return new Exec(-1, "命令为空");
        }
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd", "/c", command)
                : new ProcessBuilder("sh", "-c", command);
        File dir = directory(workDir);
        if (dir != null) {
            builder.directory(dir);
        }
        return await(builder, timeoutSec);
    }

    /**
     * 规范化解释器名：去空白、大写。
     *
     * <p><b>不再校验「是不是内置那几种」</b>（S-227）：解释器清单**数据化**
     * （表 {@code ops_interpreter}），用户可以自己加（如 {@code RUBY}、{@code NODE}）。
     * 这里是**纯归一化**，认不认识由执行链查表时判断。</p>
     */
    static String interpreter(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * 取解释器的**命令模板**（`{file}` 是脚本文件路径占位符）。
     *
     * <p><b>查不到 ⇒ 返回 null</b>（不是回落某个内置类型）——解释器清单是数据，
     * 表里没有就是「没配」，执行链据此回**明确错误**（「解释器 X 未配置」）
     * 而不是偷偷换个类型跑（跑出来的结果与用户预期不符，最难查）。</p>
     *
     * @param ctx   当前请求上下文
     * @param code  解释器标识（已归一化为大写）
     * @return 命令模板；没配返回 null
     */
    static String interpreterCommand(ScriptContext ctx, String code) {
        if (code == null || code.isEmpty()) {
            return null;
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("interpreter.byCode"), List.of(code));
        if (row == null) {
            return null;
        }
        return OpsSupport.text(row.get("command"));
    }

    /** 取解释器的**脚本文件扩展名**（表里没配 ⇒ .txt）。 */
    static String interpreterExtension(ScriptContext ctx, String code) {
        if (code == null || code.isEmpty()) {
            return ".txt";
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("interpreter.byCode"), List.of(code));
        if (row == null) {
            return ".txt";
        }
        String extension = OpsSupport.text(row.get("extension"));
        if (extension == null || extension.isEmpty()) {
            return ".txt";
        }
        return extension.startsWith(".") ? extension : "." + extension;
    }

    /**
     * 按**脚本类型**在本机执行（需求：编排支持 bash / groovy 等更复杂的操作）。
     *
     * <p>SHELL 沿用 {@link #runLocal}（`sh -c` / `cmd /c`，单行命令语义）；其余类型把脚本落到临时文件、
     * 用对应解释器执行（`bash <file>` / `python3 <file>` / `groovy <file>` / `pwsh -File <file>`）——
     * **解释器需在目标机 PATH 上**（与 kubectl / docker CLI 同哲学：命令式，不引 SDK，无需给平台塞 Groovy 运行时）。</p>
     *
     * @param interpreter SHELL / BASH / PYTHON / GROOVY / POWERSHELL
     * @param script      脚本正文（多行）
     */
    static Exec runLocalScript(ScriptContext ctx, String interpreter, String script, String workDir,
                               int timeoutSec) {
        String kind = interpreter(interpreter);
        if (kind.isEmpty()) {
            kind = "SHELL";
        }
        if ("SHELL".equals(kind)) {
            return runLocal(script, workDir, timeoutSec);
        }
        if (script == null || script.isBlank()) {
            return new Exec(-1, "脚本为空");
        }
        // 命令模板**从表里取**（数据化）：没配 ⇒ 明确报错，不偷偷换个类型跑
        String template = interpreterCommand(ctx, kind);
        if (template == null || template.isEmpty()) {
            return new Exec(-1, "解释器 " + kind + " 未配置（到「运维中心 › 解释器」里补上命令模板）");
        }
        File dir = directory(workDir);
        java.nio.file.Path file = null;
        try {
            // 有工作目录就落那儿，否则落系统临时目录（不用 `createTempFile(null, …)`：该重载在本 JDK 会 NPE）
            String extension = interpreterExtension(ctx, kind);
            file = dir == null
                    ? java.nio.file.Files.createTempFile("ops-script-", extension)
                    : java.nio.file.Files.createTempFile(dir.toPath(), "ops-script-", extension);
            java.nio.file.Files.writeString(file, script, StandardCharsets.UTF_8);
            ProcessBuilder builder = scriptCommand(template, file);
            if (builder == null) {
                return new Exec(-1, "命令模板无法解析：" + template);
            }
            if (dir != null) {
                builder.directory(dir);
            }
            return await(builder, timeoutSec);
        } catch (Exception error) {
            return new Exec(-1, "执行失败：" + error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : "：" + error.getMessage()));
        } finally {
            if (file != null) {
                try {
                    java.nio.file.Files.deleteIfExists(file);
                } catch (Exception ignored) {
                    // 临时文件删不掉不影响结果
                }
            }
        }
    }

    /**
     * 解析命令模板里的**平台变量占位符**。
     *
     * <p>为什么需要：解释器命令模板是**数据**（表 {@code ops_interpreter}），
     * 但有些命令**因平台而异**（Windows 上是 {@code python}，其他平台是 {@code python3}）。
     * 若把两种都写进数据，要么拆成两条模板（用户看到重复项），要么在数据里写死一种
     * （另一平台跑不了）。⇒ 模板里用 {@code {python}} 这类占位符，由平台在执行前解析。</p>
     *
     * <p>**未知占位符原样留着**——让进程自己报错，比我们偷偷替换成空串好查。</p>
     */
    private static String resolveTemplateVars(String template) {
        String resolved = template;
        if (resolved.contains("{python}")) {
            resolved = resolved.replace("{python}", isWindows() ? "python" : "python3");
        }
        if (resolved.contains("{powershell}")) {
            resolved = resolved.replace("{powershell}", isWindows() ? "powershell" : "pwsh");
        }
        return resolved;
    }

    /**
     * 命令模板 → 进程命令。
     *
     * <p>模板形如 {@code python3 {file}} · {@code pwsh -NoProfile -File {file}}：
     * 按**空白**切成进程参数，{@code {file}} 换成脚本文件路径。</p>
     *
     * <p><b>为什么按空白切</b>：模板是**给管理员配的一行命令**，不是 shell 表达式——
     * 走 shell 会有引号 / 转义 / 注入一整套问题；直接切成 argv 更安全也更可预测。
     * 需要复杂参数时，管理员可以在模板里写带引号的整段（此时会原样作为一个参数）。</p>
     */
    private static ProcessBuilder scriptCommand(String template, java.nio.file.Path file) {
        if (template == null || template.isBlank()) {
            return null;
        }
        String resolved = resolveTemplateVars(template).replace("{file}", file.toString());
        List<String> args = new ArrayList<>();
        for (String part : resolved.trim().split("\\s+")) {
            if (!part.isEmpty()) {
                args.add(part);
            }
        }
        if (args.isEmpty()) {
            return null;
        }
        return new ProcessBuilder(args);
    }

    /** 起进程、边读边合并输出、按超时强杀——runLocal 与 runLocalScript 共用。 */
    private static Exec await(ProcessBuilder builder, int timeoutSec) {
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            // 输出**边跑边读**：命令的输出量不可预知，等 waitFor 之后再读会在管道缓冲区写满时死锁
            StringBuilder captured = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (java.io.InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        captured.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                    }
                } catch (Exception ignored) {
                    // 进程被杀时读线程收尾即可
                }
            }, "ops-read");
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(Math.max(1, timeoutSec), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
            }
            reader.join(2000);
            if (!finished) {
                return new Exec(-1, clip("命令超时（>" + timeoutSec + "s）\n" + captured));
            }
            return new Exec(process.exitValue(), clip(captured.toString()));
        } catch (Exception error) {
            return new Exec(-1, "启动失败：" + error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : "：" + error.getMessage()));
        }
    }

    /**
     * **平台本机**把一条命令**放到后台跑**（部署服务用）：POSIX 下
     * {@code ( cmd ) > 日志 2>&1 & echo $!} 拿到子进程号立刻返回；Windows 下无法这样分离进程，
     * 退化为同步执行（用 {@code start /b} 拿不到 PID），把退出码当结果、不记 pid。
     */
    static Exec startLocal(String command, String workDir, int timeoutSec, String logName) {
        if (!isWindows()) {
            File dir = directory(workDir);
            String logPath = (dir == null ? new File(".") : dir).getAbsolutePath()
                    + File.separator + (logName == null ? "ops-deploy.log" : logName);
            String shell = "( " + command + " ) > " + quote(logPath) + " 2>&1 & echo $!";
            return runLocal(shell, workDir, Math.min(timeoutSec, 30));
        }
        return runLocal(command, workDir, timeoutSec);
    }

    /** 从 {@link #startLocal} 的输出里取后台进程号（最后一行数字）；取不到返回 0。 */
    static long pidOf(Exec exec) {
        if (exec == null || exec.output() == null) {
            return 0L;
        }
        String[] lines = exec.output().trim().split("\\R");
        for (int index = lines.length - 1; index >= 0; index--) {
            String line = lines[index].trim();
            if (line.matches("\\d+")) {
                return Long.parseLong(line);
            }
        }
        return 0L;
    }

    private static File directory(String workDir) {
        if (workDir == null || workDir.isBlank()) {
            return null;
        }
        File dir = new File(workDir);
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir.isDirectory() ? dir : null;
    }

    private static String quote(String path) {
        return isWindows() ? "\"" + path + "\"" : "'" + path.replace("'", "'\\''") + "'";
    }

    // ───────────────────── 远程任务 ─────────────────────

    /**
     * 目标机器对应的执行机节点 id。新模型里 {@code ops_node} 自己就是节点
     * （每台远程设备都有一个真实 agent 在跑），故直接取它的 id；
     * 本机（access 为本地型）不走通道，返回 0。
     */
    static long nodeIdOf(Map<String, Object> node) {
        return isLocal(node) ? 0L : asLong(node.get("id"));
    }

    /** 本机执行也走 agent 通道时禁用——本机型设备必须同步跑完即出结果。 */
    static boolean dispatchable(Map<String, Object> node) {
        return !isLocal(node) && nodeIdOf(node) > 0;
    }

    // ───────────────────── 占位符 ─────────────────────

    /**
     * 展开命令里的占位符：`{workDir}` / `{port}` / `{name}` / `{artifact}` / `{config}`。
     * 未提供的占位符原样保留（便于排查是哪个没给）。
     */
    static String expand(String template, Map<String, String> vars) {
        if (template == null) {
            return null;
        }
        String result = template;
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            if (entry.getValue() != null) {
                result = result.replace("{" + entry.getKey() + "}", entry.getValue());
            }
        }
        return result;
    }

    /** 常用变量表（按需取用）。 */
    static Map<String, String> vars(String workDir, Object port, String name, String artifact, String config) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("workDir", workDir == null ? "." : workDir);
        vars.put("port", port == null ? "" : String.valueOf(port));
        vars.put("name", name);
        vars.put("artifact", artifact);
        vars.put("config", config);
        return vars;
    }

    /** 把配置文本写成文件内容（部署时落在工作目录下）。 */
    static String configFileName() {
        return "ops-config.env";
    }

    /** 把一段文本包成 shell 单引号字面量（内容里的单引号按 POSIX 规矩转义）。 */
    static String shellQuote(String value) {
        return "'" + (value == null ? "" : value).replace("'", "'\\''") + "'";
    }

    /**
     * 给远程命令**前置一步「把配置写进工作目录」**——执行机上没有平台侧的写文件能力，
     * 只能把配置随命令一起下发（`printf '%s' '…' > ops-config.env`）。配置为空则原样返回。
     */
    static String withConfig(String command, String config) {
        if (config == null || config.isBlank()) {
            return command;
        }
        return "printf '%s' " + shellQuote(config) + " > " + configFileName() + "\n" + command;
    }

    /** 本机执行时先把配置落到工作目录（写失败不挡部署，只记在输出里）。 */
    static String writeConfigFile(String workDir, String config) {
        if (config == null || config.isBlank()) {
            return "";
        }
        try {
            File dir = directory(workDir);
            File target = new File(dir == null ? new File(".") : dir, configFileName());
            java.nio.file.Files.writeString(target.toPath(), config, StandardCharsets.UTF_8);
            return "";
        } catch (Exception error) {
            return "写配置文件失败（忽略）：" + error.getMessage() + "\n";
        }
    }

    // ── ActionTemplate 资源拆装（S-309 R3-2）：动作存储切 ops_resource 后的共享读写面 ──

    private static final ObjectMapper RESOURCE_JSON = new ObjectMapper();

    /** JSON 文本/二进制/Map → 可变 Map（H2 json 列读回 byte[]、MySQL 读回字符串，都认；损坏按空对象兜底）。 */
    @SuppressWarnings("unchecked")
    static LinkedHashMap<String, Object> parseResourceJson(Object json) {
        if (json instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        if (json instanceof byte[] bytes) {
            return parseResourceJson(new String(bytes, StandardCharsets.UTF_8));
        }
        if (json == null) {
            return new LinkedHashMap<>();
        }
        try {
            return new LinkedHashMap<>(RESOURCE_JSON.readValue(json.toString(), Map.class));
        } catch (Exception e) {
            e.printStackTrace();
            return new LinkedHashMap<>();
        }
    }

    /** Map → JSON 文本（失败按空对象兜底）。 */
    static String writeResourceJson(Map<String, Object> value) {
        try {
            return RESOURCE_JSON.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * ActionTemplate 资源行 → 旧 API 响应形状（逐字段还原，前端零改动）：
     * id·code·name·kind·category·description·example·command·stopCommand·params·defaultPort·
     * config·interpreter·artifactId·builtin·effect。OpsActionHandler 与编排执行链共用。
     */
    static Map<String, Object> flattenAction(Map<String, Object> row) {
        Map<String, Object> labels = parseResourceJson(row.get("labels"));
        Map<String, Object> spec = parseResourceJson(row.get("spec"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("code", spec.get("code"));
        out.put("name", row.get("name"));
        out.put("kind", spec.get("kind"));
        out.put("category", labels.get("category"));
        out.put("description", spec.get("description"));
        out.put("example", spec.get("example"));
        out.put("command", spec.get("command"));
        out.put("stopCommand", spec.get("stopCommand"));
        out.put("params", spec.get("params"));
        out.put("defaultPort", spec.get("defaultPort"));
        out.put("config", spec.get("config"));
        out.put("interpreter", spec.get("interpreter"));
        out.put("artifactId", spec.get("artifactId"));
        out.put("builtin", labels.get("builtin"));
        out.put("effect", spec.get("effect"));
        return out;
    }

    // ── Pipeline / Run 资源拆装（S-309 R3-3）：编排与运行存储切 ops_resource 后的共享读写面 ──

    /**
     * Pipeline 资源行 → 旧 API 响应形状：id·name·description·steps·inputs·createTime。
     * steps/inputs 在 spec 内（JSON 串原样透传，与旧 ops_pipeline 列语义一致）。
     */
    static Map<String, Object> flattenPipeline(Map<String, Object> row) {
        Map<String, Object> spec = parseResourceJson(row.get("spec"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("name", row.get("name"));
        out.put("description", spec.get("description"));
        out.put("steps", spec.get("steps"));
        out.put("inputs", spec.get("inputs"));
        out.put("createTime", row.get("createTime") != null ? row.get("createTime") : row.get("create_time"));
        return out;
    }

    /**
     * Run 资源行 → 旧 API 响应形状：id·pipelineId·pipelineName·status·results·passed·failed·
     * triggerBy·startTime·endTime。results 内联 JSON 串原样透传（与旧 ops_run 列语义一致）。
     */
    static Map<String, Object> flattenRun(Map<String, Object> row) {
        Map<String, Object> labels = parseResourceJson(row.get("labels"));
        Map<String, Object> spec = parseResourceJson(row.get("spec"));
        Map<String, Object> status = parseResourceJson(row.get("status"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("pipelineId", spec.get("pipelineId"));
        out.put("pipelineName", spec.containsKey("pipelineName") && spec.get("pipelineName") != null
                ? spec.get("pipelineName") : labels.get("pipeline"));
        out.put("status", status.get("phase"));
        out.put("results", status.get("results"));
        out.put("passed", status.get("passed"));
        out.put("failed", status.get("failed"));
        out.put("triggerBy", status.get("triggerBy"));
        out.put("startTime", status.get("startTime"));
        out.put("endTime", status.get("endTime"));
        return out;
    }
}
