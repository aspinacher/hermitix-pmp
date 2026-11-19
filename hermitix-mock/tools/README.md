# tools/ — 辅助工具

统一入口是 **hutil**（Go 单二进制，源码在 `tools/hutil/`）。本目录**没有 Python 脚本**——
原 `tools/*.py` 已于 M13 提交整体删除；手册里若见 `python -m tools.*` 一律换算成 `hutil <子命令>`。

## 工具清单

```
tools/
├── hutil/                         # 统一 CLI（Go）：build/run/packaging/docs/new-protocol/e2e-smoke/git/... 子命令
├── loadclient/                    # 非 GIL 压测客户端（hutil load-test --client go 使用）
├── testkit/                       # 测试辅助小工具（Go）
├── settings-offline.xml.template  # 内网 Maven 镜像模板（无公网环境用，用法见文件头注释）
└── README.md
```

## 常用命令（完整清单见根 CLAUDE.md「常用命令」）

```bash
hutil build compile          # 编译
hutil build test [-t 类名]   # 跑测试
hutil build coverage         # 覆盖率报告（target/site/jacoco/）
hutil build package          # 打 fat jar（-P micronaut/-P quarkus 叠加宿主，可重复）
hutil run httpServer         # 起挡板（九模式互斥）
hutil packaging              # 打包守卫（MR-JAR 属性 / 无残留资源 / 双宿主可构建）
hutil e2e-smoke              # 端到端冒烟（需先自建 fat jar：先 clean 再 package；不自行打包，缺 jar 直接退出）
hutil git commit -F .tmp/msg.txt   # 中文提交信息写文件，免转义
```

## 挡板运行模式（`--mode=`，互斥）

`httpServer` / `tcpServer` / `mqServer` / `warServer` / `jobServer` / `proxyServer` / `kafkaServer` / `mqttServer` / `fileServer` ——
各自读 `application-<mode>.yaml`，脚本目录 `scripts/<mode>/`。
