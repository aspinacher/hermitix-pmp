package com.bb_docs.hermitix.seed.service.exec;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 远程执行器（见 docs/30 §6）：把 {@link Task} 通过 HTTP 交给执行节点跑。
 *
 * <p>用 JDK 内置 {@link HttpClient}，不引任何 HTTP/RPC 框架（与
 * 「Web 后端不用 Spring」同一条决策，见 CLAUDE.md）。
 *
 * <p>失败一律转成 {@link TaskResult#failed} 而不是往上抛：控制节点对
 * 「任务失败」已有统一处理（看清是哪个产物、什么原因），抛异常只会让
 * 调用方分辨不出「这一个任务坏了」与「整个运行崩了」。
 */
public final class HttpExecutor implements Executor {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final String baseUrl;

    /** @param baseUrl 执行节点地址，如 {@code http://10.0.0.7:8081}（不带尾斜杠） */
    public HttpExecutor(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("执行节点地址不能为空");
        }
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public String baseUrl() {
        return baseUrl;
    }

    @Override
    public TaskResult execute(Task task) {
        String artifact = task.target().toString();
        URI uri = URI.create(baseUrl + "/api/exec");
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(uri)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .timeout(TIMEOUT)
                    .POST(HttpRequest.BodyPublishers.ofString(
                            TaskJson.toJson(task), StandardCharsets.UTF_8))
                    .build();
        } catch (RuntimeException e) {
            return TaskResult.failed(artifact, "构造请求失败（" + text(e) + "）");
        }

        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // 连不上/读断：把地址一起报出来，用户第一件事就是去 ping 它
            return TaskResult.failed(artifact, "无法连接执行节点 " + baseUrl + "：" + text(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return TaskResult.failed(artifact, "等待执行节点响应时被中断");
        }

        int status = response.statusCode();
        if (status != 200) {
            // 执行节点把病因写在 body 里（4xx/5xx 都带 error 字段），原样透传
            return TaskResult.failed(artifact, "执行节点返回 " + status + "：" + body(response));
        }
        try {
            return TaskJson.fromJsonResult(response.body());
        } catch (RuntimeException e) {
            return TaskResult.failed(artifact, "执行节点响应无法解析：" + text(e));
        }
    }

    /**
     * 把执行节点上的产物**流式落到本地**（见 docs/30 §8）。
     *
     * <p>{@link #fetch} 整块进堆，GB 级产物会把控制节点搞 OOM；
     * 这条走 {@code BodyHandlers.ofFile}，字节不经过 JVM 堆。
     *
     * @param remotePath 执行节点上的产物绝对路径
     * @param local      落到本地的目标路径
     * @return 实际写入字节数；失败（节点没有 / 连不上）返回 {@code -1}
     */
    public long fetchTo(String remotePath, java.nio.file.Path local) {
        URI uri;
        try {
            uri = URI.create(baseUrl + "/api/artifacts?file="
                    + java.net.URLEncoder.encode(remotePath, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return -1;
        }
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build();
        try {
            java.nio.file.Path parent = local.toAbsolutePath().getParent();
            if (parent != null) {
                java.nio.file.Files.createDirectories(parent);
            }
            // 先落临时文件再原子改名：半途掉线不会留下一个「看着完整」的残file
            java.nio.file.Path tmp = local.resolveSibling(
                    local.getFileName() + ".part-" + System.nanoTime());
            HttpResponse<java.nio.file.Path> response = client.send(request,
                    HttpResponse.BodyHandlers.ofFile(tmp));
            if (response.statusCode() != 200) {
                java.nio.file.Files.deleteIfExists(tmp);
                return -1;
            }
            java.nio.file.Files.move(tmp, local,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return java.nio.file.Files.size(local);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return -1;
        }
    }

    private static String text(Throwable e) {
        if (e.getMessage() == null || e.getMessage().isBlank()) {
            return e.getClass().getSimpleName();
        }
        return e.getMessage();
    }

    /**
     * 从执行节点取回产物内容（见 docs/30 §8）：控制节点不共享文件系统时用它补齐本地视图。
     *
     * <p>只对「执行节点自己写出过的路径」有效——它有白名单，别的路径返回 404。
     *
     * @param remotePath 执行节点上的产物绝对路径
     * @return 产物字节；节点上没有这个文件时返回 {@code null}（不抛异常，
     *         由调用方决定是重试还是判失败）
     *
     * <p><b>只适用于小产物</b>：整块进堆。大文件用 {@link #fetchTo}，它流式落盘。
     */
    public byte[] fetch(String remotePath) {
        URI uri;
        try {
            uri = URI.create(baseUrl + "/api/artifacts?file="
                    + java.net.URLEncoder.encode(remotePath, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return null;
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = client.send(request,
                    HttpResponse.BodyHandlers.ofByteArray());
            return response.statusCode() == 200 ? response.body() : null;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    private static String body(HttpResponse<String> response) {
        String b = response.body();
        return b == null || b.isBlank() ? "（无响应体）" : b.trim();
    }
}
