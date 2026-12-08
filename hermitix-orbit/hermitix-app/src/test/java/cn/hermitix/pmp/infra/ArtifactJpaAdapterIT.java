package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.release.ArtifactService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-44：制品域 jpa 模式 H2 往返（登记/内容 LOB/下载令牌 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.artifact=jpa")
class ArtifactJpaAdapterIT {

    @Autowired
    private ArtifactJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：制品域 H2 往返（登记/内容 LOB/令牌 round-trip）")
    void artifactRoundTrip() throws Exception {
        var service = new ArtifactService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 登记（checksum 双端复算口径——SHA-256 十六进制）
        byte[] content = "artifact-binary".getBytes(StandardCharsets.UTF_8);
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest(content)) hex.append(String.format("%02x", b));
        ArtifactService.Artifact artifact = service.upload("ART-J", "JPA 制品",
                ArtifactService.ArtifactType.values()[0].name(), content, hex.toString(), "zhangqm");
        assertEquals("JPA 制品", adapter.find("ART-J").orElseThrow().name());
        // 内容 LOB 回读
        assertEquals(true, java.util.Arrays.equals(content,
                adapter.content("ART-J").orElseThrow()));
        // 下载令牌
        ArtifactService.DownloadToken token = service.issueToken("ART-J", "lisi");
        assertEquals("ART-J", adapter.findToken(token.token()).orElseThrow().artifactCode());
    }
}
