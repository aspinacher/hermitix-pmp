---
name: project-renamed-to-hermitix-load
description: 项目 2026-11-15 从 hermitron 改名为 hermitix-load 的执行记录与下次改名的做法
metadata:
  type: project
---

# 项目改名：hermitron → hermitix-load（2026-11-15）

用户要求改名，并明确"**以后可能还会重命名，需要简单方便的重命名方式**"——
所以交付的不只是改名结果，还有**可复用的改名工具**。

## 下次改名的做法（三步）

```bash
go run ./tools/build/rename --from=<旧名> --to=<新名> --dry-run   # 1 审校
go run ./tools/build/rename --from=<旧名> --to=<新名> --apply     # 2 执行
tools/build/build.cmd all && tools/build/build.cmd verify          # 3 重建+全门槛
```

工具在 `tools/build/rename/`（单表驱动，规则都在 `buildRules` 里）。

## 命名的四种形态（--to 的第一段是核心词）

| 上下文 | 形态 | 例 |
|---|---|---|
| 文件/展示/管道/zip | 完整项目名（连字符） | `hermitix-load-desktop.exe` |
| Java 包 / C 符号 / 包目录 | 核心词 | `com.bb_docs.hermitix.load`、`hermitix_driver_open` |
| 环境变量 | 大写核心词 | `HERMITIX_ENGINE` |
| jar 清单键 | 核心词 + `-script` | `hermitix-script` |

**用户拍板**：Java 包要 `com.bb_docs.hermitix.load.` 开头（不是 hermitix_load，
也不是 hermitix-load——Java 包不能带连字符）。

## 13 项承面（改了名就全在这张表里）

Java 包 / jar 清单键 / APP_ID / C ABI 导出符号 / Prometheus 指标前缀 /
环境变量 / 示例包 / 界面配置 / 命名管道 / Go module / Cargo 包与二进制 /
安装包与目录 / 文档与记忆。

## 兼容策略：只进不出

- jar 清单键：新键 `hermitix-script`，**回落旧键 `hermitron-script`**
  （用户手里的 jar 脚本不失效）
- 界面语言配置：读 `.hermitix-load-ui.json`，**回落 `.hermitron-ui.json`**
- 其余（Java 包/C 符号/指标前缀/环境变量）不兼容——内部契约，两侧同仓
  同步重建，留兼容只会让改名永远做不完

## 工具的三个坑（都踩过）

1. **skipDirs 按目录名匹配会漏拍**——"build" 会把 `tools/build/` 整目录跳过；
   改成按相对路径精确判定（`java/build`、`bin`、`out`…）
2. **工具不能重写自己的源码**——里面有用法示例与变更记录，自改会把示例
   改成 `--from=<新名> --to=<新名>` 失真内容；已在跳过名单里
3. **示例用泛型**（`<旧名>/<新名>`）而不是写死本项目名，否则下次改名
   会把示例一起改掉

## 本次执行记录

四轮替换：主轮（hermitron→hermitix-load，212 文件）→ 纠正轮
（hermitix_load→hermitix，把误用下划线的包/符号改回核心词）→ 补拍轮
（修 skipDirs 漏拍后覆盖 tools/build/）→ 收尾（清单键统一、修非法 Java
包名 `hermitix-loadgate`、示例包统一 `com.bb_docs.hermitix.load.example`）。

验证：Java 181/181、C 插件全重编、demo.jar 新包重打、verify 五步门槛+
双冒烟全过、安装包 `out/hermitix-load-win64.zip`（74.2MB，包内目录
`hermitix-load/`）。

详细清单与规则表见 `docs/24-项目重命名指南.md`。
