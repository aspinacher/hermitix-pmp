-- 看板插件（MySQL 方言）。
-- 阶段 pm_lane 与卡片 pm_todo 归属某个项目（sys_project.id）与某个工作空间工作类型（work_type）；
-- 每个「项目 × 工作类型」恰好一个 Done 阶段（is_done = 1）。

create table if not exists pm_lane (
    id          bigint      not null auto_increment,
    project_id  bigint      not null,
    work_type   varchar(32) not null,
    name        varchar(128) not null,
    is_done     tinyint     not null default 0,
    order_index int         not null default 0,
    wip_limit   int,
    color       varchar(16),
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_pm_lane_scope (project_id, work_type, order_index)
) engine = InnoDB;

create table if not exists pm_todo (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    lane_id     bigint       not null,
    title       varchar(200) not null,
    description varchar(2000),
    priority    varchar(16),
    assignee    varchar(64),
    assignee_id bigint,
    tags        varchar(512),
    sort_rank   double       not null default 0,
    version     int          not null default 1,
    done_at     datetime(6),
    archived    tinyint      not null default 0,
    reporter    varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_todo_scope (project_id, work_type, lane_id, sort_rank)
) engine = InnoDB;

-- ===== 卡片 ↔ 外部对象关联 =====

-- 通用关联表：把卡片关联到 用例 / 计划 / 报告 / 缺陷 / 文档 等对象（按 `ref_type` 区分）。
create table if not exists pm_todo_link (
    id           bigint      not null auto_increment,
    project_id   bigint      not null,
    work_type    varchar(32) not null,
    todo_id      bigint      not null,
    ref_type     varchar(32) not null,
    ref_id       bigint      not null,
    summary      varchar(2000),
    prev_lane_id bigint,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    unique key uk_pm_todo_link (ref_type, ref_id),
    key idx_pm_todo_link_todo (todo_id)
) engine = InnoDB;

-- 项目便签墙：归属于「项目 × 工作类型」，团队成员共享
create table if not exists pm_note (
    id          bigint      not null auto_increment,
    project_id  bigint      not null,
    work_type   varchar(32) not null,
    content     text        not null,
    color       varchar(16) not null default 'yellow',
    creator     varchar(64),
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint     not null default 0,
    primary key (id),
    key idx_pm_note_scope (project_id, work_type)
) engine = InnoDB;

-- 便签墙的排版（便签墙式自由位置）：note_id → 坐标。**扩展表**——不改 pm_note 主表
create table if not exists pm_note_box (
    note_id bigint not null,
    x       double not null default 0,
    y       double not null default 0,
    w       double not null default 220,
    h       double not null default 140,
    primary key (note_id)
) engine = InnoDB;

-- 便签的**分组标签**（H-2）：note_id → 自由文本标签。**扩展表**——不改 pm_note 主表。
-- 有行 = 已分组；改回未分组即删行。画布按标签分组、可折叠。
create table if not exists pm_note_tag (
    note_id     bigint      not null,
    tag         varchar(64) not null default '',
    update_time varchar(32),
    primary key (note_id)
) engine = InnoDB;

-- 「便签墙」画布：一个项目 × 工作类型下可以有**多个**便签墙（各装各的便签）
create table if not exists pm_canvas (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(255) not null,
    order_index int          not null default 0,
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    unique key uk_pm_canvas_name (project_id, work_type, name)
) engine = InnoDB;

-- 便签属于哪个便签墙（扩展表）。老便签由下面的回填补一份归属，免得界面上看不到
create table if not exists pm_note_canvas (
    note_id   bigint not null,
    canvas_id bigint not null,
    primary key (note_id)
) engine = InnoDB;

-- 回填（幂等）：老便签归到「默认便签墙」
insert ignore into pm_canvas (project_id, work_type, name, order_index, create_time, update_time, is_deleted)
select distinct n.project_id, n.work_type, '默认便签墙', 0, '', '', 0
from pm_note n
where n.is_deleted = 0 and not exists (select 1 from pm_note_canvas x where x.note_id = n.id);
insert ignore into pm_note_canvas (note_id, canvas_id)
select n.id, c.id from pm_note n
join pm_canvas c on c.project_id = n.project_id and c.work_type = n.work_type and c.name = '默认便签墙'
where n.is_deleted = 0;

-- 便签墙的**手绘层**：整块画布的手绘笔迹（矢量，JSON 文本）。与便签同一画布——笔迹在底、便签在上
create table if not exists pm_canvas_draw (
    canvas_id   bigint      not null,
    strokes     longtext,
    update_time varchar(32),
    primary key (canvas_id)
) engine = InnoDB;

-- 会议管理：项目级会议（PLANNED / DONE / CANCELLED）。
create table if not exists pm_meeting (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    title       varchar(255) not null,
    type        varchar(64),
    agenda      varchar(2000),
    start_time  datetime(6),
    end_time    datetime(6),
    location    varchar(255),
    link        varchar(500),
    attendees   varchar(1000),
    status      varchar(32)  not null default 'PLANNED',
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_meeting (project_id, work_type, is_deleted)
) engine = InnoDB;

-- 会议纪要：一场会议一份（Markdown 正文 + 决议 + 行动项）。
create table if not exists pm_meeting_minutes (
    meeting_id   bigint    not null,
    content      longtext,
    decisions    longtext,
    action_items longtext,
    update_time  datetime(6),
    primary key (meeting_id)
) engine = InnoDB;

-- ===== 日历（原「日程安排」）=====

-- 日程分类：一个「项目 × 工作类型」下一套（名称 + 颜色），日程按它分类、日历按它筛选
create table if not exists pm_schedule_category (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(128) not null,
    color       varchar(16),
    order_index int          not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    unique key uk_pm_schedule_category (project_id, work_type, name)
) engine = InnoDB;

-- 日历日程：项目级。start_date/end_date 为**阳历**日期（YYYY-MM-DD）。
-- lunar = 1 时按**农历**日期重现（lunar_md = 农历「月-日」，如 08-23），每年落在对应的阳历日（如农历生日）；
-- countdown = 1 为「倒数日」——前端按当天算「还有 N 天」。
create table if not exists pm_schedule (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    title       varchar(255) not null,
    category_id bigint,
    start_date  varchar(16)  not null,
    end_date    varchar(16),
    lunar       tinyint      not null default 0,
    lunar_md    varchar(8),
    countdown   tinyint      not null default 0,
    note        varchar(2000),
    color       varchar(16),
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_schedule_scope (project_id, work_type, start_date)
) engine = InnoDB;

-- 日程扩展：多纬度分组（scope：WORK 工作 / PERSONAL 个人 / OTHER 其他）+ 纪念日（annual = 1，按阳历月日每年重现）。
create table if not exists pm_schedule_ext (
    schedule_id bigint      not null,
    scope       varchar(16) not null default 'WORK',
    annual      tinyint     not null default 0,
    update_time datetime(6),
    primary key (schedule_id)
) engine = InnoDB;

-- 工作日设置（**平台级**，不按项目分）：法定节假日 / 调休补班的覆盖。
-- kind = REST（休息日）/ WORKDAY（工作日）；无覆盖的日期按默认规则（周一~周五工作日、周六日休息）。
create table if not exists pm_workday (
    work_date   varchar(16) not null,
    kind        varchar(16) not null,
    name        varchar(64),
    update_time datetime(6),
    primary key (work_date)
) engine = InnoDB;

-- ===== 卡片协作（H-15）：评论 + 活动流 =====

-- 卡片评论：一条评论一行。`mentions` 存被 @ 的用户名（逗号分隔），前端据此高亮。
create table if not exists pm_todo_comment (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    todo_id     bigint       not null,
    content     longtext     not null,
    mentions    varchar(1000),
    author      varchar(64),
    create_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_todo_comment (todo_id, id)
) engine = InnoDB;

-- 卡片活动流：新建 / 移动 / 编辑 / 评论 / 归档等**写入时各记一条**，详情页按时间展示
create table if not exists pm_todo_activity (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    todo_id     bigint       not null,
    kind        varchar(16)  not null,
    detail      varchar(512),
    operator    varchar(64),
    create_time datetime(6),
    primary key (id),
    key idx_pm_todo_activity (todo_id, id)
) engine = InnoDB;

-- ===== 看板公开分享（H-15）=====

-- 看板公开分享链接：一个「项目 × 工作类型」一条 token，**匿名可只读**查看（对齐文档分享）。
-- 删除该行即撤销。
create table if not exists pm_board_share (
    token       varchar(64) not null,
    project_id  bigint      not null,
    work_type   varchar(32) not null,
    create_time datetime(6),
    primary key (token),
    unique key uk_pm_board_share (project_id, work_type)
) engine = InnoDB;

-- 卡片工时（H-15）：一次登记一行（小时数 + 备注 + 日期）；卡片合计 = sum(hours)。
create table if not exists pm_todo_worklog (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    todo_id     bigint       not null,
    hours       double       not null default 0,
    note        varchar(500),
    work_date   varchar(16),
    author      varchar(64),
    create_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_todo_worklog (todo_id, id)
) engine = InnoDB;

-- ===== 项目 Webhook（H-15）=====

-- 项目级 Webhook 订阅：把看板域事件（todo.created/moved/updated/commented）POST 到配置的 URL。
-- `events` 逗号分隔（空 = 全部事件）；`secret` 非空时带 HMAC 签名头。删除即停发。
create table if not exists pm_webhook (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    url         varchar(500) not null,
    events      varchar(255),
    secret      varchar(128),
    enabled     tinyint      not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_webhook_scope (project_id, work_type, is_deleted)
) engine = InnoDB;

-- Webhook 投递记录：每次投递一行（SUCCESS / FAILED + 说明），供「最近投递」查看。
create table if not exists pm_webhook_record (
    id          bigint       not null auto_increment,
    webhook_id  bigint       not null,
    event       varchar(64),
    status      varchar(32),
    detail      varchar(512),
    create_time datetime(6),
    primary key (id),
    key idx_pm_webhook_record (webhook_id, id)
) engine = InnoDB;

-- 项目里程碑（项目 × 工作类型；「项目管理 › 计划」页用）：项目排期里的关键节点。
create table if not exists pm_milestone (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(255) not null,
    status      varchar(32)  not null default 'PLANNED',
    due_date    varchar(32),
    owner       varchar(64),
    description text,
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_pm_milestone_scope (project_id, work_type, is_deleted)
) engine = InnoDB;

-- ============ 项目阶段（PMP 五大过程组的载体，T-8）============
-- 一个项目按**过程组**切成若干阶段：启动 / 规划 / 执行 / 收尾，监控横跨全程
-- （不单列一段——PMP 定义它贯穿全生命周期）。阶段是**容器**，用例 / 计划 /
-- 缺陷 / 里程碑 / 迭代照旧挂在自己的表上，不被阶段取代。
create table if not exists pm_phase (
    id           bigint       not null auto_increment,
    project_id   bigint       not null,
    name         varchar(64)  not null,
    order_index  integer      not null default 0,
    status       varchar(32)  not null default 'PENDING',
    planned_start varchar(32),
    planned_end   varchar(32),
    actual_start  varchar(32),
    actual_end    varchar(32),
    owner        varchar(64),
    note         varchar(512),
    is_deleted   tinyint      not null default 0,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    key idx_pm_phase_scope (project_id, is_deleted, order_index)
) engine = InnoDB default charset = utf8mb4;

-- ============ 过程清单（PMP 过程的引导层载体，T-8 P1）============
create table if not exists pm_checklist (
    id           bigint       not null auto_increment,
    project_id   bigint       not null,
    phase        varchar(64)  not null,
    title        varchar(128) not null,
    hint         varchar(512),
    order_index  integer      not null default 0,
    stats_sql    varchar(128),
    done_manual  tinyint      not null default 0,
    is_deleted   tinyint      not null default 0,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    key idx_pm_checklist_scope (project_id, phase, is_deleted, order_index)
) engine = InnoDB default charset = utf8mb4;
