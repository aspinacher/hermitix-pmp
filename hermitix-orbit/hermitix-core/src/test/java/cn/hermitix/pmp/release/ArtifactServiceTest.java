package cn.hermitix.pmp.release;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.hermitix.pmp.release.ArtifactService.Artifact;
import cn.hermitix.pmp.release.ArtifactService.DownloadToken;
import cn.hermitix.pmp.release.ArtifactService.RejectedException;
import cn.hermitix.pmp.release.ArtifactService.RejectedException.Reason;
import cn.hermitix.pmp.release.ArtifactService.Repository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ArtifactServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private ArtifactService service;

    private static String sha256(byte[] content) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Artifact> artifacts = new LinkedHashMap<>();
        private final Map<String, byte[]> contents = new LinkedHashMap<>();
        private final Map<String, DownloadToken> tokens = new LinkedHashMap<>();

        @Override
        public Optional<Artifact> find(String code) {
            return Optional.ofNullable(artifacts.get(code));
        }

        @Override
        public void put(Artifact artifact) {
            artifacts.put(artifact.code(), artifact);
        }

        @Override
        public void putContent(String code, byte[] content) {
            contents.put(code, content);
        }

        @Override
        public Optional<byte[]> content(String code) {
            return Optional.ofNullable(contents.get(code));
        }

        @Override
        public void putToken(DownloadToken token) {
            tokens.put(token.token(), token);
        }

        @Override
        public Optional<DownloadToken> findToken(String token) {
            return Optional.ofNullable(tokens.get(token));
        }

        @Override
        public List<Artifact> artifacts() {
            return List.copyOf(artifacts.values());
        }
    }

    @BeforeEach
    void setUp() {
        service = new ArtifactService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：上传（三元一致——校验值随元数据入库）")
    void uploadWithChecksum() throws Exception {
        byte[] content = "artifact-body".getBytes(StandardCharsets.UTF_8);
        Artifact artifact = service.upload("AR-1", "引擎包", "ENGINE_PACKAGE", content,
                sha256(content), "zhangqm");
        assertEquals("ENGINE_PACKAGE", artifact.type().name());
        assertEquals(1, service.artifacts().size());
    }

    @Test
    @DisplayName("反例：非法类型拒（白名单外）；校验值不符拒（三元不一致）")
    void invalidTypeAndCorruptedRejected() {
        byte[] content = "x".getBytes(StandardCharsets.UTF_8);
        RejectedException badType = assertThrows(RejectedException.class,
                () -> service.upload("AR-2", "x", "EXE", content, sha256(content), "zhangqm"));
        assertEquals(Reason.ARTIFACT_TYPE_REJECTED, badType.reason());
        RejectedException corrupted = assertThrows(RejectedException.class,
                () -> service.upload("AR-3", "x", "JAR", content, "deadbeef", "zhangqm"));
        assertEquals(Reason.ARTIFACT_CORRUPTED, corrupted.reason());
    }

    @Test
    @DisplayName("反例：超限拒绝（>10MB 拒）")
    void tooLargeRejected() {
        byte[] big = new byte[(int) (ArtifactService.MAX_BYTES + 1)];
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.upload("AR-4", "大包", "JAR", big, sha256(big), "zhangqm"));
        assertEquals(Reason.ARTIFACT_TOO_LARGE, failure.reason());
    }

    @Test
    @DisplayName("反例：令牌失效即拒（一次性 TOKEN_USED；过期 TOKEN_EXPIRED）")
    void tokenLifecycle() throws Exception {
        byte[] content = "body".getBytes(StandardCharsets.UTF_8);
        service.upload("AR-5", "包", "JAR", content, sha256(content), "zhangqm");
        DownloadToken token = service.issueToken("AR-5", "lisi");
        assertArrayEquals(content, service.download(token.token()));
        // 一次性：已用即拒
        RejectedException used = assertThrows(RejectedException.class,
                () -> service.download(token.token()));
        assertEquals(Reason.TOKEN_USED, used.reason());
        // 过期即拒（新令牌放 60s 后下载）
        DownloadToken token2 = service.issueToken("AR-5", "lisi");
        ArtifactService later = new ArtifactService(repository,
                Instant.parse("2026-12-07T10:02:00Z"));
        RejectedException expired = assertThrows(RejectedException.class,
                () -> later.download(token2.token()));
        assertEquals(Reason.TOKEN_EXPIRED, expired.reason());
    }
}
