package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.release.ArtifactService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface ArtifactJpaRepository extends JpaRepository<ArtifactEntities.ArtifactEntity, String> {
}

interface ArtifactContentJpaRepository extends JpaRepository<ArtifactEntities.ArtifactContentEntity, String> {
}

interface DownloadTokenJpaRepository extends JpaRepository<ArtifactEntities.DownloadTokenEntity, String> {
}

/**
 * QA-44：制品域 JPA 适配器（Q1 模式扩展；内容 @Lob 二进制独立表）。
 * 启用开关：hermitix.persistence.artifact=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.artifact", havingValue = "jpa")
public class ArtifactJpaAdapter implements ArtifactService.Repository {

    private final ArtifactJpaRepository artifacts;
    private final ArtifactContentJpaRepository contents;
    private final DownloadTokenJpaRepository tokens;

    public ArtifactJpaAdapter(ArtifactJpaRepository artifacts,
            ArtifactContentJpaRepository contents, DownloadTokenJpaRepository tokens) {
        this.artifacts = artifacts;
        this.contents = contents;
        this.tokens = tokens;
    }

    @Override
    public Optional<ArtifactService.Artifact> find(String code) {
        return artifacts.findById(code).map(e -> new ArtifactService.Artifact(
                e.code, e.name, ArtifactService.ArtifactType.valueOf(e.type),
                e.sizeBytes, e.checksum, e.uploader, e.uploadedAt));
    }

    @Override
    public void put(ArtifactService.Artifact artifact) {
        ArtifactEntities.ArtifactEntity e = new ArtifactEntities.ArtifactEntity();
        e.code = artifact.code();
        e.name = artifact.name();
        e.type = artifact.type().name();
        e.sizeBytes = artifact.sizeBytes();
        e.checksum = artifact.checksum();
        e.uploader = artifact.uploader();
        e.uploadedAt = artifact.uploadedAt();
        artifacts.save(e);
    }

    @Override
    public void putContent(String code, byte[] content) {
        ArtifactEntities.ArtifactContentEntity e = new ArtifactEntities.ArtifactContentEntity();
        e.code = code;
        e.content = content;
        contents.save(e);
    }

    @Override
    public Optional<byte[]> content(String code) {
        return contents.findById(code).map(e -> e.content);
    }

    @Override
    public void putToken(ArtifactService.DownloadToken token) {
        ArtifactEntities.DownloadTokenEntity e = new ArtifactEntities.DownloadTokenEntity();
        e.token = token.token();
        e.artifactCode = token.artifactCode();
        e.holder = token.holder();
        e.expiresAt = token.expiresAt();
        e.used = token.used();
        tokens.save(e);
    }

    @Override
    public Optional<ArtifactService.DownloadToken> findToken(String token) {
        return tokens.findById(token).map(e -> new ArtifactService.DownloadToken(
                e.token, e.artifactCode, e.holder, e.expiresAt, e.used));
    }

    @Override
    public List<ArtifactService.Artifact> artifacts() {
        return artifacts.findAll().stream()
                .map(e -> new ArtifactService.Artifact(e.code, e.name,
                        ArtifactService.ArtifactType.valueOf(e.type), e.sizeBytes,
                        e.checksum, e.uploader, e.uploadedAt))
                .toList();
    }
}
