-- 用例管理插件（MySQL 方言）。
-- 脚本只用参数化 SQL 访问这些表；表名/列名是插件自己的约定，与其它插件无关。
--
-- 工作空间隔离：每条用例都属于某个项目（project_id）与某个工作空间工作类型（work_type）。
-- 「用例类型」（case_type：接口/UI/性能）是**用例自身的分类**，与工作空间维度是两回事。

create table if not exists test_case (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(200) not null,
    description varchar(2000),
    module      varchar(128),
    -- 标签用逗号分隔存放（列表页/详情页对外给数组，转换在脚本里做）
    tags        varchar(512),
    -- 用例类型：API_TEST / UI_TEST / PERFORMANCE
    case_type   varchar(32),
    version     int          not null default 1,
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    -- 软删除：列表与详情一律过滤 is_deleted = 0
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_test_case_scope (project_id, work_type),
    key idx_test_case_module (module)
) engine = InnoDB;
