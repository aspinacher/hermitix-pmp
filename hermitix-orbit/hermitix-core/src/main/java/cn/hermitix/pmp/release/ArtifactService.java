package cn.hermitix.pmp.release;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 制品与引擎领域（QA-10 切片；FR-M14「制品分类、上传、下载与短期下载令牌」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法类型拒绝（{@link ArtifactType} 白名单外拒——ARTIFACT_TYPE_REJECTED）；</li>
 *   <li>超限拒绝（{@link #upload} 大小上限——ARTIFACT_TOO_LARGE）；</li>
 *   <li>制品元数据、校验值和实际文件一致（{@link #upload} 校验值必填且随元数据入库；
       下载时校验值复算一致才返回——校验值不符拒 ARTIFACT_CORRUPTED）；</li>
 *   <li>短期下载令牌失效即拒（{@link #issueToken} 一次性＋短时效；{@link #download}
       过期/已用即拒——TOKEN_EXPIRED/TOKEN_USED）。</li>
 * </ul>
 */
public final class ArtifactService {
    /** 制品类型白名单。 */
    public enum ArtifactType {
        JAR, ENGINE_PACKAGE, TEST_REPORT, LOG_BUNDLE
    }

    /** 制品元数据（校验值随元数据入库——三元一致口径）。 */
    public record Artifact(String code, String name, ArtifactType type, long sizeBytes,
            String checksum, String uploader, Instant uploadedAt) {
    }

    /** 下载令牌（一次性＋短时效）。 */
    public record DownloadToken(String token, String artifactCode, String holder,
            Instant expiresAt, boolean used) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, ARTIFACT_TYPE_REJECTED, ARTIFACT_TOO_LARGE,
            ARTIFACT_CORRUPTED, TOKEN_EXPIRED, TOKEN_USED
        }

        private final Reason reason;
        private final String detail;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.detail = null;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : detail);
            this.reason = reason;
            this.detail = detail;
        }

        public Reason reason() {
            return reason;
        }

        public String detail() {
            return detail;
        }
    }

    /** 存储端口（制品内容存文件字节——校验值复算用）。 */
    public interface Repository {
        Optional<Artifact> find(String code);

        void put(Artifact artifact);

        void putContent(String code, byte[] content);

        Optional<byte[]> content(String code);

        void putToken(DownloadToken token);

        Optional<DownloadToken> findToken(String token);

        List<Artifact> artifacts();
    }

    /** 上限（演示期 10MB——部署链路可调）。 */
    static final long MAX_BYTES = 10 * 1024 * 1024;

    private final Repository repository;
    private final Instant now;

    public ArtifactService(Repository repository) {
        this(repository, Instant.now());
    }

    public ArtifactService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 上传制品（反例：非法类型拒＋超限拒；元数据-校验值-实际文件三元一致）。
     */
    public Artifact upload(String code, String name, String type, byte[] content,
            String checksum, String uploader) throws RejectedException {
        ArtifactType artifactType;
        try {
            artifactType = ArtifactType.valueOf(type);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new RejectedException(RejectedException.Reason.ARTIFACT_TYPE_REJECTED,
                    "非法制品类型: " + type);
        }
        if (content == null || content.length > MAX_BYTES) {
            throw new RejectedException(RejectedException.Reason.ARTIFACT_TOO_LARGE,
                    "制品超限（上限 " + MAX_BYTES + " 字节）");
        }
        if (repository.find(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        // 元数据-校验值-实际文件一致：上传即复算校验值比对（不符拒入库）
        String actual = checksumOf(content);
        if (checksum == null || !checksum.equals(actual)) {
            throw new RejectedException(RejectedException.Reason.ARTIFACT_CORRUPTED,
                    "校验值与实际文件不一致");
        }
        Artifact artifact = new Artifact(code, name, artifactType, content.length,
                checksum, uploader, now);
        repository.put(artifact);
        repository.putContent(code, content);
        return artifact;
    }

    private String checksumOf(byte[] content) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content);
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 签发下载令牌（一次性＋短时效 60s）。
     */
    public DownloadToken issueToken(String artifactCode, String holder)
            throws RejectedException {
        repository.find(artifactCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        DownloadToken token = new DownloadToken("TK-" + artifactCode + "-" + now.toEpochMilli(),
                artifactCode, holder, now.plusSeconds(60), false);
        repository.putToken(token);
        return token;
    }

    /**
     * 下载（反例：令牌失效即拒——过期 TOKEN_EXPIRED/已用 TOKEN_USED；
       下载时校验值复算一致才返回内容）。
     */
    public byte[] download(String token) throws RejectedException {
        DownloadToken t = repository.findToken(token)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (t.used()) {
            throw new RejectedException(RejectedException.Reason.TOKEN_USED);
        }
        if (now.isAfter(t.expiresAt())) {
            throw new RejectedException(RejectedException.Reason.TOKEN_EXPIRED);
        }
        // 一次性：标记已用
        repository.putToken(new DownloadToken(t.token(), t.artifactCode(), t.holder(),
                t.expiresAt(), true));
        byte[] content = repository.content(t.artifactCode())
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        // 三元一致：下载时校验值复算比对
        Artifact meta = repository.find(t.artifactCode()).orElseThrow();
        if (!meta.checksum().equals(checksumOf(content))) {
            throw new RejectedException(RejectedException.Reason.ARTIFACT_CORRUPTED,
                    "下载时校验值不符，制品可能损坏");
        }
        return content;
    }

    /** 制品清单。 */
    public List<Artifact> artifacts() {
        return List.copyOf(repository.artifacts());
    }
}
