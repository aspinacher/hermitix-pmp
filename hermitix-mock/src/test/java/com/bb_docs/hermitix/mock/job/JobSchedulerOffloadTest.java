package com.bb_docs.hermitix.mock.server.job;

import com.bb_docs.hermitix.mock.server.engine.job.JobGroovyScriptEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 任务执行**不占调度线程**（J-4，《挡板运行时/04》§7）：
 * 脚本从 `job-exec` 池跑，`job-fire`（调度线程）不被慢/死循环脚本拖住；且**跳过重叠触发**。
 */
class JobSchedulerOffloadTest {

    private static final String THREAD_PROP = "hermitix.test.jobThread";

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private JobGroovyScriptEngine engine;
    private JobScheduler scheduler;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("jobServer");
        Files.createDirectories(scriptRoot);
        writeBlockingJobZip();
        engine = new JobGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) {
            scheduler.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
        System.clearProperty(THREAD_PROP);
    }

    @Test
    @DisplayName("慢任务在 job-exec 线程执行（不占 job-fire），且重叠触发被跳过")
    void slowJobRunsOffSchedulerThreadAndSkipsOverlap() throws Exception {
        scheduler = new JobScheduler(engine, new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"));
        scheduler.rebuildIfChanged();

        // 首次触发 ≈ 立即；脚本 sleep 2.5s。1.8s 时：跑着第 1 次，第 2/3 次触发被跳过。
        Thread.sleep(1800);

        String thread = System.getProperty(THREAD_PROP);
        assertNotNull(thread, "任务应已触发");
        assertTrue(thread.startsWith("job-exec"),
            "慢任务应在 job-exec 池执行，而非占调度线程（实际: " + thread + "）");
        assertFalse(thread.startsWith("job-fire"), "不应在调度线程上跑脚本");

        int fires = fireCount();
        assertEquals(1, fires, "上一次未结束时应跳过后续触发（防重叠），实际触发 " + fires + " 次");
    }

    @Test
    @DisplayName("线程数可配（J-3）：以 threads=1 构造仍能调度执行")
    void configurableThreadCount() throws Exception {
        scheduler = new JobScheduler(engine,
            new com.bb_docs.hermitix.mock.server.base.Metrics("jobServer", "test", "0"), 1);
        scheduler.rebuildIfChanged();
        Thread.sleep(1200);   // 首次触发 ≈ 立即

        String thread = System.getProperty(THREAD_PROP);
        assertNotNull(thread, "以 threads=1 构造也应正常触发执行");
        assertTrue(thread.startsWith("job-exec"), "执行应在 job-exec 池，实际: " + thread);
    }

    private int fireCount() {
        List<Map<String, Object>> states = scheduler.jobStates();
        assertFalse(states.isEmpty(), "应有任务状态");
        return ((Number) states.get(0).get("fireCount")).intValue();
    }

    /** 每 1 秒触发、但每次 sleep 2.5 秒的任务（模拟慢/卡住的脚本）。 */
    private void writeBlockingJobZip() throws IOException {
        Path zip = scriptRoot.resolve("blk.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "blk/transaction.yaml",
                "main: main.groovy\nentry: execute\nschedule:\n  fixedRate: 1\n  enabled: true\n");
            entry(zos, "blk/main.groovy",
                "void execute(request, response) {\n"
                    + "  System.setProperty('" + THREAD_PROP + "', Thread.currentThread().getName())\n"
                    + "  Thread.sleep(2500)\n"
                    + "  response.setPayloadText('done')\n"
                    + "}\n");
        }
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
