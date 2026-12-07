package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.auth.AuthenticationService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Q1-P5：auth 域 JPA 实体（users/sessions/risk_records 三表）。
 * 密码哈希与 TOTP 密钥按哈希存储（明文禁入库——IR 安全边界）。
 */
@Entity
@Table(name = "auth_users")
class AuthUserEntity {
    @Id
    String username;
    String passwordHash;
    String totpSecret;
    boolean enabled;
}

@Entity
@Table(name = "auth_sessions")
class AuthSessionEntity {
    @Id
    String token;
    String username;
    Instant issuedAt;
    Instant expiresAt;
    boolean admin;
}

@Entity
@Table(name = "auth_risk_records")
class AuthRiskEntity {
    @Id
    String id;  // username + "/" + at
    String username;
    String reason;
    Instant at;
    String source;
}
