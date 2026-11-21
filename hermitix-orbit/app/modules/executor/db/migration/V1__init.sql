-- 执行调度中心插件（MySQL 方言）。
-- 执行节点：由执行器主动注册并定期上报心跳；上下线只是改 status。

create table if not exists executor_node (
    id             bigint       not null auto_increment,
    name           varchar(128) not null,
    -- 节点地址（主机:端口）
    address        varchar(128),
    status         varchar(16)  not null default 'OFFLINE',
    running_tasks  int          not null default 0,
    concurrency    int          not null default 0,
    -- CPU / 内存使用率，0~1 的小数
    cpu_usage      double,
    memory_usage   double,
    last_heartbeat datetime(6),
    primary key (id)
) engine = InnoDB;
