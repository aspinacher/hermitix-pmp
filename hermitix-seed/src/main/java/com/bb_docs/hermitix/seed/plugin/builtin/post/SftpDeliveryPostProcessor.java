package com.bb_docs.hermitix.seed.plugin.builtin.post;

import com.bb_docs.hermitix.seed.spi.PostProcessor;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SFTP 投递后处理（docs/31 #29、docs/32 MDU-12）：把本输出端的产物上传到远端目录。
 *
 * <p>参数：{@code host}/{@code port}（默认 22）、{@code user}、{@code passwordEnv}
 * （口令所在环境变量——只走环境变量或 -D 同名兜底，**不进脚本/清单**）、
 * {@code remoteDir}（必填）、{@code cleanup}（上传成功后是否删本地，默认否）。
 *
 * <p>**反射装载 JSch**（com.jcraft:jsch）而不是编译期依赖：与
 * {@link com.bb_docs.hermitix.seed.plugin.builtin.KafkaSink} 同一路线
 * （docs/32 决策 5：重依赖不进主包）。缺库时报中文指路——用户需要知道
 * 「去加 jar」而不是看到 {@code NoClassDefFoundError}。
 *
 * <p>返回值：本地产物原样返回（投递**不改变**本地产物集）；cleanup 为真时
 * 删本地并返回空——调用方据此登记最终存活文件（与 aes-encrypt 同口径）。
 *
 * <p>⚠️ 真实上传需要可用的 SSH 客户端库与远端主机，测试覆盖不到那一段
 * （没有可嵌入式 SSHD）：这里只机械验参数校验、缺类指路与失败中文包装。
 */
public final class SftpDeliveryPostProcessor implements PostProcessor {

    private static final String JSCH = "com.jcraft.jsch.JSch";
    private static final String SESSION = "com.jcraft.jsch.Session";
    private static final String CHANNEL = "com.jcraft.jsch.ChannelSftp";

    @Override
    public String type() {
        return "sftp";
    }

    @Override
    public List<Path> process(Path batchDir, List<Path> artifacts, Map<String, Object> options) {
        String host = text(options.get("host"));
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("sftp 投递缺少 host 参数");
        }
        String user = text(options.get("user"));
        if (user == null || user.isBlank()) {
            throw new IllegalArgumentException("sftp 投递缺少 user 参数");
        }
        String remoteDir = text(options.get("remoteDir"));
        if (remoteDir == null || remoteDir.isBlank()) {
            throw new IllegalArgumentException("sftp 投递缺少 remoteDir 参数（远端目录）");
        }
        int port = options.get("port") instanceof Number n ? n.intValue() : 22;
        String envName = text(options.get("passwordEnv"));
        if (envName == null || envName.isBlank()) {
            throw new IllegalArgumentException(
                    "sftp 投递缺少 passwordEnv（口令所在环境变量；口令不写进脚本/清单）");
        }
        String password = System.getenv(envName);
        if (password == null || password.isEmpty()) {
            password = System.getProperty(envName);   // -D 兜底通道（同 aes-encrypt）
        }
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("环境变量 " + envName
                    + " 未设置（sftp 投递的口令来源；请先导出它，或用 -D" + envName
                    + " 传入；不要写进脚本）");
        }
        boolean cleanup = Boolean.parseBoolean(
                String.valueOf(options.getOrDefault("cleanup", "false")));

        List<Path> alive = new ArrayList<>();
        Object session = null;
        Object channel = null;
        try {
            session = newSession(host, port, user, password);
            channel = openSftp(session);
            cd(channel, remoteDir);
            for (Path artifact : artifacts) {
                if (!Files.isRegularFile(artifact)) {
                    throw new IllegalStateException(
                            "sftp 的输入产物不存在：" + artifact + "（只投递已落盘文件）");
                }
                put(channel, artifact);
                if (cleanup) {
                    try {
                        Files.delete(artifact);
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException(
                                "删除本地产物失败（" + artifact + "）：" + e.getMessage(), e);
                    }
                } else {
                    alive.add(artifact);
                }
            }
        } finally {
            disconnect(channel);
            disconnect(session);
        }
        return alive;
    }

    private Object newSession(String host, int port, String user, String password) {
        try {
            Class<?> jsch = Class.forName(JSCH);
            Object session = jsch.getDeclaredConstructor().newInstance();
            Method getSession = jsch.getMethod("getSession", String.class, String.class, int.class);
            session = getSession.invoke(session, user, host, port);
            invoke1(session, "setPassword", String.class, password);
            // 不校验 host key：测试数据投递场景下强制人工维护 known_hosts 不现实
            invoke2(session, "setConfig", String.class, "StrictHostKeyChecking",
                    String.class, "no");
            invoke(session, "connect");
            return session;
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("SSH 客户端类（" + JSCH + "）不在运行 classpath 上"
                    + "（docs/32 决策 5：JSch 为可选依赖，不随 jar 分发）——"
                    + "把 com.jcraft:jsch jar 放到 classpath 再跑");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("建立 SFTP 会话失败（" + user + "@" + host + ":" + port
                    + "）：" + describe(e), e);
        }
    }

    private Object openSftp(Object session) {
        try {
            Method openChannel = session.getClass().getMethod("openChannel", String.class);
            Object channel = openChannel.invoke(session, "sftp");
            invoke(channel, "connect");
            return channel;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("打开 SFTP 通道失败：" + describe(e), e);
        }
    }

    private void cd(Object channel, String remoteDir) {
        try {
            Method cd = channel.getClass().getMethod("cd", String.class);
            cd.invoke(channel, remoteDir);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("切换远端目录失败（" + remoteDir
                    + "）：目录不存在或不可写？" + describe(e), e);
        }
    }

    private void put(Object channel, Path artifact) {
        try {
            Method put = channel.getClass().getMethod("put",
                    InputStream.class, String.class);
            try (InputStream in = Files.newInputStream(artifact)) {
                put.invoke(channel, in, artifact.getFileName().toString());
            }
        } catch (ReflectiveOperationException | java.io.IOException e) {
            throw new IllegalStateException("上传失败（" + artifact.getFileName() + "）："
                    + describe(e), e);
        }
    }

    private void disconnect(Object target) {
        if (target == null) {
            return;
        }
        try {
            invoke(target, "disconnect");
        } catch (Exception ignored) {
            // 关闭失败不影响已完成的投递
        }
    }

    private static Object invoke(Object target, String method, Class<?>... types) throws
            ReflectiveOperationException {
        Method m = findMethod(target.getClass(), method, types);
        return m.invoke(target);
    }

    private static Object invoke1(Object target, String method, Class<?> type, Object arg) throws
            ReflectiveOperationException {
        return findMethod(target.getClass(), method, type).invoke(target, arg);
    }

    private static Object invoke2(Object target, String method, Class<?> t1, Object a1,
                                  Class<?> t2, Object a2) throws ReflectiveOperationException {
        return findMethod(target.getClass(), method, t1, t2).invoke(target, a1, a2);
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... types)
            throws ReflectiveOperationException {
        try {
            Method m = type.getMethod(name, types);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            // JSch 的实现类可能在接口上——沿继承链找
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(name, types);
                    m.setAccessible(true);
                    return m;
                } catch (NoSuchMethodException ignored) {
                    // 继续上层
                }
            }
            throw e;
        }
    }

    /** 反射异常的根因描述（InvocationTargetException 要拆开才有意义）。 */
    private static String describe(Exception e) {
        Throwable t = e instanceof java.lang.reflect.InvocationTargetException ite
                ? ite.getCause() : e;
        return t == null ? String.valueOf(e) : t + (t.getMessage() == null ? "" : "：" + t.getMessage());
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}