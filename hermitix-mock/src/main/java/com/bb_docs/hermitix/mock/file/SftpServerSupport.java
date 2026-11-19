package com.bb_docs.hermitix.mock.server.file;

import org.apache.sshd.common.file.root.RootedFileSystemProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * SFTP 真协议支撑（M14b）：Apache MINA SSHD 嵌入式 SFTP 子系统——SSH 传输层
 * （密钥交换/加密/认证）全由库承担，挡板只做装配。
 *
 * <p>形态：挂在 **fileServer 进程内**（配置 {@code ssh.port} + {@code ssh.users}
 * 非空即起，不新增模式）；SFTP 会话的 {@code /} = fileServer 的 fileRoot
 * （**RootedFileSystemProvider 限定根**——SSHD 自带的 rooted 文件系统，
 * 与 HTTP 端点同一文件空间且物理隔离于系统目录）。
 *
 * <p>语义边界（诚实记录）：host key 首启自动生成并序列化到 {@code ssh.hostKeyFile}
 * （缺省 CWD 下——挡板重启复用，客户端 known-hosts 稳定）；认证仅密码（公钥后置）；
 * 挡板定位内网联调，**不做 fail2ban/限速** 等。
 */
public final class SftpServerSupport {

    private static final Logger log = LoggerFactory.getLogger(SftpServerSupport.class);

    private SshServer sshd;

    /**
     * 起内嵌 SFTP 服务（非阻塞——SSHD 自管线程）。
     *
     * @param port        SSH 监听端口（缺省 2222）
     * @param users       用户表（user → password；**调用方保证非空**——SSH 必须有认证）
     * @param fileRoot    SFTP 会话的根目录（= fileServer 的 fileRoot）
     * @param hostKeyFile host key 序列化文件（首启自动生成）
     */
    public void start(int port, Map<String, String> users, Path fileRoot, Path hostKeyFile) throws Exception {
        // RootedFileSystem 对**不存在**的根目录会抛错（症状：SFTP init 无响应 15s）——
        // 先幂等建目录（M01 场景 fileRoot 通常已存在，首启防御）
        java.nio.file.Files.createDirectories(fileRoot);
        sshd = SshServer.setUpDefaultServer();
        sshd.setPort(port);
        SimpleGeneratorHostKeyProvider keyProvider = new SimpleGeneratorHostKeyProvider();
        keyProvider.setPath(hostKeyFile);
        keyProvider.setAlgorithm("EC");   // P-256：JDK 内置，免第三方 eddsa 依赖
        sshd.setKeyPairProvider(keyProvider);
        sshd.setPasswordAuthenticator((username, password, session) ->
            password != null && password.equals(users.get(username)));
        sshd.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        // 会话根 = fileRoot（SSHD 自带 rooted 文件系统——SFTP 看到的 "/" 即 fileRoot）。
        // FileSystemFactory 有两个抽象方法（getUserHomeDir/createFileSystem），非函数接口 ⇒ 匿名类
        RootedFileSystemProvider rootedProvider = new RootedFileSystemProvider();
        sshd.setFileSystemFactory(new org.apache.sshd.common.file.FileSystemFactory() {
            @Override
            public Path getUserHomeDir(org.apache.sshd.common.session.SessionContext session) {
                return Path.of("/");   // SFTP 会话根
            }

            @Override
            public java.nio.file.FileSystem createFileSystem(
                    org.apache.sshd.common.session.SessionContext session) throws java.io.IOException {
                return rootedProvider.newFileSystem(fileRoot, java.util.Collections.emptyMap());
            }
        });
        sshd.start();
        log.info("SFTP 已启动: 端口={} 用户数={} 根={}", port, users.size(), fileRoot);
    }

    /** 停止（进程关闭钩子）。 */
    public void stop() {
        if (sshd != null) {
            try {
                sshd.stop(true);
            } catch (Exception e) {
                log.warn("SFTP 停止异常（忽略）: {}", e.toString());
            }
        }
    }
}
