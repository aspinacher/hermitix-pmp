package com.bb_docs.hermitix.mock.server.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * 组级在途上限的**端到端**守卫（《平台公共/06》§2.2 的 {@code scriptMaxInflight}）。
 *
 * <p>单测（{@code GroupInflightLimitTest}）只验闸本身；这里验
 * **「transaction.yaml 的键 → 引擎归并 → 真的串行化」**这条链——那才是运维感知的行为。
 *
 * <p>做法：一个带 {@code scriptMaxInflight: 1} 的慢脚本组，两个请求同时打。
 * 闸生效 ⇒ 两个都 200、且**各自看到并发峰值 1**（被串行化）。
 * 已在真进程上用反向对照钉过：**去掉这个键，同样两个请求都看到峰值 2**。
 */
class GroupInflightEndToEndTest {

    @TempDir
    Path tempRoot;

    /** 慢脚本：@Field 让计数跨请求共享（同一脚本实例被所有请求复用），故能看出同时在跑几个。 */
    private static final String SLOW_GROOVY =
        "import groovy.transform.Field\n"
            + "@Field static java.util.concurrent.atomic.AtomicInteger running ="
            + " new java.util.concurrent.atomic.AtomicInteger(0)\n"
            + "@Field static java.util.concurrent.atomic.AtomicInteger peak ="
            + " new java.util.concurrent.atomic.AtomicInteger(0)\n"
            + "void execute(request, response) {\n"
            + "  int now = running.incrementAndGet()\n"
            + "  peak.accumulateAndGet(now, Math::max)\n"
            + "  long s = 0\n"
            + "  for (long i = 0; i < 40000000L; i++) { s += i }\n"
            + "  running.decrementAndGet()\n"
            + "  response.text(String.valueOf(peak.get()))\n"
            + "}\n";

    private void writeGroupZip(Path zipPath, boolean withQuota) throws IOException {
        String yaml = "method: GET\npath: /api/slow\nmain: main.groovy\nentry: execute\n"
            + (withQuota ? "scriptMaxInflight: 1\n" : "");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            z.putNextEntry(new ZipEntry("slow/transaction.yaml"));
            z.write(yaml.getBytes());
            z.putNextEntry(new ZipEntry("slow/main.groovy"));
            z.write(SLOW_GROOVY.getBytes());
            z.closeEntry();
        }
    }

    private void runBothAndAssertPeak(boolean withQuota) throws Exception {
        Path root = tempRoot.resolve(withQuota ? "on" : "off").resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        writeGroupZip(root.resolve("demo.zip"), withQuota);

        // scriptDir 在 application-httpServer.yaml 里**有值**，故系统属性会被忽略——
        // 必须走「外部覆盖文件」这条路（与真进程一致），见 ConfigLoader.OVERLAY_PROPERTY。
        Path overlay = root.resolve("overlay.yaml");
        overlay.getParent().getParent().toFile().mkdirs();
        String nl = String.valueOf((char) 10);
        Files.writeString(overlay,
            "hermitix:" + nl + "  httpServer:" + nl + "    scriptDir: " + root + nl);
        System.setProperty("hermitix.config.overlay", overlay.toString());
        try {
            int port = TestFixtures.freePort();
            HttpServerStarter starter = new HttpServerStarter(port);
            starter.start();
            // **显式 HTTP/1.1**：JDK HttpClient 默认 HTTP/2，会先发 h2c Upgrade 试探——
            // 挡板是纯 HTTP/1.1 服务端（无 h2c 支持），JDK 25 对该试探的处理与旧版不同
            // （表现为客户端等不到响应、服务端空转）。锁 1.1 才是与挡板契约一致的客户端行为。
            HttpClient client = HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/slow"))
                .GET().build();
            try {
                // 等端口听 + **路由注册完**：start() 异步、首扫也在后台线程。
                // 只看「端口在听」不够——那样会立刻打出 404（路由还没上），
                // 于是把「没等够」误判成「功能坏了」。故轮询到拿到非 404 为止。
                long end = System.currentTimeMillis() + 15_000;
                int code = 0;
                while (System.currentTimeMillis() < end) {
                    HttpResponse<String> warm = client.send(req, HttpResponse.BodyHandlers.ofString());
                    code = warm.statusCode();
                    if (code != 404) {
                        break;
                    }
                    Thread.sleep(100);
                }
                assertNotEquals(404, code, "路由应已注册（未命中 = 脚本目录/zip 结构不对，不是配额问题）");

                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    Callable<String> hit = () -> {
                        HttpResponse<String> r = client.send(req, HttpResponse.BodyHandlers.ofString());
                        assertEquals(200, r.statusCode(), "配额是「排队等」不是过载 ⇒ 不该 4xx/5xx");
                        return r.body();
                    };
                    Future<String> a = pool.submit(hit);
                    Future<String> b = pool.submit(hit);
                    String pa = a.get(), pb = b.get();
                    if (withQuota) {
                        assertEquals("1", pa, "配额 1 ⇒ 请求 A 只应看到并发峰值 1");
                        assertEquals("1", pb, "配额 1 ⇒ 请求 B 只应看到并发峰值 1");
                    } else {
                        // 反向对照：没这个键 ⇒ 两个请求真的并发（至少一个看到 2）
                        int peak = Math.max(Integer.parseInt(pa), Integer.parseInt(pb));
                        assertEquals(2, peak,
                            "**没有** scriptMaxInflight 时应真并发（峰值 2）——否则本测试的"
                                + "「配额 1 ⇒ 峰值 1」只是碰巧，没牙");
                    }
                } finally {
                    pool.shutdownNow();
                }
            } finally {
                starter.stop();
            }
        } finally {
            System.clearProperty("hermitix.config.overlay");
        }
    }

    private static boolean listening(int port) {
        try (var s = new ServerSocket(port)) {
            return false; // 能绑上 ⇒ 没在听
        } catch (IOException e) {
            return true;  // 绑不上 ⇒ 有人在听
        }
    }

    @Test
    @DisplayName("scriptMaxInflight: 1 ⇒ 同组两请求被串行化（各自峰值 1，且不 503）")
    void quotaSerializesSameGroup() throws Exception {
        runBothAndAssertPeak(true);
    }

    @Test
    @DisplayName("反向对照：不写该键 ⇒ 同组两请求真并发（峰值 2）")
    void withoutQuotaRunsConcurrently() throws Exception {
        runBothAndAssertPeak(false);
    }
}