package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.artifact.ArtifactAvailability;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **动作库**：可复用的命令模板（{@code ops_action}）。
 *
 * <p>把「组件 / 工具 / 检查项」合并成一个 action——它们本是同一种东西
 * （定义一段要执行的命令 + 参数 + 结果校验）。旧模型为它建三张表，用户要跨三个页面
 * 才能凑出一条流水线；现在一个动作按 {@code kind} 区分用途：</p>
 * <ul>
 *   <li>{@code COMMAND} —— 裸命令；</li>
 *   <li>{@code DEPLOY} —— 部署（带 {@code stopCommand} 与 {@code defaultPort}）；</li>
 *   <li>{@code CHECK} —— 环境检查（带 {@code expectation}，跑完对输出判通过与否）。</li>
 * </ul>
 */
public class OpsActionHandler implements ApiHandler {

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
        return ctx.ok(rows);
    }

    /**
     * 内置动作种子（S-92b；S-94 扩容器形态）：挡板**部署 / 停止 / 下发** + **容器形态部署 / 停止**。
     *
     * <p>**按名幂等**：缺哪条补哪条——重构期新加的内置动作能在**老库**上生效（旧库是「首读种入一次」，
     * 新动作永远补不上）；已存在的不动，用户改过的模板保留。`category='内置'` 只作标记，与自建动作
     * 同表同页，可改可删。命令后续以数据行存在——改命令不必改代码。</p>
     *
     * <p>模板里的 `{参数}`（workDir / port / token / zipBase64 / image）由编排步骤的 params
     * 渲染（{@code OpsSupport.render}）。工具面对齐 app / agent / 目标机镜像：curl + java + python3
     * （无 unzip——下发的 zip 用 python3 解包）、docker（容器形态；镜像默认 hermitix-orbit-agent，含 JRE）。
     * 拉包用 **`$PLATFORM_URL`**（agent 自己连平台的地址，目标机按定义可达）——不是浏览器 origin。</p>
     */
    private static void seedBuiltinActions(ScriptContext ctx) {
        String now = ctx.now();
        // 进程式（VM 形态）：目标机上直接 java -jar。**拉包用 `$PLATFORM_URL`**——那是 agent 自己
        // 连平台的地址（按定义目标机可达）；用管理员浏览器的 origin 拼 URL 目标机够不着（S-96）。
        //
        // **{jar} 是参数，不是写死的 `disguiser.jar`**（S-218）：运行时包**由用户在实例表单里选**
        // （从制品库选，文件名也跟着走）。写死文件名的话，「换一种挡板实现」在数据层做得到、
        // 在这里却做不成——拉下来的是 disguiser.jar、起的也只认 `--mode=httpServer`。
        // 缺省值仍给 disguiser.jar（老编排没传这个参数时按原样跑，不打断正在跑的东西）。
        // ⚠️ **模板里不再有任何实现专属的字面量**（S-234 P3）：`scripts/httpServer` /
        // `--mode=httpServer` / `disguise.out` / `mock-{port}` / `11000` / `hermitix-orbit-agent`
        // 全部换成占位符，**缺省值由 `mock_runtime` 表提供**（实现 = 数据，不是代码）。
        // ⇒ 换一种挡板实现 = 加一行运行时数据，**ops 一行代码都不用改**。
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
        // 容器形态（S-94）：运行时包作为容器跑——挂载热加载目录与 jar
        String deployContainer = "mkdir -p {workDir}/{scriptDir} && "
                + "curl -sf \"$PLATFORM_URL/api/v1/public/artifacts/{token}\" -o {workDir}/{jar} && "
                + "docker rm -f {containerName}-{port} >/dev/null 2>&1 || true; "
                + "docker run -d --name {containerName}-{port} -p {port}:{containerPort} "
                + "-v {workDir}/{scriptDir}:/app/{scriptDir} "
                + "-v {workDir}/{jar}:/app/{jar} {image} "
                + "java -jar /app/{jar} --mode={mode} --port {containerPort}";
        String stopContainer = "docker rm -f {containerName}-{port}";

        // **参数声明里的缺省值来自 `mock_runtime` 表**（S-234 P3）——**不再写死在代码里**。
        // 实现专属的参数（mode / scriptDir / logFile / containerName / containerPort / image）
        // 由那张表给；表取不到（mock 插件没启用 / 该实现没登记）⇒ 用**本方法内的兜底**
        // （保底值，不是「真源」——真源是表）。
        Map<String, Object> runtime = runtimeDefaults(ctx, "disguiser");
        String mode = str(runtime.get("mode"), "httpServer");
        String scriptDir = str(runtime.get("scriptDir"), "scripts/httpServer");
        String logFile = str(runtime.get("logFile"), "disguise.out");
        String containerName = str(runtime.get("containerName"), "mock");
        String containerPort = str(runtime.get("containerPort"), "11000");
        String image = str(runtime.get("image"), "hermitix-orbit-agent");
        // **{jar} 是运行时包的文件名**（S-218）：由实例的 `deployArtifactId` 决定——用户在实例
        // 表单里从制品库选了哪个包，文件名就跟着走。缺省 disguiser.jar（老编排没传这个参数时
        // 按原样跑，不打断正在跑的东西）。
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

        // **稳定键**（S-234 P2）：`<runtime>.<动作>`——mock 侧按它引用，不再按中文名。
        // 容器形态那两条**暂用独立键**（`disguiser.deploy.container`）：「实现（装什么）×
        // 形态（怎么装）」两轴要拆开是 P3 的事（届时形态改成参数，这两条并入上面两条）。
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
        // **种子只对「新库」有效**（按名幂等，动作已存在就不动）——老库上内置动作仍是
        // 写死 disguiser.jar 的老模板。故补一次**一次性迁移**（S-218）。
        migrateBuiltinMockActions(ctx, now);
    }



    /**
     * 内置**环境检查**动作（S-189 集群接入）：证明一台「容器集群 / 容器宿主」真的可用。
     *
     * <p>按 S-186 §四：集群不是一台机器，接入方式由**设备类型**声明、**探测手段由动作行提供**——
     * 所以「怎么证明它可用」是**数据**（这条 CHECK 动作），不是代码里的分支。用户自建类型
     * 也能自己写一条同款动作接上去。</p>
     *
     * <p>命令只读（{@code version} / {@code info}），不改目标机状态；探测不通过编排会记 FAILED，
     * 由人看输出判断——**平台不替人判**（S-188 已把从不判定的 expectation 删掉，不再假装会判）。</p>
     */
    private static void seedChecks(ScriptContext ctx, String now) {
        // 容器宿主 / 容器集群：docker 端点可达且能列容器
        String dockerProbe = "docker version --format '{{.Server.Version}}' && "
                + "docker info --format '{{.Containers}} containers'";
        seedIfAbsent(ctx, now, "CHECK", "probe.docker", "探测容器端点(docker)",
                "容器宿主 / 容器集群（docker 接入）：确认 docker 端点可达、能列容器",
                dockerProbe, null, "NONE", "[]",
                "集群接入的设备类型选 docker 时挂这条探测：编排跑到这一步通不过，说明 docker 端点没就绪。");
        // K8s 集群：kubectl 可用且能连上集群（{上下文} 由设备类型的接入参数给——留空用默认）
        seedIfAbsent(ctx, now, "CHECK", "probe.kubectl", "探测容器集群(kubectl)",
                "容器集群（K8s 接入）：确认 kubectl 可连上集群、能列节点",
                "kubectl version --output=json 2>/dev/null | head -20 && "
                + "kubectl --context='{上下文}' get nodes --no-headers",
                null, "NONE", "[{\"name\":\"上下文\",\"required\":false,\"defaultValue\":\"\"}]",
                "K8s 集群接入挂这条探测：{上下文} 留空用 kubeconfig 默认上下文，节点列不出来即集群不可达。");
    }

    /**
     * 读某个运行时实现的**参数默认值**（S-234 P3）。
     *
     * <p><b>跨插件读表</b>：同 ops 读 {@code artifact.*} 的既有范式（按 key 引用、只读不写）。
     * 取不到（mock 插件没启用 / 该实现没登记 / 表不存在）⇒ 回**空表**，
     * 由调用方用**兜底值**顶上——**不抛**：「mock 插件没装」不该让整个动作库不可用。</p>
     */
    private static Map<String, Object> runtimeDefaults(ScriptContext ctx, String runtimeCode) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.runtime.get"), Arrays.asList(runtimeCode));
            if (row == null || row.get("paramDefaults") == null) {
                return defaults;
            }
            Object parsed = new tools.jackson.databind.ObjectMapper()
                    .readValue(String.valueOf(row.get("paramDefaults")), Map.class);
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
     * 按名补种一条内置动作（存在即跳过）。DEPLOY 与 CHECK **共用同一条 SQL**——kind 由实参给。
     *
     * <p>曾按 kind 拆两条 SQL，改一处忘另一处：实参与占位符数不符，容器（MySQL 连接器严格）
     * 报 {@code No value specified for parameter N}、整个动作库 1007，而单测（SQLite 驱动宽容）
     * 全绿。故合并为**唯一一处**。</p>
     *
     * <p><b>稳定键**（S-234 P2）</b>：{@code code} 是外部引用用的（mock 侧按它找动作，
     * 不再按中文显示名找——后端改名 / 换语言 / 用户改显示名都不该让调用方断链）。
     * 空 = 无稳定键（按名引用）。</p>
     *
     * <p><b>解释器用实参</b>：内置动作要能按脚本类型执行（S-227），
     * 且缺省解释器将来要外置（用户可能全员 Bash）——写死在这里就多一处真源。</p>
     */
    private static void seedIfAbsent(ScriptContext ctx, String now, String kind, String code, String name,
                                     String desc, String command, String stop, String effect, String params,
                                     String example) {
        Map<String, Object> dup = ctx.db.one(ctx.sql("action.existsName"), Arrays.asList(name));
        if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
            return;
        }
        // **13 个参数**（与 SQL 的 13 个 ? 一一对应；category/'内置'/null/null/1 是 SQL 里的字面量）：
        // code·name·kind | '内置'(字面量) | description·example·command·stop_command·interpreter·
        // artifact_id·effect·params | null·null(字面量) | 1(字面量) | create_time·update_time
        //
        // ⚠️ **内置动作不引用制品**（artifact_id = null）——它是**通用模板**，
        // 「用哪个包」由挡板实例在调用时给（制品的令牌与文件名由 ActionArtifactParams 带出）。
        ctx.db.insert(ctx.sql("action.insertBuiltin"),
                Arrays.asList(code, name, kind, desc, example, command, stop, "SHELL", null, effect, params, now, now));
    }

    /**
     * 一次性迁移：把**内置**挡板动作里**写死**的 {@code disguiser.jar} 换成参数 {@code {jar}}（S-218）。
     *
     * <p><b>为什么需要</b>：{@code seedIfAbsent} 是「按名幂等」的——动作已存在就**不动**，
     * 用户改过的模板也该保留。但这条规则有个后果：**内置动作的模板改动到不了老库**
     * （老库那条还写着 `disguiser.jar`）。光改种子代码，老部署上「换一种挡板实现」仍然做不成——
     * 种子对新库有效、对老库无效，而平台自己的库就是老库。</p>
     *
     * <p><b>迁移的判据（三个都要满足才动）</b>：① {@code category='内置'}（只动内置，不碰自建）；
     * ② 命令里**含** {@code disguiser.jar}（用户改过的模板多半不含，不动）；
     * ③ 命令里**不含** {@code {jar}}（已迁过的不动——迁移可重复跑）。
     * 三个条件合起来＝「只迁我们自己没被动过的那几条」，用户改过的一律不碰。</p>
     */
    private static void migrateBuiltinMockActions(ScriptContext ctx, String now) {
        for (String name : new String[]{"挡板部署", "挡板停止", "挡板部署(容器)"}) {
            Map<String, Object> row = ctx.db.one(ctx.sql("action.byName"), Arrays.asList(name));
            if (row == null) {
                continue;
            }
            String command = row.get("command") == null ? "" : String.valueOf(row.get("command"));
            String stopCommand = row.get("stopCommand") == null ? "" : String.valueOf(row.get("stopCommand"));
            String params = row.get("params") == null ? "" : String.valueOf(row.get("params"));
            boolean touches = command.contains("disguiser.jar") || stopCommand.contains("disguiser.jar");
            if (!touches || command.contains("{jar}") || stopCommand.contains("{jar}")) {
                continue;
            }
            // 只换**包名那几处**，别的地方一个字不动
            String newCommand = command.replace("disguiser.jar", "{jar}");
            String newStop = stopCommand.replace("disguiser.jar", "{jar}");
            // 参数声明是 JSON 数组：[{"name":"workDir",...}] —— 补一项要插在**最后一个 } 之后**
            // （不是 `]}`：数组以 `]` 收尾，`}]` 那种形状不存在）。用 lastIndexOf('}') 定位，
            // 对「空数组 `[]`」与「多参数」都成立。
            String newParams = params.contains("\"jar\"") ? params : appendJarParam(params);
            ctx.db.execute(ctx.sql("action.migrateBuiltin"), Arrays.asList(
                    newCommand, newStop, newParams, now, ((Number) row.get("id")).longValue()));
        }
    }

    /**
     * 给动作的参数声明 JSON 数组**追加**一项 {@code jar}。
     *
     * <p>数组形状：[{"name":"workDir","required":true}]——末位是 {@code }（对象的收尾），
     * 后面才是 {@code ]}（数组的收尾）。故插在**最后一个 {@code }} 之前**的 {@code }} 之后。</p>
     */
    private static String appendJarParam(String params) {
        String jar = "{\"name\":\"jar\",\"required\":false,\"defaultValue\":\"disguiser.jar\"}";
        String trimmed = params == null ? "" : params.trim();
        if (trimmed.isEmpty() || "[]".equals(trimmed)) {
            return "[" + jar + "]";
        }
        int last = trimmed.lastIndexOf('}');
        if (last < 0) {
            // 形状认不出（用户手改过）→ **不动**：宁可参数声明缺一项（那时 `{jar}` 会原样留下，
            // 报错看得见），也别把一份坏 JSON 写进库。
            return trimmed;
        }
        return trimmed.substring(0, last + 1) + "," + jar + trimmed.substring(last + 1);
    }

    private Object detail(ScriptContext ctx, long id) {
        Map<String, Object> row = ctx.db.one(ctx.sql("action.select"), Arrays.asList(id));
        return row == null ? ctx.error(1004, "动作不存在") : ctx.ok(row);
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
            if (code != null) {
                Map<String, Object> dupCode = ctx.db.one(ctx.sql("action.existsCode"), Arrays.asList(code, 0L));
                if (dupCode != null && OpsSupport.asLong(dupCode.get("c")) > 0) {
                    return ctx.error(1005, "该稳定键已被占用：" + code);
                }
            }
        } else {
            // 改已有动作：行必须真实存在，且改名不得撞**别的**动作名（与新建同口径，S-205）。
            // 修前两条都不查——PUT 一个不存在的 id 回 {saved:true}（凭空成功），改名撞名静默造重名。
            existing = ctx.db.one(ctx.sql("action.select"), Arrays.asList(id));
            if (existing == null) {
                return ctx.error(1004, "动作不存在");
            }
            Map<String, Object> dup = ctx.db.one(ctx.sql("action.existsNameExcl"), Arrays.asList(name, id));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名动作已存在");
            }
            if (code != null) {
                Map<String, Object> dupCode = ctx.db.one(ctx.sql("action.existsCode"), Arrays.asList(code, id));
                if (dupCode != null && OpsSupport.asLong(dupCode.get("c")) > 0) {
                    return ctx.error(1005, "该稳定键已被占用：" + code);
                }
            }
            // **内置动作不可改**（S-234 P2）：与设备类型 / 解释器同一口径。
            // 此前**动作独缺**这条规则——「是不是内置」靠 `category='内置'` 这个中文字符串判，
            // 而设备类型与解释器都实现了「内置可改不可删」（实测：动作漏了）。
            if (OpsSupport.asLong(existing.get("builtin")) == 1) {
                return ctx.error(1005, "内置动作不可修改（要改就新建一个自己的动作）");
            }
        }
        // **引用的制品**（S-234 P1）：给了 id 就必须是真的制品——
        // 否则「动作基于某个包」这条关系是假的，制品换版本时没人知道（这正是要补这一列的理由）。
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
        // S-189：`expectation`（结果校验）已删列——S-188 移了前端表单，这里连 DB/SQL/handler
        // 一并清干净。留着列就是留欺骗：CHECK 类宣称「跑完判通过与否」却从不判定。
        //
        // S-227：**脚本类型**——`interpreter()` 归一化（去空白、大写）。
        //
        // **空 ⇒ SHELL**（存量动作零行为变化：列的缺省值就是 SHELL）；
        // **非空但表里没配** ⇒ 执行时报**明确错误**，不偷偷回落 SHELL——
        // 跑出来的结果与用户预期不符，那是最难查的一类。
        String rawInterpreter = body.get("interpreter") == null
                ? null : String.valueOf(body.get("interpreter"));
        String interpreter = rawInterpreter == null || rawInterpreter.isBlank()
                ? "SHELL" : OpsSupport.interpreter(rawInterpreter);
        // **内置标记**：新建时一律 0（内置动作由种子种入，不经这条路）；改时保持原值。
        int builtin = existing == null ? 0 : (int) OpsSupport.asLong(existing.get("builtin"));
        // **参数自动带出**（S-234 P1）：选了制品 ⇒ 把它的**匿名下载令牌**与**文件名**
        // 填进参数声明的缺省值——用户不用去制品库手抄令牌（抄错要到目标机拉包失败才暴露）。
        // **只填空缺**：用户自己填的缺省值优先。
        String declarations = OpsSupport.json(body.get("params"));
        if (artifactId != null) {
            declarations = ActionArtifactParams.enrich(ctx, artifactId, declarations);
        }
        // **语义效果**（S-234 P2）：START / STOP / NONE——调用方读它判「这次是启动还是停止」，
        // 不再靠中文字符串猜（此前 mock 侧是 `actionName.includes('停止')`）。
        String effect = OpsSupport.nonEmpty(body.get("effect"), "NONE").toUpperCase(java.util.Locale.ROOT);
        if (!"START".equals(effect) && !"STOP".equals(effect)) {
            effect = "NONE";
        }
        List<Object> args = Arrays.asList(
                code, name, kind, OpsSupport.text(body.get("category")), OpsSupport.text(body.get("description")),
                OpsSupport.text(body.get("example")),
                command, OpsSupport.text(body.get("stopCommand")), interpreter, artifactId, effect,
                declarations,
                OpsSupport.asIntOrNull(body.get("defaultPort")),
                OpsSupport.text(body.get("config")), builtin, now);
        if (id == null) {
            long saved = ctx.db.insert(ctx.sql("action.insert"), withTail(args, now));
            return ctx.ok(Map.of("id", saved, "saved", true));
        }
        ctx.db.execute(ctx.sql("action.update"), withTail(args, id));
        return ctx.ok(Map.of("id", id, "saved", true));
    }

    private Object delete(ScriptContext ctx, long id) {
        ctx.db.execute(ctx.sql("action.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }

    /**
     * 追加尾部参数：{@code head} 已含 {@code create_time}，insert 补 {@code update_time}、
     * update 补 {@code id}（update 的 SET 里没有 update_time 之外的可变项，两处凑齐都是 11 项）。
     */
    private static List<Object> withTail(List<Object> head, Object tail) {
        List<Object> all = new java.util.ArrayList<>(head);
        all.add(tail);
        return all;
    }
}
