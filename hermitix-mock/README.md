# Hermitix 挡板平台

> **银行挡板（stub / mock）虚拟化平台** —— 把接口挡板做成**可配置、可调试、可发布**的工程化产品。
>
> **本项目为纯挡板运行时，无管理台**（2026-10 已彻底移除）。
> 当前版本 **1.1.2**｜Java 21｜离线可运行（无公网依赖）

---

## 这是什么

用一个可控的假实现**替代真实被调系统**，让调用方联调不必依赖真环境。
平台提供六种协议模式的挡板，交易逻辑以**交易组（zip）**交付、**热加载**、可静态校验。

```
HTTP :11000   TCP 多端口     MQ :16161     JOB (无端口)  WAR :18000+   代理 :11100
REST mock     银行二进制/文本  STOMP 1.2     定时调度       war 直跑     转发+记录
└────────────┴─────────────┴─────────────┴─────────────┴────────────┘
      共享地基: base 骨架 + 脚本引擎（zip 组隔离/热加载）+ contract 契约
      脚本投放: 交易组 {group}.zip → scripts/{protocol}/
```

## 快速开始

```bash
hutil build clean             # 清 target/（先编译 hutil：go -C tools/hutil build -o ../../.tmp/hutil.exe .）
hutil build package           # 打 fat jar（clean 与 package 是**两个子命令**，不能连写）
hutil run httpServer          # 起 HTTP 挡板（六模式互斥，必显式 --mode）
curl http://127.0.0.1:11000/api/groupA/ping   # 样例交易（groupA/ping）
```

> 运行期 **CWD = 仓库根**（`scripts/` 按 CWD 相对解析）——别从 `仓库根/` 目录起 jar。
> 更多见 [docs/用户手册/快速开始.md](docs/用户手册/快速开始.md)。

## 运行模式

六种模式**互斥启动**，入口必须显式给 `--mode=`：`httpServer` / `tcpServer` /
`mqServer` / `warServer` / `jobServer` / `proxyServer`。各自读
`application-<mode>.yaml`、脚本目录 `scripts/<mode>/`。

## 三条实现路线

| 路线 | 目录 | 说明 |
|---|---|---|
| **Java**（基线，纯 Netty） | `仓库根/` | Groovy 脚本引擎；`python -m tools.build package` |
| **Go / Rust**（自有内核） | `impl/go/` `impl/rust/` | 完整挡板，交易逻辑用 Lua；覆盖五个可适用模式（war 需 JVM 不适用） |
| **OpenResty**（入口治理层） | `impl/openresty/` | nginx 反代到 Java 服务化层，**不跑交易脚本** |

> **分支提示**：**Go / Rust / OpenResty 三条实现（及 `impl/testdata`）在 `preview/multi-lang` 分支**——
> `main` 上只保留 Java（`仓库根`）。要构建/运行/改这三条，先 `git checkout preview/multi-lang`
> （`main` 跑 `check_lang` 会指路并 exit 3）。上表列出它们是为了说明**平台整体能力**。

## 性能（4C8G 容器，服务端口径，2026-11-07 实测）

| 实现 | 0ms 延时 | 说明 |
|---|---|---|
| Java | ~66k req/s | 三点扫并发确认饱和点 |
| Go | ~82% of Java（0ms）；100ms 延时时 ≈98% | 高延时时三端趋同 |

**规律**：`TPS ≈ 并发 ÷ (延时 + ~10ms)`（Little 定律，零错误区间内严格成立）
⇒ **要多少 TPS 就给多少并发**。反推工具：`python -m tools.dev.capacity --tps 3000 --delay-ms 80`

> 完整数据与口径见 [docs/开发手册/设计方案/平台公共/04-高 TPS 与性能.md](docs/开发手册/设计方案/平台公共/04-高%20TPS%20与性能.md)。

## 目录导览（docs/ 按三通道组织）

| 通道 | 路径 | 给谁 |
|---|---|---|
| **用户**（用挡板联调） | [docs/用户手册/](docs/用户手册/README.md) | [快速开始](docs/用户手册/快速开始.md) + [脚本 API 速查](docs/用户手册/脚本API速查.md) |
| **开发**（改平台） | [docs/开发手册/](docs/开发手册/README.md) | [设计方案/](docs/开发手册/设计方案/README.md)（地基+六协议+多语言）、[testing](docs/开发手册/testing.md)、[adr](docs/开发手册/adr/README.md) |
| **运维**（跑平台值班） | [docs/运维手册/](docs/运维手册/README.md) | 端口资源 / 指标阈值 / 症状处置 / 配置速查 |
| **共享** | [architecture/](docs/architecture/架构总览.md)（一页架构卡）、[security.md](docs/security.md) | 全员 |
| 其余 | [tools/](tools/README.md)（工具）、`CLAUDE.md`（项目约定）、`CONTEXT.md`（术语） | 协作者 |

| 路径 | 内容 |
|---|---|
| `impl/` | 按实现分桶：`java/`（含 `framework/<宿主>/` 增量）、`go/` `rust/` `openresty/`、`testdata/` |
| `scripts/` | 各模式交易组 zip（`*.zip` 被 gitignore 放行） |

完整导览：[docs/README.md](docs/README.md)（三通道导航 + 文档地图）。

## 参与开发

提交约定、分支、验证纪律见 [CONTRIBUTING.md](CONTRIBUTING.md)；
本项目专属规则见 [CLAUDE.md](CLAUDE.md)。

## 许可

银行内部使用，未声明开源许可。
