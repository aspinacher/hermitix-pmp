package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.artifact.ArtifactAvailability;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * **动作库**：可复用的命令模板——S-309 R3-2 起存储为 **ActionTemplate 资源**（ops_resource 单表）。
 *
 * <p>把「组件 / 工具 / 检查项」合并成一个 action——它们本是同一种东西
 * （定义一段要执行的命令 + 参数 + 结果校验）。一个动作按 {@code kind} 区分用途：</p>
 * <ul>
 *   <li>{@code COMMAND} —— 裸命令；</li>
 *   <li>{@code DEPLOY} —— 部署（带 {@code stopCommand} 与 {@code defaultPort}）；</li>
 *   <li>{@code CHECK} —— 环境检查（跑完由人看输出判断）。</li>
 * </ul>
 *
 * <p><b>存储映射</b>：name=动作名；labels{category,builtin}；spec{code,kind,description,example,
 * command,stopCommand,interpreter,artifactId,effect,params,defaultPort,config}；status{phase:Active}。
 * **SQL 层零方言 JSON 函数**——spec/labels 原文列直查，拆装在本类用 Jackson 完成；
 * 对外 API 的响应形状与旧 ops_action 时代逐字段一致（前端零改动）。</p>
 */
public class OpsActionHandler implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        Long id = ctx.request.pathVar("id") == null ? null : ctx.pathId();
        switch (method) {
            case "GET":
                return id == null ? list(ctx) : detail(ctx, id);
            case "POST":
                return save(ctx, null);
            case "PUT":
                return id == null ? ctx.error(1001, "缺少 action id") : save(ctx, id);
            case "DELETE":
                return id == null ? ctx.error(1001, "缺少 action id") : delete(ctx, id);
            default:
                return ctx.error(405, "方法不支持");
        }
    }

    private Object list(ScriptContext ctx) {
        seedBuiltinActions(ctx);
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("action.list"));
        List<Map<String, Object>> actions = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            actions.add(flatten(row));
        }
        return ctx.ok(actions);
    }

    /**
     * 内置动作种子（S-92b；S-94 扩容器形态）：挡板**部署 / 停止 / 下发** + **容器形态部署 / 停止**。
     *
     * <p>**按名幂等**：缺哪条补哪条。稳定键（S-234 P2）`<runtime>.<动作>`——mock 侧按它引用。
     * 模板里的 `{参数}` 由编排步骤的 params 渲染（{@code OpsSupport.render}）。
     * 拉包用 **`$PLATFORM_URL`**（agent 自己连平台的地址）。</p>
     */
    private static void seedBuiltinActions(ScriptContext ctx) {
        String now = ctx.now();
        String deploy = "mkdir -p {workDir}/{scriptDir} && "
                + "curl -sf \"$PLATFORM_URL/api/v1/public/artifacts/{token}\" -o {workDir}/{jar} && "
                + "ps -eo pid,args | grep '{jar}.*{port}' | grep -v grep | awk '{print $1}' | xargs -r kill && sleep 1; "
                + "cd {workDir} && nohup java -jar {jar} --mode={mode} --port {port} "
                + "> {logFile} 2>&1 &";
        String stop = "ps -eo pid,args | grep '{jar}.*{port}' | grep -v grep "
                + "| awk '{print $1}' | xargs -r kill";
        String dispatch = "echo {zipBase64} | base64 -d > {workDir}/.dispatch.zip && "
                + "mkdir -p {workDir}/{scriptDir} && "
                + "python3 -c \"import zipfile; zipfile.ZipFile('{workDir}/.dispatch.zip').extractall('{workDir}/{scriptDir}')\" && "
                + "rm -f {workDir}/.dispatch.zip";
        String deployContainer = "mkdir -p {workDir}/{scriptDir} && "
                + "curl -sf \"$PLATFORM_URL/api/v1/public/artifacts/{token}\" -o {workDir}/{jar} && "
                + "docker rm -f {containerName}-{port} >/dev/null 2>&1 || true; "
                + "docker run -d --name {containerName}-{port} -p {port}:{containerPort} "
                + "-v {workDir}/{scriptDir}:/app/{scriptDir} "
                + "-v {workDir}/{jar}:/app/{jar} {image} "
                + "java -jar /app/{jar} --mode={mode} --port {containerPort}";
        String stopContainer = "docker rm -f {containerName}-{port}";

        Map<String, Object> runtime = runtimeDefaults(ctx, "disguiser");
        String mode = str(runtime.get("mode"), "httpServer");
        String scriptDir = str(runtime.get("scriptDir"), "scripts/httpServer");
        String logFile = str(runtime.get("logFile"), "disguise.out");
        String containerName = str(runtime.get("containerName"), "mock");
        String containerPort = str(runtime.get("containerPort"), "11000");
        String image = str(runtime.get("image"), "hermitix-orbit-agent");
        String deployParams = "[{\"name\":\"workDir\",\"required\":true},"
                + "{\"name\":\"port\",\"required\":true},{\"name\":\"token\",\"required\":true},"
                + "{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"},"
                + "{\"name\":\"mode\",\"required\":false,\"defaultValue\":\"" + mode + "\"},"
                + "{\"name\":\"scriptDir\",\"required\":false,\"defaultValue\":\"" + scriptDir + "\"},"
                + "{\"name\":\"logFile\",\"required\":false,\"defaultValue\":\"" + logFile + "\"}]";
        String stopParams = "[{\"name\":\"port\",\"required\":true},"
                + "{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"}]";
        String dispatchParams = "[{\"name\":\"workDir\",\"required\":true},{\"name\":\"zipBase64\",\"required\":true},"
                + "{\"name\":\"scriptDir\",\"required\":false,\"defaultValue\":\"" + scriptDir + "\"}]";
        String deployContainerParams = "[{\"name\":\"workDir\",\"required\":true},"
                + "{\"name\":\"port\",\"required\":true},{\"name\":\"token\",\"required\":true},"
                + "{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"},"
                + "{\"name\":\"image\",\"required\":false,\"defaultValue\":\"" + image + "\"},"
                + "{\"name\":\"mode\",\"required\":false,\"defaultValue\":\"" + mode + "\"},"
                + "{\"name\":\"scriptDir\",\"required\":false,\"defaultValue\":\"" + scriptDir + "\"},"
                + "{\"name\":\"logFile\",\"required\":false,\"defaultValue\":\"" + logFile + "\"},"
                + "{\"name\":\"containerName\",\"required\":false,\"defaultValue\":\"" + containerName + "\"},"
                + "{\"name\":\"containerPort\",\"required\":false,\"defaultValue\":\"" + containerPort + "\"}]";

        seedIfAbsent(ctx, now, "DEPLOY", "disguiser.deploy", "挡板部署",
                "部署挡板运行时到目标机（拉包→停旧→起新，进程式；运行时包由实例选）",
                deploy, deploy, "START", deployParams,
                "在编排的步骤里选这条动作，按参数声明填值：workDir=/opt/disguiser、port=8080、"
                        + "token 由制品参数自动带出。执行成功即目标机起了一个挡板进程。");
        seedIfAbsent(ctx, now, "DEPLOY", "disguiser.stop", "挡板停止",
                "停掉目标机上的挡板实例（按端口找进程）", stop, stop, "STOP", stopParams,
                "部署动作的逆操作：填同一个 port 即可。按端口找进程再 kill，不影响目标机上别的服务。");
        seedIfAbsent(ctx, now, "DEPLOY", "disguiser.dispatch", "挡板下发",
                "把交易组 zip 落盘到实例 scripts/httpServer/（运行时 5s 热加载）",
                dispatch, dispatch, "NONE", dispatchParams,
                "交易组打包成 zip 后 base64 内联进 {zipBase64} 参数下发；运行时 5 秒热加载，"
                        + "不需要重启挡板进程。");
        seedIfAbsent(ctx, now, "DEPLOY", "disguiser.deploy.container", "挡板部署(容器)",
                "容器形态部署挡板运行时（docker run；挂载 scripts/httpServer 供热加载；运行时包由实例选）",
                deployContainer, deployContainer, "START", deployContainerParams,
                "目标机有 docker 时用这条：同名旧容器先删再起，脚本目录与 jar 都以卷挂进去。");
        seedIfAbsent(ctx, now, "DEPLOY", "disguiser.stop.container", "挡板停止(容器)",
                "停掉目标机上的挡板容器（docker rm -f mock-{port}）", stopContainer, stopContainer, "STOP", stopParams,
                "容器形态的停止：按容器名 {containerName}-{port} 直接 docker rm -f，不留悬空容器。");
        seedChecks(ctx, now);
        seedEngineActions(ctx, now);
        migrateBuiltinMockActions(ctx, now);
    }

    /**
     * 内置**环境检查**动作（S-189 集群接入）：证明一台「容器集群 / 容器宿主」真的可用。
     * 命令只读，不改目标机状态；探测不通过编排会记 FAILED，由人看输出判断。
     */
    private static void seedChecks(ScriptContext ctx, String now) {
        String dockerProbe = "docker version --format '{{.Server.Version}}' && "
                + "docker info --format '{{.Containers}} containers'";
        seedIfAbsent(ctx, now, "CHECK", "probe.docker", "探测容器端点(docker)",
                "容器宿主 / 容器集群（docker 接入）：确认 docker 端点可达、能列容器",
                dockerProbe, null, "NONE", "[]",
                "集群接入的设备类型选 docker 时挂这条探测：编排跑到这一步通不过，说明 docker 端点没就绪。");
        seedIfAbsent(ctx, now, "CHECK", "probe.kubectl", "探测容器集群(kubectl)",
                "容器集群（K8s 接入）：确认 kubectl 可连上集群、能列节点",
                "kubectl version --output=json 2>/dev/null | head -20 && "
                + "kubectl --context='{上下文}' get nodes --no-headers",
                null, "NONE", "[{\"name\":\"上下文\",\"required\":false,\"defaultValue\":\"\"}]",
                "K8s 集群接入挂这条探测：{上下文} 留空用 kubeconfig 默认上下文，节点列不出来即集群不可达。");
    }

    /**
     * 读某个运行时实现的**参数默认值**（S-234 P3）。跨插件只读 mock.runtime；
     * 取不到 ⇒ 回空表，由调用方用兜底值顶上——不抛。
     */
    private static Map<String, Object> runtimeDefaults(ScriptContext ctx, String runtimeCode) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.runtime.get"), Arrays.asList(runtimeCode));
            if (row == null || row.get("paramDefaults") == null) {
                return defaults;
            }
            Object parsed = JSON.readValue(String.valueOf(row.get("paramDefaults")), Map.class);
            if (parsed instanceof Map<?, ?> map) {
                map.forEach((k, v) -> defaults.put(String.valueOf(k), v));
            }
        } catch (Exception ignored) {
            // mock 插件没启用 / 取不到 ⇒ 用兜底值（见调用处）
        }
        return defaults;
    }

    /** 取字符串值，缺省用 fallback（null / 空串都算缺省）。 */
    private static String str(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? fallback : text;
    }

    /**
     * 按名补种一条内置动作（存在即跳过）。DEPLOY 与 CHECK 共用一条路径——kind 由实参给。
     *
     * <p><b>稳定键</b>（S-234 P2）：{@code code} 是外部引用用的（mock 侧按它引用）。
     * 空 = 无稳定键（按名引用）。</p>
     */
    private static void seedIfAbsent(ScriptContext ctx, String now, String kind, String code, String name,
                                     String desc, String command, String stop, String effect, String params,
                                     String example) {
        Map<String, Object> dup = ctx.db.one(ctx.sql("action.existsName"), Arrays.asList(name));
        if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
            return;
        }
        // 内置动作不引用制品（artifactId = null）——它是通用模板，「用哪个包」由挡板实例在调用时给。
        insertAction(ctx, now, name, code, kind, "内置", desc, example, command, stop,
                "SHELL", null, effect, params, null, null, 1);
    }

    /**
     * 一次性迁移：把**内置**挡板动作里**写死**的 {@code disguiser.jar} 换成参数 {@code {jar}}（S-218）。
     * 判据：① category='内置'；② 命令含 disguiser.jar；③ 命令不含 {jar}（已迁过的不动）。
     * 用户改过的一律不碰。
     */
    private static void migrateBuiltinMockActions(ScriptContext ctx, String now) {
        for (String name : new String[]{"挡板部署", "挡板停止", "挡板部署(容器)"}) {
            Map<String, Object> row = ctx.db.one(ctx.sql("action.byName"), Arrays.asList(name));
            if (row == null) {
                continue;
            }
            Map<String, Object> action = flatten(row);
            String command = action.get("command") == null ? "" : String.valueOf(action.get("command"));
            String stopCommand = action.get("stopCommand") == null ? "" : String.valueOf(action.get("stopCommand"));
            String params = action.get("params") == null ? "" : String.valueOf(action.get("params"));
            boolean touches = command.contains("disguiser.jar") || stopCommand.contains("disguiser.jar");
            if (!touches || command.contains("{jar}") || stopCommand.contains("{jar}")) {
                continue;
            }
            String newCommand = command.replace("disguiser.jar", "{jar}");
            String newStop = stopCommand.replace("disguiser.jar", "{jar}");
            String newParams = params.contains("\"jar\"") ? params : appendJarParam(params);
            long id = ((Number) action.get("id")).longValue();
            writeAction(ctx, now, id, String.valueOf(action.get("name")), str(action.get("category"), ""), builtinOf(action),
                    str(action.get("code"), "").isEmpty() ? null : String.valueOf(action.get("code")),
                    str(action.get("kind"), "COMMAND"), action.get("description") == null ? null : String.valueOf(action.get("description")),
                    action.get("example") == null ? null : String.valueOf(action.get("example")),
                    newCommand, newStop,
                    action.get("interpreter") == null ? "SHELL" : String.valueOf(action.get("interpreter")),
                    action.get("artifactId") instanceof Number n ? n.longValue() : null,
                    action.get("effect") == null ? "NONE" : String.valueOf(action.get("effect")),
                    newParams,
                    action.get("defaultPort") instanceof Number n2 ? n2.intValue() : null,
                    action.get("config") == null ? null : String.valueOf(action.get("config")));
        }
    }

    /**
     * 给动作的参数声明 JSON 数组**追加**一项 {@code jar}。形状认不出（用户手改过）→ 不动。
     */
    private static String appendJarParam(String params) {
        String jar = "{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"}";
        String trimmed = params == null ? "" : params.trim();
        if (trimmed.isEmpty() || "[]".equals(trimmed)) {
            return "[" + jar + "]";
        }
        int last = trimmed.lastIndexOf('}');
        if (last < 0) {
            return trimmed;
        }
        return trimmed.substring(0, last + 1) + "," + jar + trimmed.substring(last + 1);
    }

    private Object detail(ScriptContext ctx, long id) {
        Map<String, Object> row = ctx.db.one(ctx.sql("action.select"), Arrays.asList(id));
        return row == null ? ctx.error(1004, "动作不存在") : ctx.ok(flatten(row));
    }

    private Object save(ScriptContext ctx, Long id) {
        Map<String, Object> body = ctx.request.body();
        String name = OpsSupport.text(body.get("name"));
        String command = OpsSupport.text(body.get("command"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "动作名不能为空");
        }
        if (command == null || command.isEmpty()) {
            return ctx.error(1001, "命令不能为空");
        }
        String kind = OpsSupport.nonEmpty(body.get("kind"), "COMMAND");
        // **稳定键**（S-234 P2）：空 = 自建动作（按名引用）；非空 = 可被外部按 code 引用。
        String code = OpsSupport.text(body.get("code"));
        if (code != null && code.isEmpty()) {
            code = null;
        }
        Map<String, Object> existing = null;
        if (id == null) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("action.existsName"), Arrays.asList(name));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名动作已存在");
            }
            if (code != null && codeTaken(ctx, code, null)) {
                return ctx.error(1005, "该稳定键已被占用：" + code);
            }
        } else {
            // 改已有动作：行必须真实存在，且改名不得撞**别的**动作名（与新建同口径，S-205）。
            existing = ctx.db.one(ctx.sql("action.select"), Arrays.asList(id));
            if (existing == null) {
                return ctx.error(1004, "动作不存在");
            }
            Map<String, Object> dup = ctx.db.one(ctx.sql("action.existsNameExcl"), Arrays.asList(name, id));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名动作已存在");
            }
            if (code != null && codeTaken(ctx, code, id)) {
                return ctx.error(1005, "该稳定键已被占用：" + code);
            }
            // **内置动作不可改**（S-234 P2）：与设备类型 / 解释器同一口径。
            if (OpsSupport.asLong(flatten(existing).get("builtin")) == 1) {
                return ctx.error(1005, "内置动作不可修改（要改就新建一个自己的动作）");
            }
        }
        // **引用的制品**（S-234 P1）：给了 id 就必须是真的制品。
        Long artifactId = OpsSupport.asLong(body.get("artifactId"));
        if (artifactId != null && artifactId > 0) {
            Map<String, Object> unavailable = ArtifactAvailability.unavailable(ctx);
            if (unavailable != null) {
                return unavailable;
            }
            if (ctx.db.one(ctx.sql("artifact.byId"), Arrays.asList(artifactId)) == null) {
                return ctx.error(1004, "引用的制品不存在：" + artifactId);
            }
        } else {
            artifactId = null;
        }
        String now = ctx.now();
        // S-227：脚本类型——interpreter() 归一化（去空白、大写）；空 ⇒ SHELL（存量零行为变化）。
        String rawInterpreter = body.get("interpreter") == null
                ? null : String.valueOf(body.get("interpreter"));
        String interpreter = rawInterpreter == null || rawInterpreter.isBlank()
                ? "SHELL" : OpsSupport.interpreter(rawInterpreter);
        // **内置标记**：新建时一律 0（内置动作由种子种入）；改时保持原值。
        int builtin = existing == null ? 0 : (int) OpsSupport.asLong(flatten(existing).get("builtin"));
        // **参数自动带出**（S-234 P1）：选了制品 ⇒ 匿名下载令牌与文件名填进参数声明缺省值（只填空缺）。
        String declarations = OpsSupport.json(body.get("params"));
        if (artifactId != null) {
            declarations = ActionArtifactParams.enrich(ctx, artifactId, declarations);
        }
        // **语义效果**（S-234 P2）：START / STOP / NONE。
        String effect = OpsSupport.nonEmpty(body.get("effect"), "NONE").toUpperCase(java.util.Locale.ROOT);
        if (!"START".equals(effect) && !"STOP".equals(effect)) {
            effect = "NONE";
        }
        if (id == null) {
            long saved = insertAction(ctx, now, name, code, kind,
                    OpsSupport.text(body.get("category")), OpsSupport.text(body.get("description")),
                    OpsSupport.text(body.get("example")), command, OpsSupport.text(body.get("stopCommand")),
                    interpreter, artifactId, effect, declarations,
                    OpsSupport.asIntOrNull(body.get("defaultPort")),
                    OpsSupport.text(body.get("config")), builtin);
            return ctx.ok(Map.of("id", saved, "saved", true));
        }
        writeAction(ctx, now, id, name, OpsSupport.text(body.get("category")), builtin, code, kind,
                OpsSupport.text(body.get("description")), OpsSupport.text(body.get("example")),
                command, OpsSupport.text(body.get("stopCommand")), interpreter, artifactId, effect,
                declarations, OpsSupport.asIntOrNull(body.get("defaultPort")),
                OpsSupport.text(body.get("config")));
        return ctx.ok(Map.of("id", id, "saved", true));
    }

    private Object delete(ScriptContext ctx, long id) {
        ctx.db.execute(ctx.sql("action.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }

    // ── 存储层：ActionTemplate 资源的拆装与读写（S-309 R3-2） ──────────────────

    /** 新建一条 ActionTemplate 资源，返回资源 id。 */
    private static long insertAction(ScriptContext ctx, String now, String name, String code, String kind,
                                     String category, String description, String example, String command,
                                     String stopCommand, String interpreter, Long artifactId, String effect,
                                     String params, Integer defaultPort, String config, int builtin) {
        Map<String, Object> labels = new LinkedHashMap<>();
        labels.put("category", category);
        labels.put("builtin", builtin);
        Map<String, Object> spec = specOf(code, kind, description, example, command, stopCommand,
                interpreter, artifactId, effect, params, defaultPort, config);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "Active");
        return ctx.db.insert(ctx.sql("action.insert"), Arrays.asList(
                name, toJson(labels), toJson(spec), toJson(status),
                UUID.randomUUID().toString().replace("-", ""),
                ctx.user == null ? null : ctx.user.get("username"), now, now));
    }

    /** 覆盖写一条 ActionTemplate 资源（labels/spec/status/name 整列落回，generation 自增在 SQL 里）。 */
    private static void writeAction(ScriptContext ctx, String now, long id, String name, String category, int builtin,
                                    String code, String kind, String description, String example,
                                    String command, String stopCommand, String interpreter, Long artifactId,
                                    String effect, String params, Integer defaultPort, String config) {
        Map<String, Object> labels = new LinkedHashMap<>();
        labels.put("category", category);
        labels.put("builtin", builtin);
        Map<String, Object> spec = specOf(code, kind, description, example, command, stopCommand,
                interpreter, artifactId, effect, params, defaultPort, config);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "Active");
        ctx.db.execute(ctx.sql("action.update"), Arrays.asList(
                toJson(labels), toJson(spec), toJson(status), name, now, id));
    }

    private static Map<String, Object> specOf(String code, String kind, String description, String example,
                                              String command, String stopCommand, String interpreter,
                                              Long artifactId, String effect, String params, Integer defaultPort,
                                              String config) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("code", code);
        spec.put("kind", kind);
        spec.put("description", description);
        spec.put("example", example);
        spec.put("command", command);
        spec.put("stopCommand", stopCommand);
        spec.put("interpreter", interpreter);
        spec.put("artifactId", artifactId);
        spec.put("effect", effect);
        spec.put("params", params);
        spec.put("defaultPort", defaultPort);
        spec.put("config", config);
        return spec;
    }

    /**
     * 资源行 → 旧 API 响应形状（逐字段还原，前端零改动）：
     * id·code·name·kind·category·description·example·command·stopCommand·params·defaultPort·
     * config·interpreter·artifactId·builtin·effect。
     */
    private static Map<String, Object> flatten(Map<String, Object> row) {
        return OpsSupport.flattenAction(row);
    }

    /** code 查重（S-234 P2）：code 在 spec 内，SQL 够不着——列表拉回后 Java 侧过滤。 */
    private static boolean codeTaken(ScriptContext ctx, String code, Long excludeId) {
        for (Map<String, Object> row : ctx.db.list(ctx.sql("action.list"))) {
            Map<String, Object> action = flatten(row);
            Long actionId = OpsSupport.asLong(action.get("id"));
            if (code.equals(action.get("code")) && (excludeId == null || !excludeId.equals(actionId))) {
                return true;
            }
        }
        return false;
    }

    private static int builtinOf(Map<String, Object> action) {
        return (int) OpsSupport.asLong(action.get("builtin"));
    }

    /** JSON 拆装统一走 OpsSupport（ActionHandler 与编排执行链共用同一份实现）。 */
    private static LinkedHashMap<String, Object> parseJson(Object json) {
        return OpsSupport.parseResourceJson(json);
    }

    /** JSON 拆装统一走 OpsSupport（ActionHandler 与编排执行链共用同一份实现）。 */
    private static String toJson(Map<String, Object> value) {
        return OpsSupport.writeResourceJson(value);
    }

    /**
     * 内置**引擎装机**动作（S-309 R4 / S-158 P2 落地）：下载+解包+校验 / 卸载。
     * 引擎包字节不中转——目标机自己 curl 匿名令牌下载（31 册 §二两决定沿用）。
     * 解包按**文件扩展名**分流（.zip→unzip；.tar.gz/.tgz→tar），不引引擎语义进命令。
     */
    private static void seedEngineActions(ScriptContext ctx, String now) {
        String deployCommand = "curl -sf $PLATFORM_URL/api/v1/public/engine-packs/{token} -o /tmp/{packFilename} && mkdir -p {baseDir}/{version} && case {packFilename} in *.tar.gz|*.tgz) tar -xzf /tmp/{packFilename} -C {baseDir}/{version} ;; *) python3 -c \"import zipfile;zipfile.ZipFile(\"/tmp/{packFilename}\").extractall(\"{baseDir}/{version}\")\" ;; esac && test -d {baseDir}/{version} && ls {baseDir}/{version} | head -3";
        seedIfAbsent(ctx, now, "DEPLOY", "engine.deploy", "引擎部署",
                "把引擎安装包装到目标机约定目录（匿名令牌下载→按扩展名解包→校验目录）",
                "curl -sf $PLATFORM_URL/api/v1/public/engine-packs/{token} -o /tmp/{packFilename} && mkdir -p {baseDir}/{version} && case {packFilename} in *.zip) unzip -oq /tmp/{packFilename} -d {baseDir}/{version} ;; *.tar.gz|*.tgz) tar -xzf /tmp/{packFilename} -C {baseDir}/{version} ;; esac && test -d {baseDir}/{version} && ls {baseDir}/{version} | head -3", null, "START", "[{\"name\":\"token\",\"required\":true},{\"name\":\"packFilename\",\"required\":true},{\"name\":\"version\",\"required\":true},{\"name\":\"baseDir\",\"required\":true}]",
                "EngineInstall 控制器与引擎包页共用：参数 token/packFilename 由引擎包带出，version/baseDir 按目标机约定填。");
        seedIfAbsent(ctx, now, "DEPLOY", "engine.uninstall", "引擎卸载",
                "删掉目标机上已装的引擎版本目录",
                "rm -rf {baseDir}/{version}", null, "NONE", "[{\"name\":\"version\",\"required\":true},{\"name\":\"baseDir\",\"required\":true}]",
                "引擎部署的逆操作：version/baseDir 与部署时一致即可。目录删除不可恢复。");
    }
}
