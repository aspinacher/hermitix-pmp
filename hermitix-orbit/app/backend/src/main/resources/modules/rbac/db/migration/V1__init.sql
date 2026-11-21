-- 用户与权限插件（MySQL 方言）。
-- 只建本插件自带的「角色 / 权限点 / 角色-权限」三张表；用户与用户-角色归属是内核表
-- （sys_user / sys_user_role，见 src/main/resources/db/schema-sqlite.sql），这里只读写、不重复建。

-- 角色：builtin = 1 的内置角色（ADMIN / VIEWER）由清单同步，不可改不可删。
create table if not exists sys_role (
    id          bigint       not null auto_increment,
    code        varchar(64)  not null,
    name        varchar(128) not null,
    description varchar(512),
    builtin     tinyint      not null default 0,
    primary key (id),
    unique key uk_sys_role_code (code)
) engine = InnoDB;

-- 权限点：扁平行，parent_code 指向父权限点（顶层为 null），sort 决定同级顺序。
create table if not exists sys_permission (
    id          bigint       not null auto_increment,
    code        varchar(128) not null,
    name        varchar(128) not null,
    parent_code varchar(128),
    sort        int          not null default 0,
    primary key (id),
    unique key uk_sys_permission_code (code)
) engine = InnoDB;

-- 角色与权限点的多对多；分配权限时按 role_code 全量替换。
create table if not exists sys_role_permission (
    id              bigint       not null auto_increment,
    role_code       varchar(64)  not null,
    permission_code varchar(128) not null,
    primary key (id),
    unique key uk_sys_role_permission (role_code, permission_code)
) engine = InnoDB;

-- 内置角色先补齐（角色本身的权限点由各插件清单的 roleGrants 同步，本次不在范围）。
insert ignore into sys_role (code, name, description, builtin) values ('ADMIN', '系统管理员', '平台内置超级角色，拥有全部权限', 1);
insert ignore into sys_role (code, name, description, builtin) values ('VIEWER', '只读用户', '仅可查看，不能修改', 1);
