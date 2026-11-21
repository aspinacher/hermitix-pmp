package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.bb_docs.hermitix.orbit.auth.sso.SamlTestSupport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件全量黑盒集成 · **补充用例**（基座见 {@link ApiIntegrationBase}）：日历日程编辑、执行记录按迭代归属等。
 * 单文件 ≤ 500 行，主用例类放不下时把新流放这里。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationExtraTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void calendarScheduleFlow() throws Exception {
        // 日程：建 → 全量改（含农历 / 纪念 / 倒计时 扩展字段）→ 校验必填 → 不存在 1004 → 删
        long schedule = create("POST", F + "/schedules", map("title", "集成日程", "startDate", "2026-10-20"));
        assertOk("PUT", F + "/schedules/" + schedule,
                map("title", "集成日程-改", "startDate", "2026-10-21", "endDate", "2026-10-22",
                        "lunar", true, "lunarMd", "08-23", "countdown", true, "note", "备注",
                        "color", "#ffffff", "annual", true));
        assertEquals(1001, json(send("PUT", F + "/schedules/" + schedule,
                map("startDate", "2026-10-21"))).get("code"));                                   // 缺标题
        assertEquals(1001, json(send("PUT", F + "/schedules/" + schedule,
                map("title", "x", "startDate", "2026-10-21", "lunar", true))).get("code"));      // 农历缺月日
        assertEquals(1004, json(send("DELETE", F + "/schedules/999999", null)).get("code"));
        assertOk("DELETE", F + "/schedules/" + schedule, null);
    }

    @Test
    void perfExecutionIterationFlow() throws Exception {
        // 执行记录按迭代归属：建执行 → 归入迭代 → 清除归属 → 参数校验
        long iteration = create("POST", "/api/v1/projects/pay/iterations", map("name", "执行归属迭代"));
        long scenario = create("POST", F + "/scenarios", map("name", "归属场景"));
        HttpResponse<String> started = send("POST", F + "/scenarios/" + scenario + "/start", map("parallel", true));
        long execution = ((Number) ((Map<?, ?>) json(started).get("data")).get("id")).longValue();

        assertOk("POST", F + "/executions/iteration",
                map("executionIds", List.of(execution), "iterationId", iteration));
        assertOk("POST", F + "/executions/iteration", map("executionIds", List.of(execution)));  // 清除归属
        assertEquals(1001, json(send("POST", F + "/executions/iteration",
                map("executionIds", List.of()))).get("code"));                                   // 空列表
        assertEquals(1004, json(send("POST", F + "/executions/iteration",
                map("executionIds", List.of(execution), "iterationId", 999999))).get("code"));   // 迭代不存在

        assertOk("DELETE", F + "/scenarios/" + scenario, null);
        assertOk("DELETE", "/api/v1/projects/pay/iterations/" + iteration, null);
    }

    @Test
    void opsArtifactFlows() throws Exception {
        // 制品：**登录态**的制品接口全在制品库插件（S-226：运维制品合并进制品库，
        // ops 那层壳删了——它绕过全部校验，同一张表上两种写入标准）。
        // **匿名**下载口仍在 ops（`/api/v1/public/artifacts/{token}`）——内置动作模板写死了它，
        // 目标机上正在跑的编排靠它拉包，一个字都不能改。
        byte[] body = "hello artifact".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        HttpResponse<String> up = sendMultipart("/api/v1/artifacts", "note.txt", body, map("name", "集成制品", "category", "OTHER"));
        assertEquals(0, json(up).get("code"));
        Map<?, ?> upData = (Map<?, ?>) json(up).get("data");
        long artifact = ((Number) upData.get("id")).longValue();
        // S-92b：上传即发匿名下载令牌（32 位十六进制）
        String token32 = String.valueOf(upData.get("downloadToken"));
        assertTrue(token32.matches("[0-9a-f]{32}"), "上传应回 downloadToken，实际：" + token32);
        assertOk("GET", "/api/v1/artifacts", null);
        // 下载口回的是**原始字节**（`RawBytes`，不套 JSON 信封）——故不能用 assertOk（它解 JSON）
        HttpRequest dl = HttpRequest.newBuilder(URI.create(base + "/api/v1/artifacts/" + artifact + "/download"))
                .GET().header("Authorization", "Bearer " + token).build();
        HttpResponse<byte[]> dlResp = http.send(dl, HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, dlResp.statusCode());
        assertTrue(java.util.Arrays.equals(body, dlResp.body()), "制品下载应回原始字节");
        assertEquals(1004, json(send("GET", "/api/v1/artifacts/999999/download", null)).get("code"));

        // **单体读**（`GET /artifacts/{id}`）——挡板「部署」按 id 取匿名令牌用；
        // S-195 补上后随 S-226 搬进制品库插件。
        Map<?, ?> detail = (Map<?, ?>) json(send("GET", "/api/v1/artifacts/" + artifact, null)).get("data");
        assertEquals(token32, String.valueOf(detail.get("downloadToken")), "单体读应带回匿名下载令牌");
        assertFalse(detail.containsKey("storeKey"), "单体读不下发存储键（内部信息）");
        assertEquals(1004, json(send("GET", "/api/v1/artifacts/999999", null)).get("code"));

        // S-92b：公共下载口——**不带 Authorization**，原始字节原样回（不套 JSON 信封）
        HttpRequest raw = HttpRequest.newBuilder(URI.create(base + "/api/v1/public/artifacts/" + token32)).GET().build();
        HttpResponse<byte[]> rawResp = http.send(raw, HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, rawResp.statusCode());
        assertTrue(java.util.Arrays.equals(body, rawResp.body()), "公共下载应回原始字节");
        assertEquals("text/plain", rawResp.headers().firstValue("Content-Type").orElse(""));

        // 令牌非法形态（非 32 位十六进制）→ 1001；胡编令牌 → 1004
        assertEquals(1001, json(send("GET", "/api/v1/public/artifacts/zz", null)).get("code"));
        assertEquals(1004, json(send("GET", "/api/v1/public/artifacts/"
                + "0123456789abcdef0123456789abcdef", null)).get("code"));

        assertOk("DELETE", "/api/v1/artifacts/" + artifact, null);
        // 删除后公共口也失效
        assertEquals(1004, json(send("GET", "/api/v1/public/artifacts/" + token32, null)).get("code"));
    }

    @Test
    void opsBuiltinActionsSeedOnce() throws Exception {
        // S-92b / S-94：内置动作**按名幂等**种入——进程式（部署/停止）+ 容器式（部署/停止）+ 下发，共五条；再读不重复
        assertOk("GET", "/api/v1/ops/resources/actiontemplates", null);
        java.util.List<Map<String, Object>> actions = dataList(send("GET", "/api/v1/ops/resources/actiontemplates", null));
        java.util.Set<String> builtins = java.util.Set.of(
                "挡板部署", "挡板停止", "挡板下发", "挡板部署(容器)", "挡板停止(容器)");
        long seeds = actions.stream().filter(row -> builtins.contains(row.get("name"))).count();
        assertEquals(5, seeds, "五条内置动作应各就一条（按名幂等不重复）");
        // 模板是数据：命令里应含 {占位}（编排步骤渲染）
        for (Map<String, Object> row : actions) {
            String name = String.valueOf(row.get("name"));
            // S-309 R5-2：命令在 spec JSON 串里——解析后取 command
            String command = "";
            if (row.get("spec") instanceof String specJson) {
                try {
                    command = String.valueOf(new com.fasterxml.jackson.databind.ObjectMapper()
                            .readTree(specJson).path("command").asText(""));
                } catch (Exception ignored) {
                }
            }
            if ("挡板部署".equals(name)) {
                assertTrue(command.contains("{workDir}") && command.contains("{token}")
                                && command.contains("$PLATFORM_URL"),
                        "进程式部署模板应带 workDir/token 占位且用 $PLATFORM_URL 拉包");
            }
            if ("挡板部署(容器)".equals(name)) {
                assertTrue(command.contains("docker run") && command.contains("{image}"),
                        "容器式部署模板应走 docker run 且带 image 占位");
            }
            if ("挡板下发".equals(name)) {
                assertTrue(command.contains("{zipBase64}"), "下发模板应带 zipBase64 占位");
            }
        }
    }

    @Test
    void mockInstanceStatusWriteback() throws Exception {
        // S-92b：实例状态写回口——只认三个合法值；非法 1001；实例不存在 1004
        Map<String, Object> created = data(send("POST", "/api/v1/mock-instances",
                map("name", "状态回写实例", "httpPort", 11910, "nodeId", 1)));
        long id = ((Number) created.get("id")).longValue();
        assertOk("POST", "/api/v1/mock-instances/" + id + "/status", map("status", "RUNNING"));
        assertEquals("RUNNING", data(send("GET", "/api/v1/mock-instances/" + id, null)).get("status"));
        assertOk("POST", "/api/v1/mock-instances/" + id + "/status", map("status", "STOPPED"));
        assertEquals("STOPPED", data(send("GET", "/api/v1/mock-instances/" + id, null)).get("status"));
        assertEquals(1001, json(send("POST", "/api/v1/mock-instances/" + id + "/status",
                map("status", "ZOMBIE"))).get("code"));
        assertEquals(1004, json(send("POST", "/api/v1/mock-instances/999999/status",
                map("status", "RUNNING"))).get("code"));
        assertOk("DELETE", "/api/v1/mock-instances/" + id, null);
    }

    @Test
    void menuConfigOverrides() throws Exception {
        // 菜单配置：全量覆盖（含子菜单）→ 读回 → 恢复默认
        assertOk("GET", "/api/v1/menu-config", null);
        String body = "[{\"key\":\"board\",\"title\":\"看板-改\",\"icon\":\"appstore\",\"order\":5,\"visible\":false,"
                + "\"children\":[{\"key\":\"board.lanes\",\"title\":\"阶段\",\"order\":1,\"visible\":true}]}]";
        assertEquals(0, json(sendJson("PUT", "/api/v1/menu-config", body)).get("code"));
        assertOk("GET", "/api/v1/menu-config", null);
        assertOk("POST", "/api/v1/menu-config/reset", map());
    }

    @Test
    void ssoSamlAcsSuccess() throws Exception {
        // SAML ACS（HTTP-POST 回包）：真签名断言 → 验签通过 → 铸令牌回跳前端
        SamlTestSupport.Keys keys = SamlTestSupport.generateKeys(TestTemp.dir("saml-acs"));
        long provider = create("POST", "/api/v1/login-providers", map("type", "SAML", "name", "集成SAML成功",
                "enabled", true, "samlIdpSsoUrl", "https://idp.example.com/sso", "samlSpEntityId", "sp-entity",
                "samlIdpCert", keys.certPem(), "autoCreate", true));

        String response = SamlTestSupport.signedResponse("sp-entity", Instant.now().plusSeconds(600),
                "acs-user", "acs@x.com", "acsuser", keys.key());
        String form = "SAMLResponse=" + URLEncoder.encode(response, StandardCharsets.UTF_8);
        HttpResponse<String> acs = sendForm("POST", "/api/v1/auth/sso/" + provider + "/saml", form);
        assertEquals(302, acs.statusCode());
        assertTrue(acs.headers().firstValue("Location").orElse("").contains("token="), "断言有效应铸令牌回跳");

        assertOk("DELETE", "/api/v1/login-providers/" + provider, null);
    }

    @Test
    void kernelErrorBranches() throws Exception {
        // 接口不存在 → 404；未认证 → 401；项目不存在 → 1004（ProjectResolver 提前报错）
        assertEquals(404, send("GET", "/api/v1/no-such-endpoint", null).statusCode());
        assertEquals(401, sendAnon("GET", "/api/v1/users").statusCode());
        assertEquals(1004, json(send("GET", "/api/v1/projects/no-such-project/functional/cases", null)).get("code"));

        // 被测系统：空名 1001 / 非法标识 1001 / 重名 1005 / 详情不存在 1004 / 关键词分页
        assertEquals(1001, json(send("POST", "/api/v1/systems", map("name", " ", "code", "x1"))).get("code"));
        assertEquals(1001, json(send("POST", "/api/v1/systems", map("name", "系统", "code", "bad code"))).get("code"));
        assertEquals(1005, json(send("POST", "/api/v1/systems", map("name", "系统", "code", "it-sys"))).get("code"));
        assertEquals(1004, json(send("GET", "/api/v1/systems/no-such", null)).get("code"));
        assertOk("GET", "/api/v1/systems?keyword=IT", null);

        // 项目：重名 slug → 1005；不存在 → 1004
        assertEquals(1005, json(send("POST", "/api/v1/projects",
                map("name", "重复", "slug", "pay", "systemCode", "it-sys", "visibility", "PUBLIC"))).get("code"));
        assertEquals(1004, json(send("GET", "/api/v1/projects/no-such-project", null)).get("code"));
    }

    @Test
    void perfPoolSchedulingFlow() throws Exception {
        long nodeA = create("POST", "/api/v1/nodes", map("name", "池节点A", "concurrency", 2));
        long nodeB = create("POST", "/api/v1/nodes", map("name", "池节点B", "concurrency", 2));
        assertOk("POST", "/api/v1/nodes/" + nodeA + "/online", map());
        assertOk("POST", "/api/v1/nodes/" + nodeB + "/online", map());

        // LEAST_BUSY 池：场景绑定池 → 池内节点领取
        // S-245：池合并（S-215/P5b）后池走 ops 单源（domains=[PERF] + nodeIds）
        long leastBusy = create("POST", "/api/v1/ops/pools", map("name", "集成最闲池",
                "domains", List.of("PERF"), "mode", "DIRECT", "strategy", "LEAST_BUSY",
                "nodeIds", List.of(nodeA, nodeB)));
        long scenario1 = create("POST", F + "/scenarios", map("name", "集成池场景1"));
        assertEquals(1004, json(send("PUT", F + "/scenarios/" + scenario1 + "/run-config",
                map("mode", "SINGLE", "poolId", 999999))).get("code"));              // 池不存在
        assertOk("PUT", F + "/scenarios/" + scenario1 + "/run-config", map("mode", "SINGLE", "poolId", leastBusy));
        assertOk("POST", F + "/scenarios/" + scenario1 + "/start", map("parallel", true));
        assertEquals(0, json(send("POST", "/api/v1/executions/claim", map("nodeId", nodeA))).get("code"));

        // EXCLUSIVE 池：A 已在跑 → B 领取被策略挡下（claimed=false + 说明）
        long exclusive = create("POST", "/api/v1/ops/pools", map("name", "集成独占池",
                "domains", List.of("PERF"), "mode", "DIRECT", "strategy", "EXCLUSIVE",
                "nodeIds", List.of(nodeA, nodeB)));
        long scenario2 = create("POST", F + "/scenarios", map("name", "集成池场景2"));
        assertOk("PUT", F + "/scenarios/" + scenario2 + "/run-config", map("mode", "SINGLE", "poolId", exclusive));
        assertOk("POST", F + "/scenarios/" + scenario2 + "/start", map("parallel", true));
        Map<String, Object> denied = data(send("POST", "/api/v1/executions/claim", map("nodeId", nodeB)));
        assertTrue(Boolean.FALSE.equals(denied.get("claimed")) || denied.get("reason") != null,
                "独占池下无资格节点不应领到任务：" + denied);

        // 清理：先解引用（run-config 置空），再删池（「在用」反查挂钩 pool_ref 行，S-234 P6）
        for (long sid : List.of(scenario1, scenario2)) {
            assertOk("PUT", F + "/scenarios/" + sid + "/run-config", map("poolId", null));
        }
        assertOk("DELETE", F + "/scenarios/" + scenario1, null);
        assertOk("DELETE", F + "/scenarios/" + scenario2, null);
        assertOk("DELETE", "/api/v1/ops/pools/" + leastBusy, null);
        assertOk("DELETE", "/api/v1/ops/pools/" + exclusive, null);
    }

    @Test
    void perfClaimBranches() throws Exception {
        // 节点不存在 1004 / 未在线 1005 / 在线但无任务 claimed=false
        assertEquals(1004, json(send("POST", "/api/v1/executions/claim", map("nodeId", 999999))).get("code"));
        long offline = create("POST", "/api/v1/nodes", map("name", "未在线节点", "concurrency", 1));
        assertEquals(1005, json(send("POST", "/api/v1/executions/claim", map("nodeId", offline))).get("code"));
        assertOk("POST", "/api/v1/nodes/" + offline + "/online", map());
        assertEquals(Boolean.FALSE, data(send("POST", "/api/v1/executions/claim", map("nodeId", offline)))
                .get("claimed"));

        // 并发已满：并发 1 的节点领一条后再领 → claimed=false（reason 提示并发）
        long busy = create("POST", "/api/v1/nodes", map("name", "满并发节点", "concurrency", 1));
        assertOk("POST", "/api/v1/nodes/" + busy + "/online", map());
        long scenario = create("POST", F + "/scenarios", map("name", "并发场景"));
        assertOk("POST", F + "/scenarios/" + scenario + "/start", map("parallel", true));
        assertEquals(Boolean.TRUE, data(send("POST", "/api/v1/executions/claim", map("nodeId", busy))).get("claimed"));
        Map<String, Object> full = data(send("POST", "/api/v1/executions/claim", map("nodeId", busy)));
        assertEquals(Boolean.FALSE, full.get("claimed"));
        assertTrue(String.valueOf(full.get("reason")).contains("并发"), "满并发应提示并发：" + full);

        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    void perfScenarioConfigFlows() throws Exception {
        long scenario = create("POST", F + "/scenarios", map("name", "集成高级配置场景"));
        // 高级配置：超时/响应码 + 域名绑定 + 变量（三类）+ 结果输出（口令外置 env:）+ 引擎版本
        assertOk("PUT", F + "/scenarios/" + scenario + "/advanced", map(
                "settings", map("logLevel", "DEBUG", "connectTimeoutMs", 5000, "responseTimeoutMs", 10000,
                        "aggregateSec", 30, "responseCodes", "200,302"),
                "domains", List.of(map("domain", "api.example.com", "ip", "1.2.3.4", "enabled", true)),
                "csvDataSets", List.of(),
                "variables", map("ENV", List.of(map("name", "HOST", "value", "x")),
                        "JMETER", List.of(map("name", "prop", "value", "1")), "SYSTEM", List.of()),
                "resultSink", map("enabled", true, "sinkType", "INFLUXDB", "endpoint", "http://influx:8086",
                        "target", "perf", "username", "u", "secretEnv", "PERF_SINK_SECRET",
                        "table", "perf_sample", "batchSize", 200),
                "engine", map("jmeter", "apache-jmeter-5.6", "jdk", "jdk-17")));
        // 再存：口令回传掩码 → 保留原值；sinkType 非法 → 回落 MYSQL
        assertOk("PUT", F + "/scenarios/" + scenario + "/advanced", map(
                "settings", map("logLevel", "ERROR"),
                "resultSink", map("enabled", true, "sinkType", "NOPE", "secret", "******")));
        assertOk("GET", F + "/scenarios/" + scenario + "/advanced", null);

        // 线程组压力：完整字段 + 扩展（步长 / RPS / 分配策略）；空组名跳过、非法 mode 回落
        assertOk("PUT", F + "/scenarios/" + scenario + "/group-pressures", map("items", List.of(
                map("groupName", "组1", "users", 10, "mode", "DURATION", "durationSec", 60, "rampUpSec", 5,
                        "delaySec", 1, "onError", "STOP_THREAD", "stepSec", 10, "rpsEnabled", true,
                        "rpsLimit", 50, "allocStrategy", "EVEN"),
                map("groupName", " ", "mode", "NOPE"))));

        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    void reportManageFlow() throws Exception {
        // 场景 → 触发执行 → 回传报表（落一条 report 行）→ 列表 → 详情 → 归档 → 删除 → 不存在 1004
        long scenario = create("POST", F + "/scenarios", map("name", "集成报告场景"));
        HttpResponse<String> started = send("POST", F + "/scenarios/" + scenario + "/start", map("parallel", true));
        long execution = ((Number) ((Map<?, ?>) json(started).get("data")).get("id")).longValue();
        assertOk("POST", F + "/executions/" + execution + "/report", map(
                "status", "DONE", "startTime", "2026-10-15 10:00:00", "endTime", "2026-10-15 10:01:00",
                "durationMs", 60000,
                "metrics", map("totalSamples", 10, "errorRate", 0.0, "avgRt", 100.0, "avgTps", 1.0, "p95", 200),
                "samplers", List.of(map("name", "GET /x", "samples", 10, "errors", 0,
                        "avgRt", 100.0, "p95", 200.0, "tps", 1.0)),
                "errors", List.of(), "series", List.of(map("t", 1000, "tps", 1.0)), "bucketMs", 1000));

        // 压测完成回传 → 报告中心**自动产出**一行（订阅 perf.execution.changed）
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> reports = (List<Map<String, Object>>) data(send("GET", F + "/reports", null))
                .get("list");
        assertFalse(reports.isEmpty(), "压测完成回传后报告中心应有报告：" + reports);
        Map<String, Object> report = reports.get(0);
        assertEquals("PERF", report.get("triggerType"));
        assertEquals(10L, ((Number) report.get("total")).longValue());
        assertEquals(10L, ((Number) report.get("passed")).longValue());
        assertEquals(0L, ((Number) report.get("failed")).longValue());
        long reportId = ((Number) report.get("id")).longValue();
        assertOk("GET", F + "/reports/" + reportId, null);
        assertOk("POST", F + "/reports/" + reportId + "/archive", map());
        assertOk("DELETE", F + "/reports/" + reportId, null);
        assertEquals(1004, json(send("DELETE", F + "/reports/999999", null)).get("code"));

        // 同一「完成」事件也进了**发起人**（admin）的站内消息（S-206 第二批：执行完成 → 站内消息）
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> inbox = (List<Map<String, Object>>) data(
                send("GET", "/api/v1/me/messages?filter=all&pageSize=20", null)).get("list");
        assertTrue(inbox.stream().anyMatch(m -> "execution.finished".equals(m.get("category"))
                        && String.valueOf(m.get("targetId")).equals(String.valueOf(execution))),
                "执行完成应进执行人的站内消息：" + inbox);
        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    void boardMentionNotifiesMentionedUser() throws Exception {
        // S-206 第三批：评论里 @ 到人 → 被 @ 的人收到站内消息（board.mention → 通知插件 → NotifyKit）。
        // 用户名带连字符，顺带钉住「词法要覆盖合法用户名」（S-207）。
        long mentioned = create("POST", "/api/v1/users", map("username", "it-mentioned",
                "password", "It@123456", "nickname", "被提及者", "roles", List.of()));
        String bearer = (String) data(sendAs("POST", "/api/v1/auth/login", null,
                map("username", "it-mentioned", "password", "It@123456"))).get("accessToken");
        long lane = create("POST", F + "/lanes", map("name", "提及泳道"));
        long todo = create("POST", F + "/todos", map("laneId", lane, "title", "提及卡片"));
        assertOk("POST", F + "/todos/" + todo + "/comments", map("content", "看一下 @it-mentioned"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> inbox = (List<Map<String, Object>>) data(
                sendAs("GET", "/api/v1/me/messages?filter=all&pageSize=20", bearer, null)).get("list");
        assertTrue(inbox.stream().anyMatch(m -> "board.mentioned".equals(m.get("category"))
                        && String.valueOf(m.get("targetId")).equals(String.valueOf(todo))),
                "被 @ 的人应收到站内消息：" + inbox);
        // 不删该用户：站内消息还引用着它（本类用独立临时库，重启即无）
        assertTrue(mentioned > 0, "用户创建应返回 id");
    }

    @Test
    void tenancyProjectBranches() throws Exception {
        // 系统下还有项目 → 不能删（1006）
        assertEquals(1006, json(send("DELETE", "/api/v1/systems/it-sys", null)).get("code"));
        // 项目创建校验：空名 / 非法标识 / 非法可见性 → 1001
        assertEquals(1001, json(send("POST", "/api/v1/projects",
                map("name", " ", "systemCode", "it-sys"))).get("code"));
        assertEquals(1001, json(send("POST", "/api/v1/projects",
                map("name", "x", "slug", "bad slug", "systemCode", "it-sys"))).get("code"));
        assertEquals(1001, json(send("POST", "/api/v1/projects",
                map("name", "x", "slug", "pvis", "systemCode", "it-sys", "visibility", "NOPE"))).get("code"));
        // 列表过滤：关键词 / 可见性
        assertOk("GET", "/api/v1/projects?keyword=pay", null);
        assertOk("GET", "/api/v1/projects?visibility=PUBLIC", null);
        // 项目更新校验：空名 → 1001
        assertEquals(1001, json(send("PUT", "/api/v1/projects/pay", map("name", " "))).get("code"));
    }

    @Test
    void ssoProviderBranches() throws Exception {
        // 建非法：缺类型名 → 1001；缺名称 → 1001
        assertEquals(1001, json(send("POST", "/api/v1/login-providers", map("name", "无类型"))).get("code"));
        assertEquals(1001, json(send("POST", "/api/v1/login-providers", map("type", "OIDC"))).get("code"));
        assertOk("GET", "/api/v1/login-providers", null);
        // 自检不存在的登录方式 → 1004
        assertEquals(1004, json(send("POST", "/api/v1/login-providers/999999/test", map())).get("code"));
    }

    @Test
    void ssoCallbackFailureBranches() throws Exception {
        // IdP 桩：/token 失败（非 200）、/userinfo 失败（非 JSON）
        HttpServer idp = HttpServer.create(new InetSocketAddress(0), 0);
        idp.createContext("/token", exchange -> respond(exchange, 500, "boom"));
        idp.createContext("/userinfo", exchange -> respond(exchange, 200, "not json"));
        idp.start();
        try {
            String host = "http://127.0.0.1:" + idp.getAddress().getPort();
            long provider = create("POST", "/api/v1/login-providers", map("type", "OIDC", "name", "集成OIDC失败",
                    "enabled", true, "clientId", "cid", "clientSecret", "cs",
                    "authorizeUrl", host + "/authorize", "tokenUrl", host + "/token",
                    "userinfoUrl", host + "/userinfo", "scopes", "openid email"));

            // 换令牌失败 → 302 错误回跳（tokenUrl 非 2xx → 换令牌失败）
            HttpResponse<String> callback = callbackWithState(provider);
            assertEquals(302, callback.statusCode());
            assertTrue(callback.headers().firstValue("Location").orElse("").contains("error="));

            assertOk("DELETE", "/api/v1/login-providers/" + provider, null);
        } finally {
            idp.stop(0);
        }
    }

    /** 从 authorize 的 302 Location 里取签名 state，带回回调。 */
    private HttpResponse<String> callbackWithState(long provider) throws Exception {
        HttpResponse<String> authorize = send("GET", "/api/v1/auth/sso/" + provider + "/authorize", null);
        Matcher matcher = Pattern.compile("state=([^&]+)").matcher(
                authorize.headers().firstValue("Location").orElse(""));
        assertTrue(matcher.find(), "authorize 应带 state");
        String state = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
        return send("GET", "/api/v1/auth/sso/" + provider + "/callback?code=X&state=" + state, null);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void healthAndStaticEdges() throws Exception {
        // 健康检查 / 指标：匿名放行
        assertEquals(200, sendAnon("GET", "/health").statusCode());
        assertTrue(sendAnon("GET", "/api/v1/system/metrics").statusCode() < 500);
        // 非接口路径 → 静态资源 / SPA 回退（无匹配也不该 500）
        assertTrue(sendAnon("GET", "/some/spa/route").statusCode() < 500);
        assertTrue(sendAnon("GET", "/assets/nonexistent.js").statusCode() < 500);
    }
}
