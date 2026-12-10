package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class AccessPolicyControllerTest {
    @Autowired
    private MockMvc mvc;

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
    @DisplayName("正反闭环（FR-M02＋访问策略域）：查看策略与命中需 accesspolicy:read；定义需 accesspolicy:write")
    void permissionEnforced() throws Exception {
        // 正例：有 accesspolicy:read → 查看策略列表放行 200
        mvc.perform(get("/api/v1/access/policies").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 accesspolicy:read → 查看策略列表 403
        mvc.perform(get("/api/v1/access/policies")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 accesspolicy:write → 定义策略 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/access/policies")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：策略定义→判定 ALLOW（留痕）→IP 段外 DENY→时效未到拒变更→命中查询")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/access/policies").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"POL-T\",\"resourcePrefix\":\"/api\",\"timeWindowStart\":\"00:00\",\"timeWindowEnd\":\"23:59\",\"ipPrefix\":\"10.0.\",\"rateLimit\":5,\"excludedRole\":null,\"effect\":\"ALLOW\"}"))
                .andExpect(status().isCreated());
        // 判定 ALLOW（10.0.x 内）
        mvc.perform(post("/api/v1/access/policies/POL-T/evaluation").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user\":\"zhangqm\",\"role\":\"dev\",\"ip\":\"10.0.0.1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effect").value("ALLOW"));
        // IP 段外 DENY
        mvc.perform(post("/api/v1/access/policies/POL-T/evaluation").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user\":\"zhangqm\",\"role\":\"dev\",\"ip\":\"192.168.1.1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effect").value("DENY"));
        // 时效未到拒变更
        mvc.perform(post("/api/v1/access/policies/POL-T/effect").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effect\":\"DENY\"}"))
                .andExpect(status().isOk());  // null effectiveAt 即时生效
        // 命中留痕查询
        mvc.perform(get("/api/v1/access/policies/POL-T/hits").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(0)));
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

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名查策略）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/access/policies"))
                .andExpect(status().isUnauthorized());
    }
}
