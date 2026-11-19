# hermitix-seed 项目记忆 · 横切参数与新增能力的固定坑位

> 2026-11-13 三轮「加横切参数/加 sink」踩出的同族问题。下次动手前先读本文件。

## 1. 新增字段级参数的四件套（缺一不可）

以 `edgeRate`/`widthMode` 两轮的实踩为准：

1. **Engine 修饰层**：`decorate` 三条独立链（nullRate → edgeRate → widthMode），
   每条**各自可单独配置**。反例：edgeRate 曾塞进 nullRate 分支内，导致
   「只配 edgeRate」时整个修饰层被早退跳过——注入静默不生效（6 个新测试逼出来的）
2. **ScriptValidator**：`validateXxx` + `validateEntity` 里接线 + 新错误码
   （CHK12/13/14）+ `ScriptValidatorTest.everyErrorCodeIsReachable` 的 cases 表
   **必须同步 +1**（那条断言数的是期望覆盖数）
3. **STRUCTURAL_FIELD_KEYS 登记**：横切参数不是生成器参数，不登记会被
   `validateUnknownFieldParams` 报 SC06「生成器不认的参数」
4. **GeneratorParamsConsistencyTest**：若改的是生成器 params()，双向期望表同步

## 2. 参数命名撞名（width 事件）

`width`（全半角）与定长布局的列宽 `width: 4` 撞名，被 `validScriptHasNoIssues`
当场抓出（基准脚本里配了 width: 4 的字段被报「必须是 full/half/mixed」）。
**教训**：新横切参数名先 grep 全项目参数名，语义域要显式区分（→ 改名 `widthMode`）。

## 3. 反射装载第三方库的固定套路（Kafka/SFTP 都走这条）

- 编译期零 import、运行期 `Class.forName("全限定名")`
- **缺类必须中文指路**（"把 xxx jar 放到 classpath 再跑"），不是 NoClassDefFoundError
- 反射方法集中少数 private helper（findMethod 沿继承链、describe 拆
  InvocationTargetException）；重载易歧义，用 invoke1/2/3 显式命名
- 受检异常（JSch 的 InvalidFormatException 族）在调用点 catch 包中文，
  别把 POI/JSch 的异常体系泄给调用方
- 测试覆盖：参数缺失点名 / 缺类指路 / 连不上时中文包装 / 注册表含该类型；
  **真实发送留人工**（没有可嵌入的 broker/SSHD），README 如实标注

## 4. docx/xlsx 模板类 sink 的 base() 语义

`SinkContext.base()` = **脚本所在目录**（与 dictBase 同源）。模板文件放
`scripts/` 旁；示例里由工具自举生成（`tools/gen/MakeWordTemplate.java`），
不要把「读 scripts 下的模板」误配成工作区根。

## 5. 数据库方言集成测试：docker CLI 直驱（不是 testcontainers）

**结论**：`MysqlDialectIntegrationTest` 用 ProcessBuilder 起 `docker run -d --rm
-e MYSQL_ROOT_PASSWORD=… -e MYSQL_DATABASE=… -p 3306 mysql:8.4`，
`docker port <id> 3306` 解析映射端口，JDBC 重试等就绪，落库后 SQL 对账
（行数/列值/列类型），finally `docker stop`。

**为什么不引 testcontainers**（2026-11-13 实踩）：它的传递依赖树在离线仓库缺一大片
（junit:junit 4.13.2、jetbrains annotations、jackson-annotations 2.10.3、jna…），
`-o` 模式下每排一个露一个新的，**挡住整个构建**。排除了 junit4/annotations 也没用。
镜像 mysql:8.4 与驱动 mysql-connector-j 8.4.0 本机都有，CLI 直驱零框架依赖。

**坑**：mysql:8.4 官方镜像**不再自动建 test 库**（`Unknown database 'test'`），
必须 `-e MYSQL_DATABASE=<名>`。Docker 不可用的机器用 `Assumptions.assumeTrue`
跳过，不把环境问题报成产品失败。

## 6. CLI 与 JUnit 的路径形态差异（post-processing 示例实踩）

CLI 传的 outputRoot 是**工作区相对路径**，executor 回传**绝对** artifact →
relativize 抛 `'other' is different type of Path`。JUnit 用 @TempDir 天然绝对，
所以单测不红。修法：`RunService.run` 入口把 outputRoot 绝对化。
**判据**：任何新增 relativize/跨进程边界，先想「相对路径进来会怎样」。