package com.bb_docs.hermitix.mock.server.file;

import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.apache.sshd.sftp.client.fs.SftpFileSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SFTP 真协议集成测试（M14b）：SSHD 服务端 + **SSHD 自带客户端**全链——
 * 密码认证 → 上传 → 下载 → 内容一致（对账文件拉推的挡板闭环）。
 */
class SftpServerSupportTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("SFTP 全链：密码认证 → put → get → 内容一致；根=fileRoot")
    void sftpPutGetRoundTrip() throws Exception {
        Path fileRoot = tempDir.resolve("files");
        Path hostKey = tempDir.resolve("hostkey.ser");
        SftpServerSupport sftp = new SftpServerSupport();
        sftp.start(0, Map.of("bank", "pw123"), fileRoot, hostKey);
        try {
            int port = sftpPortOf(sftp);

            SshClient client = SshClient.setUpDefaultClient();
            client.setServerKeyVerifier((s, addr, key) -> true);   // 挡板自签 host key
            client.start();
            ClientSession session = client.connect("bank", "127.0.0.1", port)
                .verify(5000).getSession();
            session.addPasswordIdentity("pw123");
            session.auth().verify(5000);

            SftpFileSystem fs = SftpClientFactory.instance().createSftpFileSystem(session);
            // put：SFTP 根 = fileRoot ⇒ /recon/day1.txt = files/recon/day1.txt。
            // SFTP open **不自动建父目录**（规范语义）——先 mkdir（真实客户端同样要 mkdir）
            Files.createDirectories(fs.getPath("/recon"));
            String content = "REC-20261114,CNY,1500.00";
            try (OutputStream out = Files.newOutputStream(fs.getPath("/recon/day1.txt"))) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
            // 物理落盘（fileRoot 下，HTTP 端点同空间）
            Path physical = fileRoot.resolve("recon/day1.txt");
            assertTrue(Files.exists(physical), "SFTP 上传应落 fileRoot");
            assertEquals(content, Files.readString(physical, StandardCharsets.UTF_8));

            // get：读回一致
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            Files.copy(fs.getPath("/recon/day1.txt"), got);
            assertEquals(content, got.toString(StandardCharsets.UTF_8));

            fs.close();
            session.close();
            client.stop();
        } finally {
            sftp.stop();
        }
    }

    @Test
    @DisplayName("错密码：认证失败（连接被拒）")
    void wrongPasswordRejected() throws Exception {
        Path fileRoot = tempDir.resolve("files2");
        SftpServerSupport sftp = new SftpServerSupport();
        sftp.start(0, Map.of("bank", "pw123"), fileRoot, tempDir.resolve("hk2.ser"));
        try {
            SshClient client = SshClient.setUpDefaultClient();
            client.setServerKeyVerifier((s, addr, key) -> true);
            client.start();
            ClientSession session = client.connect("bank", "127.0.0.1", sftpPortOf(sftp))
                .verify(5000).getSession();
            session.addPasswordIdentity("WRONG");
            assertThrows(Exception.class, () -> session.auth().verify(3000),
                "错密码认证应失败");
            client.stop();
        } finally {
            sftp.stop();
        }
    }

    /** start 用端口 0（随机）；从 SSHD 运行时读实际绑定端口。 */
    private int sftpPortOf(SftpServerSupport sftp) throws Exception {
        var f = SftpServerSupport.class.getDeclaredField("sshd");
        f.setAccessible(true);
        var sshd = (org.apache.sshd.server.SshServer) f.get(sftp);
        return sshd.getBoundAddresses().stream()
            .findFirst()
            .map(addr -> addr instanceof java.net.InetSocketAddress isa ? isa.getPort() : 0)
            .orElse(0);
    }
}
