package com.bb_docs.hermitix.mock.server.war;

import org.apache.catalina.startup.Tomcat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内嵌 Tomcat war 运行器：把第三方交付的 war 包按类库方式加载为挡板。
 *
 * <p>每个 war 一个独立内嵌 Tomcat 实例、独立端口（ROOT context），
 * war 应用本身即挡板应答（对端系统的旧版/演示包直接当挡板跑）。
 *
 * <p>端口来源：配置 {@code hermitix.warServer.ports.{warName}}，
 * 未配置时默认从 {@code basePort}（18000）顺序自增。
 *
 * <p>热加载：周期扫描 war 文件 mtime，变更时重启对应实例（对齐交易组热加载体验）。
 */
public class EmbeddedWarRunner {

    private static final Logger log = LoggerFactory.getLogger(EmbeddedWarRunner.class);

    /** 单个 war 的运行实例。 */
    private static class WarInstance {
        final String name;
        final Path warFile;
        final int port;
        Tomcat tomcat;
        Path baseDir;
        long deployedMtime;
        long deployedSize;

        WarInstance(String name, Path warFile, int port) {
            this.name = name;
            this.warFile = warFile;
            this.port = port;
        }
    }

    private final Path warsDir;
    private final Map<String, Integer> configuredPorts;
    private final Map<String, WarInstance> running = new ConcurrentHashMap<>();
    /** 端口分配（配置优先 / 已分配复用 / basePort 自增跳过占用）——见 {@link WarPortAllocator}。 */
    private final WarPortAllocator portAllocator;
    /** war 名 -> 部署失败/跳过的那个 mtime：同一份内容不再每轮重试（改了文件才重试）。 */
    private final Map<String, Long> failedMtimes = new ConcurrentHashMap<>();
    /** war 名 -> **实际文件路径**：判断「文件是否已消失」用它（不能拼 name+".war"，会漏掉 `.WAR` 等大小写差异）。 */
    private final Map<String, Path> warPaths = new ConcurrentHashMap<>();
    /** 手动停止的 war：name -> 停止时的端口。热扫描**不自动拉起**（对齐 TCP 端口管理）；
     *  端口槽不释放——startWar 复用原端口，端口随 war 名稳定（W-2）。 */
    private final Map<String, Integer> manualStopped = new ConcurrentHashMap<>();

    public EmbeddedWarRunner(Path warsDir, int basePort, Map<String, Integer> configuredPorts) {
        this.warsDir = warsDir.toAbsolutePath().normalize();
        this.configuredPorts = configuredPorts != null ? configuredPorts : Map.of();
        this.portAllocator = new WarPortAllocator(basePort, this.configuredPorts);
        // 配置端口重复：后部署者会绑不上（start 抛异常）——提前告警，别等运行期才暴露
        Map<Integer, List<String>> byPort = new HashMap<>();
        this.configuredPorts.forEach((n, p) -> byPort.computeIfAbsent(p, k -> new ArrayList<>()).add(n));
        byPort.forEach((p, names) -> {
            if (names.size() > 1) {
                log.warn("war 配置端口重复: {} 被 {} 同时指定——后部署者将绑不上，请改端口", p, names);
            }
        });
    }

    /** 扫描 wars 目录并部署全部 war（启动时调用）。 */
    public synchronized void deployAll() throws IOException {
        if (!Files.isDirectory(warsDir)) {
            log.info("war 目录不存在，无部署: {}", warsDir);
            return;
        }
        try (var wars = Files.list(warsDir)) {
            for (Path war : wars.filter(EmbeddedWarRunner::isWarFile).toList()) {
                deploy(war);
            }
        }
    }

    /** 是否 .war 文件（扩展名**大小写不敏感**——第三方交付常见 `Foo.WAR`）。 */
    private static boolean isWarFile(Path p) {
        return p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".war");
    }

    /** 热加载检查：mtime 变化的 war 重启；新 war 部署。已有 war 消失则停。 */
    public synchronized void reloadChanged() {
        try {
            if (!Files.isDirectory(warsDir)) {
                return;
            }
            try (var wars = Files.list(warsDir)) {
                for (Path war : wars.filter(EmbeddedWarRunner::isWarFile).toList()) {
                    String name = warName(war);
                    WarInstance existing = running.get(name);
                    if (manualStopped.containsKey(name) && existing == null) {
                        continue;   // 手动停止的 war：热扫描不自动拉起（W-3，对齐 TCP 端口管理）
                    }
                    try {
                        FileTime mtime = Files.getLastModifiedTime(war);
                        long size = Files.size(war);
                        if (existing == null) {
                            Long failedAt = failedMtimes.get(name);
                            if (failedAt != null && failedAt == mtime.toMillis()) {
                                continue;   // 这份内容此前部署失败/坏包（含配置端口被占），未变则不再每轮重试
                            }
                            deploy(war);
                        } else if (mtime.toMillis() != existing.deployedMtime || size != existing.deployedSize) {
                            // mtime **或大小**变化才重启：单看 mtime 会漏掉「保留时间戳的替换」（cp -p/rsync -t/备份还原）
                            log.info("war 已变更，重启: {}（{}）", name, war.getFileName());
                            stop(name);
                            deploy(war);
                        }
                    } catch (Exception e) {
                        log.warn("war 热加载失败: {}", war, e);
                    }
                }
            }
            // 消失的 war：停止运行中的 + **清理端口/失败记忆**（含从未成功部署、被坏文件覆盖过的 war——
            // 它们不在 running 里，绝不能只遍历 running，否则端口槽与失败记忆永久残留）。
            Set<String> tracked = new HashSet<>(running.keySet());
            tracked.addAll(portAllocator.assignedNames());
            tracked.addAll(failedMtimes.keySet());
            tracked.addAll(manualStopped.keySet());
            for (String name : tracked) {
                Path wf = warPaths.get(name);
                if (wf != null && Files.exists(wf)) {
                    continue;   // 文件仍在（按**实际路径**判，兼容 .WAR 等大小写差异）
                }
                if (running.containsKey(name)) {
                    log.info("war 文件已移除，停止: {}", name);
                    stop(name);
                }
                portAllocator.release(name);
                failedMtimes.remove(name);
                warPaths.remove(name);
                manualStopped.remove(name);   // 文件都没了，停止记忆一并清除
            }
        } catch (IOException e) {
            log.warn("扫描 war 目录失败: {}", warsDir, e);
        }
    }

    /** 部署单个 war 到独立端口。 */
    private void deploy(Path warFile) {
        String name = warName(warFile);
        warPaths.put(name, warFile);   // 记下实际路径（含坏包），供「文件是否消失」判断
        long mtime;
        long size;
        try {
            mtime = Files.getLastModifiedTime(warFile).toMillis();
            size = Files.size(warFile);
        } catch (IOException e) {
            log.warn("读取 war mtime/大小失败: {}", warFile, e);
            return;
        }
        // 预检：war 本质是 zip；不是 zip 就是坏包/放错文件——**跳过并告警**，别把 Tomcat 的
        // 一长串启动异常当"部署失败"糊在日志里（W-4，《挡板运行时/05》§6）。同一份内容只告警一次。
        if (!looksLikeZip(warFile)) {
            if (failedMtimes.put(name, mtime) == null) {
                log.warn("跳过非法 war（不是 zip 包，多半是放错了文件）: {}", warFile.getFileName());
            }
            return;
        }
        int port = resolvePort(name);
        WarInstance instance = new WarInstance(name, warFile, port);
        try {
            // 每实例独立工作目录（避免 Tomcat 内部状态互扰）
            instance.baseDir = Files.createTempDirectory("hermitix-war-" + name + "-");
            // 复制 war 到实例目录再挂载：Tomcat 锁定副本，原件可自由替换（Windows 文件锁规避）
            Path warCopy = instance.baseDir.resolve(name + ".war");
            Files.copy(warFile, warCopy, StandardCopyOption.REPLACE_EXISTING);

            Tomcat tomcat = new Tomcat();
            // **先挂到 instance 再启动**：否则 tomcat.start() 抛异常（最常见，如端口被占）时
            // instance.tomcat 仍为 null，catch 里的兜底停不掉半启动的 Tomcat → 线程/文件锁泄漏
            instance.tomcat = tomcat;
            tomcat.setBaseDir(instance.baseDir.toString());
            tomcat.setPort(port);
            tomcat.getConnector(); // 触发 connector 初始化（embed 必须）
            // ROOT context：端口即应用
            tomcat.addWebapp("", warCopy.toAbsolutePath().toString());
            tomcat.start();
            // 记录**拷贝当时**的 mtime（而非 start 之后重取）：部署窗口内文件被改写时，服务的仍是拷贝内容，
            // 记录新 mtime 会误判「未变更」→ 永不重载、长期返回旧应答。
            instance.deployedMtime = mtime;
            instance.deployedSize = size;
            running.put(name, instance);
            failedMtimes.remove(name);
            log.info("war 挡板已部署: {} -> http://127.0.0.1:{}（ROOT）", name, port);
        } catch (Exception e) {
            log.error("war 部署失败: {}（端口 {}）", name, port, e);
            // 半启动的 Tomcat 也要停掉：否则其后台线程/文件锁残留，cleanup 删不掉 baseDir（资源泄漏）
            if (instance.tomcat != null) {
                try {
                    instance.tomcat.stop();
                    instance.tomcat.destroy();
                } catch (Exception ignored) {
                }
            }
            cleanup(instance);
            // 释放该 war 的已分配端口：否则下轮扫描仍复用这个（可能被占/失败的）端口、反复失败、永久卡死；
            // 释放后下次重新分配（nextPort 已前进）→ 自动避开占用者。
            portAllocator.release(name);
            // 记下失败 mtime：同一份内容不再每轮重试（配置端口被占时避免无限重启风暴）；改文件才重试。
            failedMtimes.put(name, mtime);
        }
    }

    /** 停止单个 war 实例。 */
    public synchronized void stop(String name) {
        WarInstance instance = running.remove(name);
        if (instance != null) {
            stopInstance(instance);
        }
    }

    /** 手动停止单个 war（W-3，对齐 TCP 端口管理）：停止实例并记入 {@code manualStopped}，
     *  热扫描不再自动拉起，直到 {@link #startWar}。端口槽**不释放**——重新启动复用原端口。 */
    public synchronized void stopWar(String name) {
        WarInstance instance = running.remove(name);
        if (instance == null) {
            throw new IllegalStateException("war " + name + " 未在运行");
        }
        manualStopped.put(name, instance.port);
        stopInstance(instance);
        log.info("手动停止 war: {}（端口 {}）", name, instance.port);
    }

    /** 手动启动指定 war：清除停止标记并重新部署（复用原端口——端口随 war 名稳定，W-2）。 */
    public synchronized void startWar(String name) {
        if (running.containsKey(name)) {
            throw new IllegalStateException("war " + name + " 已在运行");
        }
        if (!manualStopped.containsKey(name)) {
            throw new IllegalStateException("war " + name + " 未被手动停止过");
        }
        Path warFile = warPaths.get(name);
        if (warFile == null || !Files.exists(warFile)) {
            throw new IllegalStateException("war " + name + " 文件已不存在: " + warFile);
        }
        manualStopped.remove(name);
        deploy(warFile);
        WarInstance instance = running.get(name);
        if (instance == null) {
            throw new IllegalStateException("war " + name + " 启动失败（详见日志）");
        }
        log.info("手动启动 war: {}（端口 {}）", name, instance.port);
    }

    private void stopInstance(WarInstance instance) {
        try {
            if (instance.tomcat != null) {
                instance.tomcat.stop();
                instance.tomcat.destroy();
            }
        } catch (Exception e) {
            log.warn("停止 war 实例失败: {}", instance.name, e);
        }
        cleanup(instance);
        log.info("war 挡板已停止: {}（端口 {}）", instance.name, instance.port);
    }

    private static void cleanup(WarInstance instance) {
        if (instance.baseDir != null) {
            try (var walk = Files.walk(instance.baseDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.delete(p);
                    } catch (IOException ignored) {
                    }
                });
            } catch (IOException ignored) {
            }
        }
    }

    /** 停止全部（进程退出时）。 */
    public synchronized void stopAll() {
        for (String name : new ArrayList<>(running.keySet())) {
            stop(name);
        }
    }

    /** 运行中的 war 状态清单（观测/管理用）。**含手动停止的 war**
     *  （对齐 TCP portStates——否则被停的从清单消失，看不出被停过）。 */
    public synchronized List<Map<String, Object>> warStates() {
        List<Map<String, Object>> result = new ArrayList<>();
        running.values().forEach(i -> {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("war", i.name);
            state.put("port", i.port);
            state.put("started", i.tomcat != null && i.tomcat.getServer().getState().isAvailable());
            state.put("manualStopped", false);
            result.add(state);
        });
        manualStopped.forEach((name, port) -> {
            if (!running.containsKey(name)) {
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("war", name);
                state.put("port", port);
                state.put("started", false);
                state.put("manualStopped", true);
                result.add(state);
            }
        });
        return result;
    }

    private int resolvePort(String name) {
        return portAllocator.resolve(name, this::portInUseByRunning);
    }

    private boolean portInUseByRunning(int port) {
        return running.values().stream().anyMatch(i -> i.port == port);
    }

    /** 预检：zip 以 {@code PK} 开头（{@code PK\x03\x04} 普通包 / {@code PK\x05\x06} 空包 / {@code PK\x07\x08} 分卷）。 */
    private static boolean looksLikeZip(Path warFile) {
        try (var in = Files.newInputStream(warFile)) {
            byte[] head = new byte[4];
            int n = in.readNBytes(head, 0, 4);
            return n == 4 && head[0] == 'P' && head[1] == 'K' && (head[2] == 3 || head[2] == 5 || head[2] == 7);
        } catch (IOException e) {
            return false;
        }
    }

    private static String warName(Path warFile) {
        String name = warFile.getFileName().toString();
        // 扩展名大小写不敏感地去掉（第三方交付常见 .WAR）
        return name.toLowerCase(Locale.ROOT).endsWith(".war")
            ? name.substring(0, name.length() - 4) : name;
    }
}