# hermitix-mock

> **银行挡板（stub/mock）虚拟化平台**——把接口挡板做成可配置、可调试、可发布的工程化产品。纯挡板运行时，无管理台（2026-10 移除）。当前版本 1.1.2，离线可运行。

## 这是什么

用一个可控的假实现替代真实被调系统，让调用方联调不必依赖真环境。九种运行模式（`--mode=` 互斥启动）：

| 模式 | 端口 | 说明 |
|---|---|---|
| REST mock | :11000 | HTTP 挡板 |
| 银行二进制/文本 | TCP 多端口 | 字节协议 |
| STOMP 1.2 | :16161 | MQ 挡板 |
| JOB | 无端口 | 定时调度 |
| WAR | :18000+ | war 直跑（内嵌 Tomcat） |
| 代理 | :11100 | 转发+记录 |
| Kafka | — | 生产端协议模拟（消息入内存存储） |
| MQTT | — | 3.1.1 broker 最小集（连接/发布/订阅） |
| fileServer | — | 文件服务（含 SFTP 支持） |

交易逻辑以**交易组（zip）**交付、**热加载**、可静态校验；共享地基 = base 骨架 + 脚本引擎（zip 组隔离/热加载）+ contract 契约。

## 技术栈

| 组件 | 技术 |
|---|---|
| 运行时 | Java 25（`maven.compiler.release=25`，ADR D6 统一；JDK 17 支持已终止） |
| 构建 | `hutil`（Go，`tools/hutil`） |
| 打包 | fat jar + 便携安装包（包内 jre 与构建 JDK 同版本） |

## 快速开始

```bash
hutil build clean             # 清 target/（先编译 hutil：go -C tools/hutil build -o ../../.tmp/hutil.exe .）
hutil build package           # 打 fat jar（clean 与 package 是两个子命令，不能连写）
hutil run httpServer          # 起 HTTP 挡板（六模式互斥，必显式 --mode）
curl http://127.0.0.1:11000/api/groupA/ping   # 样例交易
```

## 测试

```bash
hutil build test              # 全量测试
bin/hx.exe mock e2e-smoke     # 端到端冒烟（40 项基线，kit 入口）
```

## 文档

- 项目定位与工程规范：`../docs/01_产品定位/00_导读/挡板-项目定位与能力清单-v1.md`、`../docs/02_架构规制/30_卫星工程规范/挡板-项目级工程规范-v1.md`、`../docs/04_过程协作/20_卫星批次门禁/挡板-批次与门禁-v1.md`
- 旧设计稿（归档只读，非规格）：`../_doc-archive-2026-11-25/hermitix-mock-docs/`
- 变更记录：`CHANGELOG.md`
- 项目规则：`CLAUDE.md`
