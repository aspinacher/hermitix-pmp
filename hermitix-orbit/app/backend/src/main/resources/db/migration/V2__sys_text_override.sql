-- S-129「提示文本可配置」：管理员对界面提示文案的逐键覆盖（22 册 §四）。
-- 键留代码（CONCEPTS / S-87-P2 zh-CN.json），覆盖值进数据：键×语言一行、稀疏存改过的键。
-- 与 sys_config 无外键无复用（22 册 §四理由 2：不污染 config 全量读）；后端无键目录副本，不校验键存在性。
-- 双方言同构（MySQL 生产 / H2 MODE=MySQL 测试）：键列用 varchar（主键须可索引，TEXT 不可作 MySQL 主键）；
-- updated_at 存 Timestamps.now() 串（yyyy-MM-dd HH:mm:ss，datetime 列，max() 直接可比较）。
-- text_key：文案键（S-87 键规则 域.对象.用途；概念提示 = 路由 key）
-- locale：覆盖语言；'*' = 全语言兜底（预留）
-- text_value：覆盖文案（纯文本，≤5000）
-- updated_by：最后修改人（展示用；权威留痕在审计）
create table if not exists sys_text_override (
    text_key    varchar(255) not null,
    locale      varchar(32)  not null default 'zh-CN',
    text_value  mediumtext   not null,
    updated_by  varchar(64),
    updated_at  datetime     not null,
    primary key (text_key, locale)
) engine = InnoDB;
