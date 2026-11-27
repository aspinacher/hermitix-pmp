# hermitix-kit

> **公共辅助工具箱**（Go，CLI 名 `hx`）——整合 load / mock / seed / orbit 四项目的辅助工具，通用化适配（统一技术风格规范 §6）。版本 v0.1.0。

## 这是什么

- 命令模型：`hx <domain> <action>`，domain ∈ {load, mock, seed, orbit, common}；
- 依赖纪律：仅 spf13/cobra（及轻量传递依赖）+ 标准库，禁重依赖；
- 子命令含构建、环境体检、造数透传、挡板起停与端到端冒烟、验证式替换、依赖版本查询等。

## 快速开始

```bash
go build -o bin/hx.exe ./cmd/hx      # 产物 bin/hx.exe（已 gitignore）
bin/hx.exe doctor                    # 环境体检
bin/hx.exe build --project hermitix-mock --module java   # 构建（内置内存守护）
bin/hx.exe tools list                # 辅助工具注册表
bin/hx.exe file replace <文件> <旧> <新> 2   # 验证式替换：不命中/次数不符即失败
bin/hx.exe deps org.apache.groovy:groovy   # 中央仓库版本查询（带重试）
bin/hx.exe seed run cli run <脚本.groovy> -w <工作区>   # 启动 seed 造数
bin/hx.exe mock run httpServer -b    # 起 mock 挡板（后台）
bin/hx.exe mock e2e-smoke            # mock 端到端冒烟（40 项基线）
.\scripts\release.ps1 -Version v0.1.0   # 单文件发布：版本注入+zip+sha256
```

## 目录结构

| 目录 | 内容 |
|---|---|
| `cmd/hx/` | CLI 入口 |
| `internal/` | exec（子进程环境：JAVA_HOME 定位 JDK 25 + bin 前置）/ mockops / … |
| `config/` | tools.yml（辅助工具注册表）/ projects.yml |
| `scripts/` | release.ps1（发布：版本注入 + zip + sha256） |
| `../docs/` | 方案文档（工作区根六册树，本项目为 `工具箱-` 前缀件；原位 `docs/` 已清空，旧稿归档只读） |

## 测试

```bash
go test ./...
```

## 文档

- 项目定位与工程规范：`../docs/01_产品定位/00_导读/工具箱-项目定位与能力清单-v1.md`、`../docs/02_架构规制/30_卫星工程规范/工具箱-项目级工程规范-v1.md`、`../docs/04_过程协作/20_卫星批次门禁/工具箱-批次与门禁-v1.md`
- 旧设计稿（归档只读，非规格）：`../_doc-archive-2026-11-25/hermitix-kit-docs/`
