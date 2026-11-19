package com.bb_docs.hermitix.seed.plugin.builtin.post;

import com.bb_docs.hermitix.seed.service.PostProcessors;
import com.bb_docs.hermitix.seed.spi.PostProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SFTP 投递后处理（docs/31 #29、docs/32 MDU-12 收尾）。
 *
 * <p>本机没有 JSch jar、也没有可用的远端 SSH 服务器——**真实上传路径不可机械验**
 * （缺少可嵌入式 SSHD）。这里钉住三件可验的：参数缺失点名、
 * 缺客户端库时中文指路、未知类型报错清单含 sftp。
 * 真实投递的验收留待人工（README 已标注依赖与跑法）。
 */
class SftpDeliveryPostProcessorTest {

    private static Path artifact(Path dir) throws Exception {
        Path file = dir.resolve("订单.csv");
        Files.writeString(file, "单号,金额\n0001,10.00\n", StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void missingHostOrUserOrRemoteDirFailsLoudly(@TempDir Path dir) throws Exception {
        Path file = artifact(dir);
        PostProcessor sftp = new SftpDeliveryPostProcessor();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "user", "u", "remoteDir", "/up", "passwordEnv", "P")));
        assertTrue(e.getMessage().contains("host"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "host", "h", "remoteDir", "/up", "passwordEnv", "P")));
        assertTrue(e.getMessage().contains("user"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "host", "h", "user", "u", "passwordEnv", "P")));
        assertTrue(e.getMessage().contains("remoteDir"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "host", "h", "user", "u", "remoteDir", "/up")));
        assertTrue(e.getMessage().contains("passwordEnv"), e.getMessage());
    }

    /** 口令环境变量未设：点名变量 + 给出 -D 兜底的写法。 */
    @Test
    void missingPasswordEnvValueFailsLoudly(@TempDir Path dir) throws Exception {
        Path file = artifact(dir);
        PostProcessor sftp = new SftpDeliveryPostProcessor();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "host", "h", "user", "u", "remoteDir", "/up",
                        "passwordEnv", "HERMITIX_NOT_SET_SFTP_PWD")));
        assertTrue(e.getMessage().contains("HERMITIX_NOT_SET_SFTP_PWD"),
                "报错要点名环境变量：" + e.getMessage());
        assertTrue(e.getMessage().contains("-D"),
                "报错要给 -D 兜底的写法：" + e.getMessage());
    }

    /**
     * 参数齐全但 JSch 不在 classpath（本机就是）：必须报中文指路——
     * 用户要知道「去加 jar」，而不是看到 NoClassDefFoundError。
     */
    @Test
    void missingClientClassGivesChineseHint(@TempDir Path dir) throws Exception {
        Path file = artifact(dir);
        System.setProperty("HERMITIX_SFTP_TEST_PWD", "pw");
        PostProcessor sftp = new SftpDeliveryPostProcessor();

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> sftp.process(dir, List.of(file), Map.of(
                        "host", "127.0.0.1", "user", "u", "remoteDir", "/up",
                        "passwordEnv", "HERMITIX_SFTP_TEST_PWD")));
        assertTrue(String.valueOf(e.getMessage()).contains("classpath")
                        || String.valueOf(e.getMessage()).contains("jsch"),
                "报错应指路 classpath/jsch：" + e.getMessage());
    }

    /** 类型注册表应含 sftp（未注册类型报错清单的自描述由 PostProcessorTest 盯）。 */
    @Test
    void registeredInBuiltins() {
        assertTrue(PostProcessors.types().contains("sftp"),
                "sftp 应注册进内置后处理：" + PostProcessors.types());
    }
}