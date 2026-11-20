package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * 执行机**领取任务**（`POST .../executions/claim`，需 `executor:manage`）。
 *
 * <p>执行机（agent）轮询本接口拉活：平台把一条 PENDING 原子地置为 RUNNING 并登记谁领的，
 * 响应里带上跑这次压测所需的全部材料（压力参数、环境变量、域名绑定、启用的文件清单、
 * 回传所需的 slug/type）。**PULL 模型**是刻意的——SQLite 单写者，平台侧被动响应轮询，
 * 不执行机高频写，这与「执行机不直连数据库」的边界一致。</p>
 *
 * <p>领取的**原子性**：先 `select ... order by ... limit 1` 选出待执行的 id，再
 * 「update ... where id = ? and status = 'PENDING'」复核——受影响行数 = 1 才算抢到；
 * 两台执行机同时领取时，后到者的主条件已不成立，更新 0 行、拿不到任务。SQLite 单写者下天然串行，
 * MySQL 行锁下同样成立。**不要**写成「update ... where id = (select ... from 同表)」：MySQL 报
 * 1093（不能在子查询里引用被更新的目标表），SQLite 却照跑——本项正是真 MySQL 的容器冒烟才暴露的。</p>
 *
 * <p>领取**是全局行为**：路由挂平台级（`/api/v1/executions/claim`，与节点接口同层），
 * 一条任务在哪领到就在哪跑——不按项目隔离，所以也不能挂项目前缀（项目路径段会被
 * ProjectResolver 校验存在性，而执行机领任务时并不知道也不需要知道项目）。
 * 项目隔离在回传（report）与查询侧依然成立。</p>
 */
public class ExecutionClaim implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        Long nodeIdValue = PerfSupport.asLong(body.get("nodeId"));
        if (nodeIdValue == null) {
            // 缺 / 非数字的 nodeId 是**调用方问题**（1001），不该退化成 NPE → 500
            return ctx.error(1001, "缺少 nodeId（执行机节点 id）");
        }
        long nodeId = nodeIdValue;

        // 节点必须是 ONLINE：管理员置维护/下线的节点不派活
        Map<String, Object> node = ctx.db.one(
                ctx.sql("spec-performance.node.get"),
                List.of(nodeId));
        if (node == null) {
            return ctx.error(1004, "节点不存在");
        }
        if (!"ONLINE".equals(node.get("status"))) {
            return ctx.error(1005, "节点不在线（" + node.get("status") + "），不能领取任务");
        }
        // 领取轮询即心跳：没活也刷 last_heartbeat（证明执行机活着）——
        // 执行机空闲期不单独发心跳，平台的离线判定只看这一处时间戳
        // S-309 R2：H2/MySQL 双兼容——状态 JSON 整列读改写（handler 侧，不用 json_set）
        heartbeatMachine(ctx, nodeId, ctx.now());
        Integer concurrency = PerfSupport.asInt(node.get("concurrency"));
        Integer running = PerfSupport.asInt(node.get("running_tasks"));
        if (concurrency != null && concurrency > 0 && running != null && running >= concurrency) {
            return ctx.ok(Map.of("claimed", false, "reason", "并发已满（" + running + "/" + concurrency + "）"));
        }

        // 领取：先选出待执行的 id，再按该 id 带 status 复核地置为 RUNNING——
        // **不能**用「update ... where id = (select ... from 同表)」：MySQL 报 1093。
        String now = ctx.now();
        // 领取范围按**资源池**收口（池的定义见 {@link PoolHandler}）：
        //   ① 场景**没配池**（或池已删）→ 任何节点都能领（兼容老数据）；
        //   ② 配了池 → 节点必须是**池成员**；且**「有控制机」模式下只认控制机**（其余机器由它驱动）；
        //   ③ 池内并发已满 → 这个作业**排队**（留在 PENDING，节点下一轮再领）——不是失败。
        // S-133 P3：candidates 里两个 ? 都是 nodeId（「编排池」分支 + 「场景池」分支各一）
        List<Map<String, Object>> candidates = ctx.db.list(
                ctx.sql("spec-performance.execution.candidates"),
                List.of(nodeId, nodeId));
        if (candidates.isEmpty()) {
            return ctx.ok(Map.of("claimed", false, "reason", "没有待执行的任务"));
        }
        // 分配策略（V2-7）：逐条候选问「本机此刻该不该给它」——被策略挡住就试下一条（可能属于别的池）
        Map<String, Object> candidate = null;
        for (Map<String, Object> item : candidates) {
            if (PoolScheduler.denyReason(ctx, item.get("scenarioId"), nodeId) == null) {
                candidate = item;
                break;
            }
        }
        if (candidate == null) {
            return ctx.ok(Map.of("claimed", false, "reason", "池策略未放行（本机本轮不在分配范围内）"));
        }
        long candidateId = ((Number) candidate.get("id")).longValue();
        int affected = ctx.db.execute(
                ctx.sql("spec-performance.execution.claim"),
                List.of(now, candidateId));
        if (affected == 0) {
            // 极小概率：刚好被别的执行机在同刻领走。当作没领到，下轮再试。
            return ctx.ok(Map.of("claimed", false, "reason", "任务已被其它执行机领走"));
        }
        // ROUND_ROBIN：派出去之后推进轮询游标（下一次轮到别的成员）
        PoolScheduler.advanceCursor(ctx, candidate.get("scenarioId"), nodeId);

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getForClaim"),
                List.of(candidateId));
        if (execution == null) {
            return ctx.ok(Map.of("claimed", false, "reason", "任务已被其它执行机领走"));
        }
        long executionId = ((Number) execution.get("id")).longValue();
        long projectId = ((Number) execution.get("projectId")).longValue();

        ctx.db.insert(ctx.sql("spec-performance.executionNode.insertClaim"),
                List.of(executionId, nodeId, now, now));
        // S-192：把**执行机**落到执行行（节点 id + 名字快照）——认领行回传时会被删，
        // 记录页要能自证「谁跑的」，故快照留在执行行上。
        ctx.db.execute(ctx.sql("spec-performance.execution.setClaimNode"),
                List.of(nodeId, PerfSupport.text(node.get("name"), ""), executionId));
        // 领取即占用一个并发位；释放发生在回传/停止时（progress 归零前不算完）
        // 并发位占用 = runningTasks+1（读改写，S-309 R2）
        shiftRunning(ctx, nodeId, +1);

        // ── 组装执行材料 ──
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("claimed", true);
        result.put("executionId", executionId);
        result.put("scenarioId", execution.get("scenarioId"));
        result.put("scenarioName", execution.get("scenarioName"));
        result.put("users", execution.get("users"));
        result.put("durationSec", execution.get("durationSec"));
        // S-133 P3：统一延时启动（编排解析后）——agent 据此在开始前等待
        result.put("delaySec", execution.get("delaySec"));
        // S-64c：**压测引擎**随材料下发——执行机据此选引擎适配器；附**脚本格式**（引擎声明的能力）
        Object engine = execution.get("engine");
        result.put("engine", engine);
        result.put("scriptFormat", PerfSupport.engineScriptFormat(ctx, engine == null ? "jmeter" : engine.toString()));
        // 回传所需的寻址材料（执行机不解析项目实体，只透传 URL 段）
        Map<String, Object> project = ctx.db.one(ctx.sql("spec-performance.project.slug"), List.of(projectId));
        if (project == null) {
            return ctx.error(1004, "执行所属项目不存在（id=" + projectId + "）");
        }
        result.put("projectSlug", project.get("slug"));
        result.put("workType", execution.get("workType"));
        // S-98b 遗留修复：**testType 兼容别名**——hermitix-agent-go 仍按旧命名读 testType 拼回传
        // URL（agent 日志实证 testType=""→/projects/pay//executions/…双斜杠 404）。平台迁移改名
        // workType 时漏了给执行机的兼容字段；别名与 workType 同值，agent 拼回传即恢复正确路径。
        result.put("testType", execution.get("workType"));

        // 压力参数（线程组明细）
        List<Map<String, Object>> groups = ctx.db.list(
                ctx.sql("spec-performance.executionGroup.list"),
                List.of(executionId));
        result.put("groups", groups);
        Map<String, Object> option = ctx.db.one(
                ctx.sql("spec-performance.executionOption.get"),
                List.of(executionId));
        result.put("parallel", option != null && Integer.valueOf(1).equals(option.get("parallel")));
        result.put("onError", option == null ? "CONTINUE" : option.get("onError"));

        // 环境变量（场景级注入）
        result.put("env", ctx.db.list(
                ctx.sql("spec-performance.env.listByScenario"),
                List.of(execution.get("scenarioId"))));

        // 执行**日志级别**（高级配置；缺省回落平台默认 `perf.log.level`）：执行机据此设 JMeter 根 logger 的级别
        Map<String, Object> logSetting = ctx.db.one(
                ctx.sql("spec-performance.log.get"),
                List.of(execution.get("scenarioId")));
        String defaultLevel = PerfSupport.defaultLogLevel(ctx);
        result.put("logLevel", logSetting == null ? defaultLevel
                : PerfSupport.logLevel(logSetting.get("logLevel"), defaultLevel));

        // 域名绑定（高级配置；仅启用的）
        List<Map<String, Object>> dns = ctx.db.list(
                ctx.sql("spec-performance.domain.listEnabled"),
                List.of(execution.get("scenarioId")));
        result.put("dns", dns);

        // **结果输出（自定义 JMeter 后端监听器）**：**平台统一配置、场景可覆盖**——
        // ① 场景在「高级配置 › 结果输出」显式启用时用场景配置；
        // ② 场景没配（或没启用）时看**平台默认**（基础配置 `perf.sink.enabled=true` + `perf.sink.*` 各项），
        //    启用即所有场景默认带结果输出（执行机部署时已集成插件、执行时自动注入/挂监听器）。
        // 未启用则不下发，执行机不挂输出元件（取样路径零开销）。
        Map<String, Object> payload = effectiveSink(ctx, execution.get("scenarioId"));
        if (payload != null) {
            payload.put("executionId", String.valueOf(executionId));
            result.put("resultSink", payload);
        }

        // **执行引擎版本选择**（高级配置 › 执行引擎）：指定了 JMeter / JDK 的安装目录名就随任务下发——
        // 执行机据此走**外部进程**引擎并选对应安装（可更换 JMeter 与 JDK 版本）。留空则不下发。
        Map<String, Object> engineRow = ctx.db.one(
                ctx.sql("spec-performance.engine.get"),
                List.of(execution.get("scenarioId")));
        String jmeter = engineRow == null ? "" : PerfSupport.text(engineRow.get("jmeter"), "");
        // S-133 P3：**运行时版本可就近覆盖**——编排解析出的 `runtime` 优先于场景自身的 jdk
        String runtimeOverride = PerfSupport.text(execution.get("runtime"), "");
        String jdk = !runtimeOverride.isEmpty() ? runtimeOverride
                : (engineRow == null ? "" : PerfSupport.text(engineRow.get("jdk"), ""));
        if (!jmeter.isEmpty() || !jdk.isEmpty()) {
            Map<String, Object> enginePayload = new LinkedHashMap<>();
            enginePayload.put("jmeter", jmeter);
            enginePayload.put("jdk", jdk);
            result.put("engine", enginePayload);
        }

        // 启用的文件清单（脚本与参数化文件；执行机按 fileId 逐个拉内容）。
        // left join：perf_file_state 只在文件对话框里勾选过才落行，**缺省视为启用**——
        // 内连接会把刚上传、从没动过勾选的文件整个漏掉（真机冒烟抓到过）。
        List<Map<String, Object>> fileRows = ctx.db.list(
                ctx.sql("spec-performance.scenarioFile.listEnabled"),
                List.of(execution.get("scenarioId")));
        // 大文件**直取**（V2-2）：对象存储后端给每份文件一个**预签名下载 URL**，执行机据此直连拉取，
        // 不把内容塞进 Base64 信封（省带宽、省平台内存）。本地存储 / 生成失败 → downloadUrl 为空，
        // 执行机回落到内容接口；**存储键不下发**（只给直取用的 URL）。
        List<Map<String, Object>> files = new ArrayList<>();
        // S-98b 遗留修复：**JMX 以「生效脚本版本」为准**——结构化编辑/保存只落版本链（S-103），
        // perf_scenario_file 行只在上传时写；此前执行机按文件行拿字节 → 编辑保存的版本永远到不了
        // 执行机（实证：agent 收到 4759 字符旧 JMX，平台 current 已是 12630 自愈版）。
        Map<String, Object> activeScript = JmxSource.latestScript(ctx, execution.get("scenarioId") instanceof Number
                ? ((Number) execution.get("scenarioId")).longValue() : -1L, projectId,
                PerfSupport.text(execution.get("workType"), ""));
        boolean scriptServed = false;
        for (Map<String, Object> row : fileRows) {
            Map<String, Object> file = new LinkedHashMap<>();
            file.put("id", row.get("id"));
            file.put("kind", row.get("kind"));
            file.put("filename", row.get("filename"));
            boolean isJmx = "JMX".equals(row.get("kind"));
            if (isJmx && !scriptServed && activeScript != null) {
                // 生效版本的脚本字节（latestScript 回 {filename, storedPath}）——直接对准版本的 stored_path
                file.put("downloadUrl", presignDownload(ctx, activeScript.get("storedPath")));
                scriptServed = true;
            } else {
                file.put("downloadUrl", presignDownload(ctx, row.get("storedPath")));
            }
            files.add(file);
        }
        result.put("files", files);

        // 广播：领取即「开始执行」，看板联动据此把场景卡移到进行中（零改动复用）
        ctx.publish(PerfSupport.EVENT_EXECUTION_CHANGED, PerfSupport.payload(
                "executionId", executionId,
                "scenarioId", execution.get("scenarioId"),
                "scenarioName", execution.get("scenarioName"),
                "projectId", projectId,
                "workType", execution.get("workType"),
                "status", "RUNNING"));
        return ctx.ok(result);
    }

    /**
     * 预签名下载 URL（V2-2）：对象存储后端直取；**本地存储 / 生成失败都返回 null**——
     * 执行机据此回落内容接口（Base64）。生成失败（如对象存储暂时不可用）**静默回落**，不拦执行。
     */
    private static String presignDownload(ScriptContext ctx, Object storedPath) {
        if (storedPath == null) {
            return null;
        }
        try {
            return ctx.files.presignGet(storedPath.toString(), 600);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    /**
     * 生效的结果输出配置：**场景覆盖 > 平台默认**。
     *
     * <p>场景「高级配置 › 结果输出」启用了就用场景的；否则读基础配置的
     * `perf.sink.enabled`（平台级默认开关）与 `perf.sink.sinkType / endpoint / target /
     * username / secret / table / columns / batchSize`——都取不到给内置默认（InfluxDB +
     * 容器栈地址，部署即可用）。返回 null 表示本次执行**不带**结果输出。</p>
     */
    static Map<String, Object> effectiveSink(ScriptContext ctx, Object scenarioId) {
        Map<String, Object> sink = ctx.db.one(
                ctx.sql("spec-performance.resultSink.get"),
                List.of(scenarioId));
        boolean sceneOn = sink != null && Integer.valueOf(1).equals(sink.get("enabled"));
        if (!sceneOn) {
            String platformEnabled = configValue(ctx, "perf.sink.enabled");
            if (!"true".equalsIgnoreCase(platformEnabled)) {
                return null;
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sinkType", textOr(sink, "sinkType", configValue(ctx, "perf.sink.sinkType"), "INFLUXDB"));
        payload.put("endpoint", textOr(sink, "endpoint", configValue(ctx, "perf.sink.endpoint"),
                "http://influxdb:8086"));
        payload.put("target", textOr(sink, "target", configValue(ctx, "perf.sink.target"), "jmeter"));
        payload.put("username", textOr(sink, "username", configValue(ctx, "perf.sink.username"), ""));
        // 口令外置（TD-4）：库里可能是 `env:名字` 引用——**下发前**才从进程环境解析成明文
        payload.put("secret", SinkSecret.resolve(
                textOr(sink, "secret", configValue(ctx, "perf.sink.secret"), "")));
        payload.put("table", textOr(sink, "tableName", configValue(ctx, "perf.sink.table"), "perf_sample"));
        payload.put("columns", textOr(sink, "columnsSpec", configValue(ctx, "perf.sink.columns"), ""));
        payload.put("batchSize", textOr(sink, "batchSize", configValue(ctx, "perf.sink.batchSize"), "100"));
        return payload;
    }

    /** 配置值：`sys_config` 里的一行（没有为 null）。 */
    private static String configValue(ScriptContext ctx, String key) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.config.value"), List.of(key));
        return row == null || row.get("value") == null ? null : String.valueOf(row.get("value"));
    }

    /** 取值顺序：场景行字段 → 平台配置 → 内置默认（场景空串视为未覆盖，走平台默认）。 */
    private static String textOr(Map<String, Object> sink, String field, String platform, String fallback) {
        if (sink != null) {
            Object value = sink.get(field);
            if (value != null && !String.valueOf(value).isEmpty()) {
                return String.valueOf(value);
            }
        }
        return platform != null && !platform.isEmpty() ? platform : fallback;
    }


    /** Machine.status JSON 读改写（S-309 R2：H2/MySQL 双兼容，SQL 只做整列更新）。 */
    private static void heartbeatMachine(ScriptContext ctx, long nodeId, String now) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.execution.statusById"), List.of(nodeId));
        Map<String, Object> status = parseStatus(row == null ? null : row.get("statusJson"));
        status.put("lastSeen", now);
        ctx.db.execute(ctx.sql("spec-performance.node.updateStatus"),
                List.of(toJson(status), now, "Machine", nodeId));
    }

    private static void shiftRunning(ScriptContext ctx, long nodeId, int delta) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.execution.statusById"), List.of(nodeId));
        Map<String, Object> status = parseStatus(row == null ? null : row.get("statusJson"));
        int running = status.get("runningTasks") instanceof Number n ? n.intValue() : 0;
        status.put("runningTasks", Math.max(running + delta, 0));
        ctx.db.execute(ctx.sql("spec-performance.node.updateStatus"),
                List.of(toJson(status), ctx.now(), "Machine", nodeId));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseStatus(Object json) {
        if (json == null) {
            return new LinkedHashMap<>();
        }
        try {
            return new ObjectMapper().readValue(json.toString(), Map.class);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private static String toJson(Map<String, Object> status) {
        try {
            return new ObjectMapper().writeValueAsString(status);
        } catch (Exception e) {
            return "{}";
        }
    }
}