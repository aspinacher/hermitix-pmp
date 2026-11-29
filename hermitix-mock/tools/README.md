# tools/ — 辅助工具

本目录只保留可独立使用的 Go 工具与 Maven 离线配置模板；项目构建、测试和打包统一从仓库根的 Maven Wrapper 进入。

## 工具清单

```
tools/
├── loadclient/                    # 非 GIL 压测客户端
├── testkit/                       # 测试辅助小工具（Go）
├── settings-offline.xml.template  # 内网 Maven 镜像模板（无公网环境用，用法见文件头注释）
└── README.md
```

## 项目构建命令

```bash
./mvnw clean compile           # 编译
./mvnw test                    # 测试
./mvnw clean package           # 打 fat jar
./mvnw clean package -P micronaut  # 叠加 Micronaut 宿主
./mvnw clean package -P quarkus    # 叠加 Quarkus 宿主
```

Windows 使用 `mvnw.cmd`。Go 子模块分别在各自目录执行 `go test ./...`，不作为 Java 项目的统一构建入口。

## 挡板运行模式（`--mode=`，互斥）

`httpServer` / `tcpServer` / `mqServer` / `warServer` / `jobServer` / `proxyServer` / `kafkaServer` / `mqttServer` / `fileServer` ——
各自读 `application-<mode>.yaml`，脚本目录 `scripts/<mode>/`。
