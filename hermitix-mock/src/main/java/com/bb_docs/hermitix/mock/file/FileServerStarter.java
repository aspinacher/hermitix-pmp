package com.bb_docs.hermitix.mock.server.file;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.base.RootedFileStore;

import java.util.Map;

/**
 * fileServer 启动器（M14a，第九模式）：HTTP 文件服务——对账/报送文件的
 * 「curl 脚本拉推」联调形态（G1 文件类交互的零依赖先行，SFTP 真协议为 M14b）。
 *
 * <p>配置：{@code hermitix.fileServer.port}（缺省 12000）、
 * {@code hermitix.fileRoot}（文件根，缺省 {@code files}——与 M01 脚本 API 同一空间，
 * fileServer 上传的文件 JOB 组可直接消费）。
 *
 * <p>协议层挡板：无 Groovy 脚本（与 Kafka/MQTT 同口径）。
 */
public class FileServerStarter extends AbstractServerStarter {

    private static final org.slf4j.Logger log =
        org.slf4j.LoggerFactory.getLogger(FileServerStarter.class);

    private final RootedFileStore fileStore;
    /** M14b：SFTP 真协议（ssh.users 非空才起——SSH 必须有认证）。 */
    private final SftpServerSupport sftp = new SftpServerSupport();

    public FileServerStarter() {
        int port = config.getInt("hermitix.fileServer.port", 12000);
        String fileRoot = config.getString("hermitix.fileRoot", "files");
        this.fileStore = new RootedFileStore(java.nio.file.Path.of(fileRoot));
        int bossThreads = config.getInt("hermitix.fileServer.bossThreads", 1);
        int workerThreads = config.getInt("hermitix.fileServer.workerThreads", 2);
        initNettyResources(bossThreads, workerThreads);
        this.bootstrap = new FileServerBootstrap(port, fileStore, bossGroup, workerGroup);
        startSftpIfNeeded(fileRoot);
    }

    /** M14b：ssh.users 非空即起内嵌 SFTP（同一 fileRoot；缺省不起——SSH 必须有认证）。 */
    private void startSftpIfNeeded(String fileRoot) {
        Map<String, Object> usersCfg = config.getMap("hermitix.fileServer.ssh.users");
        if (usersCfg == null || usersCfg.isEmpty()) {
            return;
        }
        Map<String, String> users = new java.util.LinkedHashMap<>();
        usersCfg.forEach((k, v) -> users.put(k, String.valueOf(v)));
        int sshPort = config.getInt("hermitix.fileServer.ssh.port", 2222);
        String hostKeyFile = config.getString("hermitix.fileServer.ssh.hostKeyFile",
            "hermitix-fileserver-hostkey.ser");
        try {
            sftp.start(sshPort, users, fileStore.root(), java.nio.file.Path.of(hostKeyFile));
        } catch (Exception e) {
            throw new IllegalStateException("SFTP 启动失败（端口 " + sshPort + "）: " + e.getMessage(), e);
        }
    }

    @Override
    protected void shutdown() {
        sftp.stop();
    }

    @Override
    protected String profileKey() {
        return "fileServer";
    }

    @Override
    protected String serverName() {
        return "FileServer";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return null;   // 协议层挡板：无 Groovy 脚本
    }
}
