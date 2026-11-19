package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MySQL 方言的真实集成测试（docs/26 DB-01、docs/16 §12）：起一个**真 MySQL**，
 * 让 JDBC 输出端往里落库，再用 SQL 对账——「落库成功」不等于「数据对」（坑 1），
 * 所以断言到列值与列类型。
 *
 * <p>**不引 testcontainers**：它的传递依赖树（junit4/jackson/jna…）在离线
 * 仓库里缺一大片，每排一个露一个新的，会挡住整个构建。改为测试内用
 * {@code docker} CLI 起容器（ProcessBuilder 结构化调用，非 shell 拼接）——
 * 镜像 {@code mysql:8.4} 本机已在、驱动在本地仓库，全程离线可跑。
 *
 * <p>Docker 不可用的机器上自动**跳过**（assumeTrue）——环境问题不该报成产品失败。
 * 容器 {@code --rm}，finally 里再显式 stop，双保险。
 */
class MysqlDialectIntegrationTest {

    private static final String IMAGE = "mysql:8.4";
    private static final String PASSWORD = "hermitix-seed";
    private static final String DATABASE = "hermitix-seed_test";
    private static final long READY_TIMEOUT_SECONDS = 90;

    private static void assumeDocker() {
        Assumptions.assumeTrue(dockerAvailable(), "本机 Docker 不可用，跳过 MySQL 方言集成测试");
    }

    private static boolean dockerAvailable() {
        try {
            Process probe = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                    .redirectErrorStream(true).start();
            return probe.waitFor(30, TimeUnit.SECONDS) && probe.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void jdbcSinkLandsGeneratedRowsInRealMysql(@TempDir Path dir) throws Exception {
        assumeDocker();
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);

        String containerId = dockerRun();
        String url = null;
        try {
            String hostPort = dockerPort(containerId);
            url = "jdbc:mysql://127.0.0.1:" + hostPort
                    + "/" + DATABASE
                    + "?allowPublicKeyRetrieval=true&useSSL=false&characterEncoding=utf8";
            waitReady(url);

            Path script = dir.resolve("客户.groovy");
            Files.writeString(script, """
                    dataset("客户") {
                        rows 5
                        field "custNo", type: "seq", prefix: "C", width: 4
                        field "name", type: "name"
                        field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
                        output "db", sink: "jdbc",
                            url: "%s",
                            user: "root", password: "%s",
                            driver: "com.mysql.cj.jdbc.Driver",
                            table: "customer", createTable: true
                    }
                    """.formatted(url, PASSWORD), StandardCharsets.UTF_8);

            WorkspaceConfig config = WorkspaceConfig.load(dir);
            ScriptDef def = config.apply(new ScriptLoader().load(script));
            new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                    .run(def, new RunOptions(Map.of(), 1L, dir.resolve("out"), null,
                            LocalDateTime.now(), script.toString(), null,
                            config.defaultEncoding()));

            verifyLanded(url);
        } finally {
            dockerStop(containerId);
        }
    }

    private void verifyLanded(String url) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, "root", PASSWORD);
             Statement statement = connection.createStatement()) {
            try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM customer")) {
                assertTrue(rs.next());
                assertEquals(5, rs.getInt(1), "5 行应全部落库");
            }
            try (ResultSet rs = statement.executeQuery(
                    "SELECT custNo, amount FROM customer ORDER BY custNo")) {
                assertTrue(rs.next());
                assertEquals("C0001", rs.getString("custNo"));
                double amount = rs.getDouble("amount");
                assertTrue(amount >= 100.0 && amount < 1000.0,
                        "金额应落在 [100,1000) 的数值列里：" + amount);
            }
            try (ResultSet rs = statement.executeQuery(
                    "SELECT DATA_TYPE FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'customer' "
                            + "AND COLUMN_NAME = 'amount'")) {
                assertTrue(rs.next());
                assertEquals("decimal",
                        rs.getString("DATA_TYPE").toLowerCase(java.util.Locale.ROOT),
                        "decimal 字段应落成 MySQL 的 DECIMAL 列");
            }
        }
    }

    private static String dockerRun() throws Exception {
        Process run = new ProcessBuilder("docker", "run", "-d", "--rm",
                "-e", "MYSQL_ROOT_PASSWORD=" + PASSWORD,
                "-e", "MYSQL_DATABASE=" + DATABASE,
                "-p", "3306", IMAGE)
                .redirectErrorStream(true).start();
        String output = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .trim();
        assertTrue(run.waitFor(60, TimeUnit.SECONDS), "docker run 超时");
        assertTrue(output.length() == 64, "docker run 应返回容器 ID，实际：" + output);
        return output;
    }

    private static String dockerPort(String containerId) throws Exception {
        // 形如 "0.0.0.0:32768" 或 "[::]:32768"——取冒号后的端口
        Process port = new ProcessBuilder("docker", "port", containerId, "3306")
                .redirectErrorStream(true).start();
        String output = new String(port.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .trim();
        assertTrue(port.waitFor(30, TimeUnit.SECONDS), "docker port 超时");
        assertTrue(output.contains(":"), "docker port 输出异常：" + output);
        return output.substring(output.lastIndexOf(':') + 1).trim();
    }

    private static void waitReady(String url) throws Exception {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_SECONDS * 1000;
        Exception last = null;
        while (System.currentTimeMillis() < deadline) {
            try (Connection ignored = DriverManager.getConnection(url, "root", PASSWORD)) {
                return;
            } catch (Exception e) {
                last = e;
                TimeUnit.SECONDS.sleep(2);
            }
        }
        throw new IllegalStateException("MySQL 容器 " + READY_TIMEOUT_SECONDS
                + " 秒内未就绪：" + last, last);
    }

    private static void dockerStop(String containerId) {
        try {
            new ProcessBuilder("docker", "stop", containerId)
                    .redirectErrorStream(true).start()
                    .waitFor(30, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // --rm 已保证退出即清理；stop 失败不影响测试结论
        }
    }
}