package cn.hermitix.pmp;

import cn.hermitix.pmp.release.ArtifactService;
import cn.hermitix.pmp.release.ArtifactService.Artifact;
import cn.hermitix.pmp.release.ArtifactService.DownloadToken;
import cn.hermitix.pmp.release.ArtifactService.RejectedException;
import cn.hermitix.pmp.release.ArtifactService.Repository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 制品与引擎 API（QA-10 切片；FR-M14：上传/清单/令牌/下载）。
 */
@RestController
@RequestMapping("/api/v1/release/artifacts")
public class ArtifactController {
    private final InMemoryArtifactRepository repository = new InMemoryArtifactRepository();
    private final ArtifactService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M14 制品与令牌口径）。 */
    private final AccessController accessController;

    public ArtifactController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<ArtifactService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        ArtifactService.Repository jpa = jpaRepo.getIfAvailable();
        ArtifactService.Repository effective = jpa != null ? jpa : repository;
        this.service = new ArtifactService(effective);
    }

    static final class InMemoryArtifactRepository implements Repository {
        private final Map<String, Artifact> artifacts = new java.util.LinkedHashMap<>();
        private final Map<String, byte[]> contents = new java.util.LinkedHashMap<>();
        private final Map<String, DownloadToken> tokens = new java.util.LinkedHashMap<>();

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

    public record UploadRequest(String code, String name, String type, String contentText,
            String checksum) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M14 制品与引擎）：清单需 {@code artifact:read}；上传需 {@code artifact:write}；
     * **签发短期下载令牌与按令牌下载同需 {@code artifact:download}**（凭据签发独立授权）。
     * 无权限统一 403＋统一文案。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case ARTIFACT_TYPE_REJECTED -> "非法制品类型";
            case ARTIFACT_TOO_LARGE -> "制品超限";
            case ARTIFACT_CORRUPTED -> failure.detail() == null ? "校验值与实际文件不一致" : failure.detail();
            case TOKEN_EXPIRED -> "下载令牌已过期";
            case TOKEN_USED -> "下载令牌已使用（一次性）";
            case DUPLICATE -> "制品已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> upload(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) UploadRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：上传制品需 artifact:write
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "artifact:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            byte[] content = request.contentText() == null ? new byte[0]
                    : request.contentText().getBytes(StandardCharsets.UTF_8);
            Artifact artifact = service.upload(request.code(), request.name(),
                    request.type(), content, request.checksum(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "code", artifact.code(), "checksum", artifact.checksum()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：制品清单需 artifact:read
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "artifact:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.artifacts().stream().map(a -> Map.<String, Object>of(
                "code", a.code(), "name", a.name(), "type", a.type().name(),
                "sizeBytes", a.sizeBytes(), "checksum", a.checksum())).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空数组）；
        // 409「数据未初始化」是门禁口径误用于运行时 API（2026-12-08 治理批口径修正）。
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/{code}/token")
    public ResponseEntity<?> token(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 签发短期下载令牌属**凭据签发**（FR-M14）→ 独立权限点 artifact:download
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "artifact:download");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            DownloadToken token = service.issueToken(code, user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("token", token.token(), "expiresAt", token.expiresAt().toString()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/download")
    public ResponseEntity<?> download(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam("token") String token) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 下载制品（凭据使用）→ 与签发同权限点 artifact:download（FR-M02 导出亦拒绝）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "artifact:download");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            byte[] content = service.download(token);
            return ResponseEntity.ok(Map.of("sizeBytes", content.length,
                    "contentText", new String(content, StandardCharsets.UTF_8)));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
