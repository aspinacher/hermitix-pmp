package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class ArtifactControllerTest {
    @Autowired
    private MockMvc mvc;

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String auth() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环：上传（校验值不符拒）→清单→令牌→下载→一次性拒")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        String body = "artifact-content";
        // 校验值不符拒
        mvc.perform(post("/api/v1/release/artifacts").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AR-BAD\",\"name\":\"x\",\"type\":\"JAR\",\"contentText\":\"x\",\"checksum\":\"deadbeef\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("校验值与实际文件不一致"));
        // 正常上传
        mvc.perform(post("/api/v1/release/artifacts").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AR-T\",\"name\":\"包\",\"type\":\"JAR\",\"contentText\":\"" + body + "\",\"checksum\":\"" + sha256(body) + "\"}"))
                .andExpect(status().isCreated());
        // 清单
        mvc.perform(get("/api/v1/release/artifacts").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(0)));
        // 令牌＋下载（一次性）
        MvcResult tr = mvc.perform(post("/api/v1/release/artifacts/AR-T/token").header("Authorization", h))
                .andExpect(status().isCreated())
                .andReturn();
        String token = tr.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        mvc.perform(post("/api/v1/release/artifacts/download?token=" + token).header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentText").value(body));
        // 一次性：再下载拒
        mvc.perform(post("/api/v1/release/artifacts/download?token=" + token).header("Authorization", h))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("下载令牌已使用（一次性）"));
    }

    private String token() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    /** 第三演示账号 wangwu：不持任何角色（制品域无权限被测主体）。 */
    private String wangwu() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wangwu\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M14 令牌口径）：清单需 artifact:read；上传需 artifact:write；签发令牌与下载需 artifact:download")
    void permissionEnforced() throws Exception {
        // 正例：有 artifact:read → 清单放行 200
        mvc.perform(get("/api/v1/release/artifacts").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 artifact:read → 清单 403（统一文案）
        mvc.perform(get("/api/v1/release/artifacts")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 artifact:write → 上传 403
        mvc.perform(post("/api/v1/release/artifacts")
                        .header("Authorization", wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 artifact:download → 签发令牌 403（凭据签发独立授权）
        mvc.perform(post("/api/v1/release/artifacts/AR-PERM/token")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心④：无 artifact:download → 下载 403
        mvc.perform(post("/api/v1/release/artifacts/download").param("token", "whatever")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名传制品）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/release/artifacts"))
                .andExpect(status().isUnauthorized());
    }
}
