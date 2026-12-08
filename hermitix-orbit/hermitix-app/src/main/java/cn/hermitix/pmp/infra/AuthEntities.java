package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.auth.AuthenticationService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Q1-P5：auth 域 JPA 实体（users/sessions/risk_records 三表）。
 * 密码哈希与 TOTP 密钥按哈希存储（明文禁入库——IR 安全边界）。
 *
 * <p>风控表主键＝自增 UUID（2026-12-08 治理批修正）：原实现用 username＋"/"＋at 作
 * 复合主键，导致同一用户同一时刻的多次失败互相覆盖，与内存风控仓（append-only 追加
 * 列表）语义相反——同一概念两处存储、分模式行为漂移。现按追加语义生成唯一 id，
 * 每次失败各留一条，风控历史不可被后写覆盖（FR-M01「登录失败留风控记录」）。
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
    String id;  // 自增 UUID——append-only 语义：每次失败各留一条（禁 username/at 复合主键覆盖）
    String username;
    String reason;
    Instant at;
    String source;
}
