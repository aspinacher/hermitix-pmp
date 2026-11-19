package com.bb_docs.hermitix.orbit.common;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

/**
 * **构建指纹**：本进程跑的是哪一份产物。
 *
 * <p>获取方式：进程启动时对自己的**代码来源**（{@code ProtectionDomain} 的 {@code CodeSource}）
 * 算一次 sha256 并缓存。容器里跑的就是 {@code COPY target/hermitix-orbit.jar /app/app.jar} 那一份，
 * 所以它与宿主 {@code target/hermitix-orbit.jar} 的 sha256 **逐字节相同**——这个等式就是
 * 「镜像是不是用刚构建的产物做的」的判据。</p>
 *
 * <p><b>为什么要有它</b>：出过一次「部署命令报『部署完成』、容器里却跑着几小时前的旧 jar」——
 * 改了前端/后端，界面上毫无变化，日志却一切正常。这类「看起来成功、其实用旧货」的失败最难查
 * （现象与原因隔了一层镜像）。让容器**自报指纹**、部署侧与宿主产物核对，不一致直接失败，
 * 就把这种静默失败变成了一条明确报错。</p>
 *
 * <p>开发 / 测试态代码来源是**目录**（{@code target/classes}），没有「一份 jar」可言，
 * 此时返回 {@code null}——调用方据此**跳过**核对，而不是判失败。</p>
 *
 * @author aspinacher
 * @since 2026-10-18
 */
public final class BuildInfo {

    /** 只算一次（首问时算，之后复用）。 */
    private static volatile String cached;
    private static volatile boolean computed;

    private BuildInfo() {
    }

    /** 运行中产物的 sha256（十六进制小写）；非 jar 形态（开发 / 测试态）返回 {@code null}。 */
    public static String jarSha256() {
        if (!computed) {
            synchronized (BuildInfo.class) {
                if (!computed) {
                    cached = compute();
                    computed = true;
                }
            }
        }
        return cached;
    }

    private static String compute() {
        try {
            var source = BuildInfo.class.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            Path path = Path.of(source.getLocation().toURI());
            if (!Files.isRegularFile(path)) {
                return null;   // 目录：开发 / 测试态，没有「一份 jar」
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception error) {
            // 指纹只是核对手段，取不到就返回 null（调用方跳过核对），不该影响启动
            return null;
        }
    }
}
