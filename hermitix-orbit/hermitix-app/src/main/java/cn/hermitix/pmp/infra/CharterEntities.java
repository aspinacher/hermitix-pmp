package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.CharterService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

/**
 * Q1-P1 示范域：Charter 域 JPA 持久化适配器（H2 文件库；IR-13 可重复初始化）。
 *
 * <p>架构口径：core 领域不变（纯 Java 无 Spring 依赖），app 层 infra 提供
 * 端口适配器（六边形架构出站适配器）。其余域保持内存端口，
 * 后续切片逐域迁移（Q1-P2..）——每迁一域跑全量测试防回归。
 *
 * <p>启用开关：{@code hermitix.persistence.charter=jpa}（缺省 memory——
 * 不开即维持原内存行为，可重复初始化由种子幂等保证）。
 */
@Entity
@Table(name = "charters")
class CharterEntity {
    @Id
    String code;
    String name;
    String owner;
    String status;
    Instant activatedAt;
}

@Entity
@Table(name = "milestones")
class MilestoneEntity {
    @Id
    String code;
    String charterCode;
    String name;
    BigDecimal amount;
    Instant dueDate;
}

@Entity
@Table(name = "stakeholders")
class StakeholderEntity {
    @Id
    String id;
    String charterCode;
    String name;
    String role;
    String influence;
    String channel;
    boolean notifyEnabled;
    String referencedByCsv;
}

