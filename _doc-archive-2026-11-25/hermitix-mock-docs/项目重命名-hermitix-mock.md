# 项目重命名记录：hermitix-mock

> **本次改名（2026-11-16）**：`hermitsim` → **`hermitix-mock`**
> **Java 包**：`com.bb_docs.hermitsim` → **`com.bb_docs.hermitix`**
> 执行方式：`hutil rename hermitix-mock --pkg com.bb_docs.hermitix --apply`
> （工具本体在同一次改造中参数化，见 §三）

---

## 一、这次改了什么

| 场景 | 旧 | 新 |
|---|---|---|
| 项目全称（Maven 工件 / jar / 展示名） | hermitsim | **hermitix-mock** |
| Java 包 / 模块路径 | com.bb_docs.hermitsim | **com.bb_docs.hermitix** |
| 宿主入口类 | HermitsimApplication | **HermitixApplication** |
| 配置前缀 | `hermitsim.` | **`hermitix.`** |
| 环境变量 | `HERMITSIM_` | **`HERMITIX_`** |
| Go module | hermitsim/hutil | **hermitix/hutil** |

改名清单 14 项（git mv 保留历史）：5 个包目录（main + test + 3 宿主）、4 个类文件名、
重命名记录文档（按新全称命名）、2 个记忆文件、.iml。

**内容替换**：428 个文件 / 1906 处；**含 zip 内嵌脚本**（交易组里的 `*.groovy` 引用宿主类包名，
不解包改掉就加载失败）。

**验证**：编译 SUCCESS · 全量单测 EXIT=0 · docs 守卫通过 · packaging 守卫 6/6
（含三宿主构建）· 真机起 httpServer 打请求 200。

---

## 二、为什么包名短形、工件名全称

Java 包名**不能带连字符**（`hermitix-mock` 非法），故包取末段短形 `hermitix`；
Maven artifactId / jar 文件名 / 展示名没有这个限制，用项目全称 `hermitix-mock`。
包根之外的层级（`com.bb_docs`）由需求指定，不随项目名变。

---

## 三、下次改名：一条命令

```bash
hutil rename <新项目名> [--pkg <Java 包根>] [--old <旧短形>] [--apply]
```

**默认干跑**（不写一个字节）：先打印**派生摘要**（人核），再列内容替换清单与全部改名对；
确认无误后加 `--apply` 才真改。

```
$ hutil rename acme-stub --pkg com.bb_docs.acme
=== 命名规范（派生自新项目名） ===
项目名   hermitsim  ->  acme-stub
包名     com.bb_docs.hermitsim  ->  com.bb_docs.acme
类前缀   Hermitsim  ->  Acme
配置前缀 hermitsim.  ->  acme.
环境变量 HERMITSIM_  ->  ACME_
jar      hermitsim-1.0.0.jar  ->  acme-stub-1.0.0.jar
展示名   Hermitsim  ->  Acme Stub
```

### 派生规则（唯一出处：`tools/hutil/cmd/renameproject/names.go`）

| 场景 | 规则 | 例（名字=acme-stub，包=com.bb_docs.acme） |
|---|---|---|
| Maven 工件 / jar | **项目全称** | acme-stub / acme-stub-1.0.0.jar |
| Java 包 / 模块路径 | `--pkg` 指定的包根 | com.bb_docs.acme |
| 类名前缀 | 包根末段首字母大写 | Acme |
| 配置前缀 | 包根末段 | acme. |
| 环境变量 | 包根末段大写 + 下划线 | ACME_ |
| 展示名 | 项目名逐段大写 | Acme Stub |

旧侧三元组（artifactId / groupId / version）**从 `pom.xml` 自动读**，不必手敲；
读不到时用 `--old` 或默认值兜底。

### 工具做了什么（两维，缺一不可）

1. **内容替换**：按上表逐条替换（长 token 优先——类名/jar 名/artifactId 三条靠它才不错位）；
   覆盖 `*.java/*.go/*.rs/*.xml/*.yaml/*.md/*.groovy/*.lua/*.json/*.sh` 等文本类型；
   **二进制一个字节不读**；非 UTF-8 文本**跳过不猜编码**；
   **`scripts/**/*.zip` 解包改 `*.groovy` 的 import**（改坏不留半成品）。
2. **文件 / 目录改名**：**逐段**改路径（包目录 `com/bb_docs/hermitsim` → `.../hermitix`），
   **基名也改**（`HermitsimApplication.java` → `HermitixApplication.java`）；
   tracked 文件走 **git mv**（保留重命名历史，否则上百文件的 diff 全是删+增）。

### 安全属性（不可妥协）

- **默认 --dry-run**：这是本仓库最有破坏性的工具，误跑一次代价是「整个工作区被批量替换」。
- 排除项：重命名工具自身源码（含映射表，改坏会毁规则）、本记录文档（它的
  「旧→新」两列是**被记录的对象**，不是待改的残留——但**文件名仍会改**）。

---

## 四、改名后的自查清单

```bash
hutil build compile                 # 包目录移动后 import 是否全对上
hutil build test                    # 全量单测
hutil docs                          # 文档守卫（死链：导航里的旧链接）
hutil packaging                     # 打包守卫（含三宿主构建）
hutil dist                          # 安装包（jar 名会跟着变）
```

再做一次真机：起 `httpServer` → 打一笔样例交易 → `/status` 与 `/metrics` 正常。

**易漏的两处**（本次都踩了）：

- **Go module 名**不属 Java 包体系，工具的默认规则改不到它——要单独改
  `tools/*/go.mod` 与对应 import（本次：`hermitsim/hutil` → `hermitix/hutil`）。
- **IDE 配置**（`.idea/`、`*.iml`）不在 git 跟踪范围，工具不会碰——本机自己改。
