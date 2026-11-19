/**
 * **基础配置的配置项定义**（从 `SystemConfig.tsx` 拆出，2026-11-09）。
 *
 * <p>为什么拆：配置项清单本身四百多行，与「页面怎么渲染它们」是**两件事**——
 * 混在一个文件里，两边都超行数上限（前端 500 行门禁）。</p>
 *
 * <p><b>配置项以「键 → 值」的字符串表存取</b>（`GET/PUT /api/v1/system/config`），
 * 加一项配置不必改后端；**一处统一保存**（见 `SystemConfig.tsx`）。</p>
 */

import { MARKDOWN_ENGINES } from '@hermitix-orbit/plugin-ui'

/**
 * 常用 IANA 时区（按 UTC 偏移从负到正排）。
 *
 * <p>为什么不给全量 600 个：列表是给人挑的，全量只会让滚动条变噩梦。这里收**常用区**——
 * 覆盖国内常见部署（亚洲）+ 海外常见（欧美）+ 两个基准（UTC 与系统默认）。
 * 真要冷门时区，后端 `Timestamps.configure` 收的是 IANA ID，扩展这份清单即可。</p>
 */
export const IANA_TIMEZONES = [
  { value: 'Pacific/Honolulu', label: '(UTC-10) 檀香山' },
  { value: 'America/Anchorage', label: '(UTC-09) 安克雷奇' },
  { value: 'America/Los_Angeles', label: '(UTC-08) 洛杉矶' },
  { value: 'America/Denver', label: '(UTC-07) 丹佛' },
  { value: 'America/Chicago', label: '(UTC-06) 芝加哥' },
  { value: 'America/New_York', label: '(UTC-05) 纽约' },
  { value: 'America/Sao_Paulo', label: '(UTC-03) 圣保罗' },
  { value: 'UTC', label: '(UTC±00) 协调世界时' },
  { value: 'Europe/London', label: '(UTC+00) 伦敦' },
  { value: 'Europe/Paris', label: '(UTC+01) 巴黎' },
  { value: 'Europe/Berlin', label: '(UTC+01) 柏林' },
  { value: 'Europe/Moscow', label: '(UTC+03) 莫斯科' },
  { value: 'Asia/Dubai', label: '(UTC+04) 迪拜' },
  { value: 'Asia/Kolkata', label: '(UTC+05:30) 加尔各答' },
  { value: 'Asia/Bangkok', label: '(UTC+07) 曼谷' },
  { value: 'Asia/Shanghai', label: '(UTC+08) 北京 / 上海' },
  { value: 'Asia/Singapore', label: '(UTC+08) 新加坡' },
  { value: 'Asia/Hong_Kong', label: '(UTC+08) 香港' },
  { value: 'Asia/Taipei', label: '(UTC+08) 台北' },
  { value: 'Asia/Tokyo', label: '(UTC+09) 东京' },
  { value: 'Asia/Seoul', label: '(UTC+09) 首尔' },
  { value: 'Australia/Sydney', label: '(UTC+10) 悉尼' },
  { value: 'Pacific/Auckland', label: '(UTC+12) 奥克兰' },
]

/** 常用日期时间格式（Java `DateTimeFormatter` 模式）。 */
export const DATE_FORMATS = [
  { value: 'yyyy-MM-dd HH:mm:ss', label: '2026-10-17 14:30:00（默认）' },
  { value: 'yyyy-MM-dd HH:mm', label: '2026-10-17 14:30' },
  { value: 'yyyy/MM/dd HH:mm:ss', label: '2026/10/17 14:30:00' },
  { value: 'yyyy/MM/dd HH:mm', label: '2026/10/17 14:30' },
  { value: 'yyyy-MM-dd', label: '2026-10-17（仅日期）' },
  { value: 'dd/MM/yyyy HH:mm', label: '17/10/2026 14:30' },
  { value: 'MM/dd/yyyy HH:mm', label: '10/17/2026 14:30' },
]

/**
 * 基础配置（仅平台管理员）——**按域分组**，一页八块。
 *
 * <p>配置项以「键 → 值」的字符串表存取（`GET/PUT /api/v1/system/config`），加一项配置不必改后端。
 * 本页把全部键按语义归到 8 个分组（品牌 / 本地化 / 安全与审计 / 业务字典 / 性能测试 / 图表看板 /
 * 存储缓存 / 通知），**一处统一保存**。</p>
 *
 * <p><b>生效时机</b>：多数配置**即时生效**（各接口实时读）；标了「重启生效」的（关联组件地址
 * `storage.*` / `cache.redis.url`，见 `HermitixApplication.applySysConfigOverrides`）在**启动装配**时
 * 读取，改完要重启应用。时区/日期格式保存即生效（`SystemRoutes.applyLocale`）。</p>
 *
 * <p>Logo 存的是**图片地址字符串**：可上传本地图片（转 data URL 存库）或直接填 URL——
 * 保存后页头与登录页即刻使用（见 `/api/v1/system/branding`）。</p>
 */

/** Logo 大小上限（data URL 直接进 sys_config，不宜过大） */
export const MAX_LOGO_BYTES = 200 * 1024

/** 自助注册开关在 sys_config 里的键（与后端 AuthRoutes.REGISTRATION_KEY 一致） */
export const REGISTRATION_KEY = 'security.registration.enabled'

/** 一个配置项：文本 / 口令 / 开关 / 下拉 / Logo（特殊控件） */
export interface Field {
  key: string
  label: string
  placeholder?: string
  help?: string
  type?: 'text' | 'password' | 'switch' | 'select' | 'logo'
  /** select 的候选（value 即存入 sys_config 的字符串）；仅 type='select' 时有效 */
  options?: Array<{ value: string; label: string }>
  /** 启动装配时读取，改完需重启应用 */
  restart?: boolean
}

/** 一个分组（一个页签） */
export interface Section {
  key: string
  title: string
  note?: string
  fields: Field[]
}

/** 全部配置项，按域分组——加一项配置只改这里 */
export const SECTIONS: Section[] = [
  {
    key: 'brand',
    title: '品牌与外观',
    fields: [
      { key: 'system.name', label: '系统名称', placeholder: 'hermitix-orbit', help: '显示在左侧导航顶部与登录页' },
      { key: 'system.logo', label: '系统 Logo', type: 'logo', help: '显示在导航顶部与登录页；上传图片（<200KB）或填图片 URL' },
      { key: 'home.welcome', label: '首页欢迎语', placeholder: 'hermitix-orbit 全链路测试平台', help: '显示在首页欢迎卡' },
      {
        key: 'home.process.enabled', label: '首页「项目流程」卡', type: 'switch',
        help: '首页「项目流程 · 当前项目」卡（阶段横条，数据由 project-board 插件提供）；关闭则整卡不显示',
      },
    ],
  },
  {
    key: 'locale',
    title: '本地化',
    note: '保存即时生效（后端 SystemRoutes.applyLocale 改写全局时间出口），只影响此后新生成的时间；历史数据不回溯。',
    fields: [
      {
        key: 'locale.timezone', label: '时区', type: 'select',
        options: IANA_TIMEZONES,
        placeholder: 'Asia/Shanghai',
        help: '常用 IANA 时区；保存即时生效，只影响此后新生成的时间，历史数据不回溯。列表未覆盖的冷门时区请扩展这份清单',
      },
      {
        key: 'locale.dateFormat', label: '日期格式', type: 'select',
        options: DATE_FORMATS,
        help: 'Java 日期格式；保存即时生效。列表未覆盖可在业务字典里自己加',
      },
      {
        key: 'locale.language', label: '界面语言', type: 'select',
        options: [{ value: 'zh-CN', label: '简体中文（zh-CN，当前唯一）' }],
        help: '为后续多语言**预留**，暂不影响界面文案',
      },
    ],
  },
  {
    key: 'ui',
    title: '界面',
    note: '界面行为的呈现方式；保存即时生效（外壳启动时读取一次）。',
    fields: [
      {
        key: 'ui.error.display', label: '报错展示方式', type: 'select',
        options: [
          { value: 'banner', label: '顶部细条（默认：自动消失、不打断）' },
          { value: 'notification', label: '右上角通知（停留到手动关闭，带一键复制 TID）' },
          { value: 'silent', label: '静默（不弹窗，只落控制台）' },
        ],
        help: '页面报错怎么呈现（S-23）。默认「顶部细条」——不打断操作但仍看得见；三种都带 TID。改后**刷新页面**生效',
      },
      {
        key: 'ui.theme.mode', label: '明暗模式（平台默认）', type: 'select',
        options: [
          { value: 'light', label: '白天' },
          { value: 'dark', label: '黑夜' },
          { value: 'auto', label: '跟随系统' },
        ],
        help: '全站明暗（S-232 P2）。**平台默认**——每个用户可在「用户菜单 › 外观」里改自己的（**用户设置优先**）',
      },
      {
        key: 'ui.theme.primary', label: '主色（平台默认）', placeholder: '#1677ff',
        help: '主色（antd 的 colorPrimary），十六进制色值。留空用 antd 默认蓝。**平台默认**——用户可在「外观」里改自己的',
      },
      {
        key: 'ui.theme.compact', label: '紧凑模式（平台默认）', type: 'switch',
        help: '缩小间距，一屏显示更多内容。**平台默认**——用户可在「外观」里改自己的',
      },
      {
        key: 'ui.theme.radius', label: '圆角（平台默认）', placeholder: '6',
        help: '圆角像素（antd 的 borderRadius）。留空用 antd 默认',
      },
    ],
  },
  {
    key: 'security',
    title: '安全与审计',
    fields: [
      {
        key: REGISTRATION_KEY, label: '自助注册', type: 'switch',
        help: '开启后登录页可直接注册账号（首个用户始终可注册为管理员，不受此开关影响）',
      },
      {
        key: 'cors.origins', label: '跨源允许来源', placeholder: 'https://app.example.com',
        help: '**前后端分离部署**时填前端所在来源，逗号分隔多个（S-232 P1）。'
          + '留空 = 不放行任何跨源（默认最严）。填 `*` = 全放行（**仅内网测试用**）。'
          + '与部署环境变量 `CORS_ORIGINS` **取并集**（两处都只能加、不能收）',
      },
      {
        key: 'audit.retention.days', label: '审计日志保留天数', placeholder: '180',
        help: '「审计日志清理」按此保留期删除过期记录——入口在**审计日志页右上「清理过期」**。留空用 180 天',
      },
      {
        key: 'log.access.enabled', label: '访问日志', type: 'switch', restart: true,
        help: '每个请求记一条（失败一条不落、成功按采样）：含 traceId / 方法 / 路径 / 状态 / 业务码 / 耗时 / 用户 / 来源 / UA。关掉则一条不记',
      },
      {
        key: 'log.access.level', label: '访问日志：成功请求级别', type: 'select', restart: true,
        options: [
          { value: 'TRACE', label: 'TRACE' },
          { value: 'DEBUG', label: 'DEBUG' },
          { value: 'INFO', label: 'INFO（默认）' },
          { value: 'WARN', label: 'WARN' },
          { value: 'ERROR', label: 'ERROR' },
        ],
        help: '**成功**请求记在哪个级别（失败恒为 INFO / WARN，不受此影响）。留空用 INFO',
      },
      {
        key: 'log.access.sample', label: '访问日志：成功请求采样', placeholder: '1',
        restart: true,
        help: '每 N 条成功请求记 1 条（1 = 全记；10 = 十记一，用来降载）。失败不受采样影响，一条不落',
      },
    ],
  },
  {
    key: 'plugins',
    title: '插件市场',
    note: '从远程仓库一键安装插件。留空 = 未启用。',
    fields: [
      { key: 'plugin.market.url', label: '仓库地址', placeholder: 'https://plugins.example.com/hermitix-orbit', help: '插件仓库**基址**；其下 `index.json` 列出可装插件（`{plugins:[{id,name,version,download,sha256?,signature?}]}`）。留空 = 不启用市场' },
    ],
  },
  {
    key: 'dictionary',
    title: '业务字典',
    note: '逗号分隔；写 `值:显示名` 可自定义显示文本。留空用内置默认。',
    fields: [
      { key: 'board.default.lanes', label: '看板默认阶段', placeholder: '待办,进行中,已完成', help: '**最后一个是「完成」阶段**；新建项目首次打开看板时按此创建' },
      { key: 'daily.kinds', label: '工作汇报类型', placeholder: 'DAILY:日报,WEEKLY:周报,MONTHLY:月报,QUARTERLY:季报,YEARLY:年报', help: '逗号分隔；写 `值:显示名`（如 `REVIEW:复盘`）可**自定义汇报类型**。留空用内置 5 种' },
      { key: 'defect.severity.options', label: '缺陷严重程度选项', placeholder: 'P0,P1,P2,P3' },
      { key: 'defect.priority.options', label: '缺陷优先级选项', placeholder: 'HIGH:高,MEDIUM:中,LOW:低' },
      { key: 'defect.category.options', label: '缺陷分类选项', placeholder: '功能,性能,界面,兼容性,安全,数据', help: '缺陷的「分类」下拉；留空用内置 6 类' },
      { key: 'defect.source.options', label: '缺陷来源选项', placeholder: '测试发现,用户反馈,上线发现,代码评审,其他', help: '缺陷的「来源」下拉；留空用内置 5 项' },
      { key: 'defect.repro.options', label: '缺陷复现概率选项', placeholder: '必现,大概率,小概率,偶现,无法复现', help: '缺陷的「复现概率」下拉；留空用内置 5 项' },
      { key: 'doc.categories', label: '文档分类', placeholder: '方案,需求,报告,参考资料', help: '「项目文档」的分类选项；留空用内置 4 类' },
      { key: 'note.colors', label: '便签颜色', placeholder: 'yellow:#fffbe6,green:#f6ffed,blue:#e6f4ff', help: '`token:#色值`；个人便签与项目便签墙共用。留空用内置 10 色' },
      { key: 'testcase.caseType.options', label: '用例类型选项', placeholder: 'API_TEST:接口测试,UI_TEST:UI 测试,PERFORMANCE:性能测试', help: '用例的「用例类型」下拉；留空用内置 3 项' },
      { key: 'knowledge.kinds.options', label: '知识库类型选项', placeholder: 'EXPERIENCE:经验分享,PITFALL:踩坑记录,BEST_PRACTICE:最佳实践,SUMMARY:总结复盘,FAQ:FAQ', help: '知识库「条目类型」下拉；留空用内置 5 项' },
      { key: 'board.priority.options', label: '看板卡片优先级选项', placeholder: 'HIGH:高,MEDIUM:中,LOW:低', help: '看板卡片的「优先级」下拉；留空用内置 3 项' },
      { key: 'schedule.scope.options', label: '日程纬度选项', placeholder: 'WORK:工作,PERSONAL:个人,OTHER:其他', help: '日历日程的「纬度」下拉；留空用内置 3 项' },
      { key: 'diagnosis.status.options', label: '诊断状态选项', placeholder: 'OPEN:待分析,ANALYZING:分析中,RESOLVED:已解决', help: '问题分析「分析案」的状态下拉；留空用内置 3 项' },
      { key: 'diagnosis.clueKind.options', label: '诊断线索类型选项', placeholder: 'TEXT:文本,METRIC:指标,LOG:日志,AWR:AWR,FLAME:火焰图,OTHER:其他', help: '问题分析「线索」的类型下拉；留空用内置 6 项' },
      { key: 'defect.status.options', label: '缺陷状态显示名', placeholder: 'NEW:新建,ASSIGNED:已指派,FIXING:修复中,VERIFIED:已验证,CLOSED:已关闭,REOPENED:已重开', help: '缺陷「状态」的**显示名**（状态码不变、状态机不变）；留空用内置 6 项' },
      { key: 'defect.environment.options', label: '缺陷环境候选', placeholder: '开发,测试,预发,生产', help: '缺陷「环境」输入框的**候选**（仍可自由填）；留空用内置 4 项' },
      { key: 'iteration.status.options', label: '迭代状态显示名', placeholder: 'PLANNED:计划中,ACTIVE:进行中,DONE:已完成,CANCELLED:已取消', help: '项目迭代「状态」的**显示名 / 顺序**（状态码不变）；留空用内置 4 项' },
      { key: 'notification.channelTypes.options', label: '通知渠道类型显示名', placeholder: 'EMAIL:邮件,WEBHOOK:Webhook', help: '通知渠道「类型」的**显示名**（实现只有 EMAIL / WEBHOOK 两种）；留空用内置 2 项' },
    ],
  },
  {
    key: 'perf',
    title: '性能测试',
    note: '执行引擎 / 结果输出 / 监听器白名单——场景「高级配置」的候选项与平台默认值。',
    fields: [
      { key: 'perf.engine.jmeter.versions', label: 'JMeter 版本清单', placeholder: 'apache-jmeter-5.6.3,apache-jmeter-5.4.3', help: '逗号分隔的**安装目录名**；场景执行引擎的 JMeter 下拉候选（也可自由填）。留空用内置两项' },
      { key: 'perf.engine.jdk.versions', label: 'JDK 版本清单', placeholder: 'jdk8u492-b08,graalvm-17', help: '逗号分隔的**安装目录名**；JDK 下拉候选（也可自由填）。留空用内置两项' },
      { key: 'perf.monitor.levels', label: '监控层级标签清单', placeholder: '系统,模块,子模块,主机,中间件,数据库,缓存', help: '逗号分隔的**层级标签**；监控配置页「层级」下拉候选（层级是自由文本，也可任意填）。留空用内置七项' },
      { key: 'perf.strategy.defaults', label: '新建项目：测试目的种子清单', placeholder: '基准测试,负载测试,容量测试,稳定性测试,浪涌测试,集合点测试', help: '逗号分隔的**测试目的名**；新建项目时据此种出该项目自己的测试目的字典（已建项目不受影响）。留空用内置六项' },
      { key: 'perf.conclusion.max-error-rate', label: '结论自动判定：最大错误率', placeholder: '0.01', help: '小数（`0.01` = 1%）：错误率 ≤ 它判 PASS，否则 FAIL。「测试记录 › 自动结论」用它。留空用 0.01' },
      { key: 'perf.listener.whitelist', label: '监听器白名单', placeholder: '查看结果树,聚合报告', help: '逗号分隔的 **guiclass 或标签名**；解析脚本时保留这些监听器，其余剔除。留空只留查看结果树' },
      { key: 'perf.sink.enabled', label: '结果输出：平台默认开关', type: 'switch', help: '**平台级默认**：场景未单独配置结果输出时，用它决定是否下发（生成图表/实时流数据）' },
      { key: 'perf.sink.sinkType', label: '结果输出：数据源类型', placeholder: 'INFLUXDB', help: 'MYSQL / INFLUXDB / KAFKA / RABBITMQ / PULSAR / MQ' },
      { key: 'perf.sink.endpoint', label: '结果输出：地址', placeholder: 'http://influxdb:8086' },
      { key: 'perf.sink.target', label: '结果输出：库名 / Topic', placeholder: 'jmeter' },
      { key: 'perf.sink.username', label: '结果输出：账号', placeholder: '', help: '留空按数据源默认' },
      { key: 'perf.sink.secret', label: '结果输出：口令', type: 'password', help: '如需**不落库**，可填 `env:环境变量名`（下发执行机时才从进程环境解析）' },
      { key: 'perf.sink.table', label: '结果输出：目标表', placeholder: 'perf_sample' },
      { key: 'perf.sink.columns', label: '结果输出：字段映射', placeholder: 'time:ts,label:label,elapsed:elapsed,…', help: '`JMeter字段:表字段` 逗号分隔；留空用内置默认映射' },
      { key: 'perf.sink.batchSize', label: '结果输出：批大小', placeholder: '100' },
    ],
  },
  {
    key: 'grafana',
    title: '图表与看板',
    note: '平台不自绘指标图，图表由 Grafana 呈现（ADR-007）。',
    fields: [
      { key: 'grafana.enabled', label: '数据看板', type: 'switch', help: '开启后：首页显示数据看板、测试记录详情显示指标图表（都嵌 Grafana 面板）；未开启则降级为平台自带的统计块' },
      { key: 'grafana.url', label: 'Grafana 地址', placeholder: 'http://localhost:3000', help: '留空 = 不启用（界面降级）；随仓库 `deploy/observability` 可一键起' },
      { key: 'grafana.dashboard', label: 'Grafana 看板 uid', placeholder: 'hermitix-orbit-overview', help: '默认 hermitix-orbit-overview（随仓库 `deploy/observability/grafana/dashboards/` 提供）' },
    ],
  },
  {
    key: 'storage',
    title: '存储与缓存',
    note: '保存后**即时生效**（不必重启）：关掉开关当场回落到默认后端；留空的参数回落到环境变量 / 内置默认。'
      + '数据库（MySQL / SQLite）在**启动时**按 `DB_URL` 选定，运行期**不可切换**——改它要改部署配置并重启。',
    fields: [
      {
        key: 'cache.redis.enabled', label: 'Redis 缓存', type: 'switch',
        help: '开 = 用 Redis（多实例共享缓存与失效同步）；关 = 进程内缓存（单实例，零依赖）。开时需填下面的地址',
      },
      {
        key: 'cache.redis.url', label: 'Redis 地址', placeholder: 'redis://host:6379',
        help: 'Redis 连不上会**自动降级**为进程内缓存（不拦启动）',
      },
      {
        key: 'storage.s3.enabled', label: '对象存储（S3）', type: 'switch',
        help: '开 = 上传文件落对象存储（多实例共享）；关 = 落本机磁盘。**切换不迁移已有文件**：切前写的仍在原后端',
      },
      {
        key: 'storage.backend', label: '文件存储后端（高级）', placeholder: 'local 或 s3',
        help: '一般用上面的开关即可；此项直接指定后端名（`local` / `s3`）',
      },
      { key: 'storage.s3.endpoint', label: '对象存储地址', placeholder: 'http://rustfs:9000', help: 'S3 兼容端点（rustfs / MinIO / 云 S3）' },
      { key: 'storage.s3.bucket', label: '对象存储桶', placeholder: 'hermitix-orbit-files' },
      { key: 'storage.s3.region', label: '对象存储区域', placeholder: 'us-east-1' },
      { key: 'storage.s3.accessKey', label: '对象存储 Access Key' },
      { key: 'storage.s3.secretKey', label: '对象存储 Secret Key', type: 'password' },
    ],
  },
  {
    key: 'editor',
    title: '编辑器',
    note: '长文本（Markdown）用的编辑器引擎；保存后**即时生效**（不必刷新）。',
    fields: [
      {
        key: 'editor.engine', label: 'Markdown 引擎', type: 'select',
        // 选项从共享的引擎清单派生（唯一事实来源）：加引擎只改那一处
        options: MARKDOWN_ENGINES.map((item) => ({ value: item.value, label: item.label })),
        help: '默认「普通文本框」（纯文本域，最轻最稳）。切换**即时生效**——已打开的编辑器也会跟着换，不必刷新页面',
      },
    ],
  },
  {
    key: 'notify',
    title: '通知',
    note: '通知渠道的邮件 / Webhook 出口（邮件真实发信详见 H-9）。',
    fields: [
      { key: 'notify.smtp.host', label: '邮件服务器（SMTP）', placeholder: 'smtp.example.com' },
      { key: 'notify.smtp.port', label: 'SMTP 端口', placeholder: '465' },
      { key: 'notify.smtp.username', label: 'SMTP 用户名' },
      { key: 'notify.smtp.password', label: 'SMTP 口令', type: 'password' },
      { key: 'notify.webhook.url', label: '通知 Webhook 地址', placeholder: 'https://.../hook' },
    ],
  },
]
