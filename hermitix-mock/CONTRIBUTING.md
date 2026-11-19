# 参与开发（CONTRIBUTING）

> 本文件写**怎么参与本项目**：环境、命令、提交约定、验证纪律。
> 项目专属的规则/目录约定见 [CLAUDE.md](CLAUDE.md)；术语见 [CONTEXT.md](CONTEXT.md)。

## 一、环境要求

| 项 | 要求 |
|---|---|
| JDK | 运行时 **21**（工具自动选「Netty 支持上限内的最高版本」）；源码级 release=21（见 adr/D5） |
| Maven | 用仓库自带 `mvnw`，**不要求全局安装** |
| Go / Rust | 仅改 `impl/go` / `impl/rust`（**在 `preview/multi-lang` 分支**）时需要（`go` / `cargo`） |
| Docker | 仅跑容器化压测（`tools.dev.container_perf`）时需要 |
| 网络 | **无公网也可构建**（离线可运行是硬约束） |

## 二、日常命令（统一走 Python，不用 bash）

> Windows 下 shell 不兼容（换行符/编码差异会造成假失败），**禁用 bash/PowerShell/cmd 直连命令**。

```bash
python -m tools.build compile          # 编译
python -m tools.build test             # 跑测试（可加 --test-class X）
python -m tools.build coverage         # 测试 + 覆盖率报告（target/site/jacoco/）
python -m tools.cov                    # 汇总各模块覆盖率
python -m tools.build clean            # 清 target/
python -m tools.build package          # 打 fat jar（**两个子命令分开调**——`tools.build` 一次只收一个 action，连写 `clean package` 会 argparse 报错退出 2）
python -m tools.run httpServer         # 起挡板服务

# 通用测试原语（Go 小工具，tools/ 内部用；一般不必手敲）
testkit wait-port -port 19999 -timeout 25   # 等端口可连接：通=0 / 不通=1 / 参数错=2
testkit utf8 < file.txt                    # 严格 UTF-8 校验并透传；非法序列=3 且不写 stdout
# 首次由 Python 侧 tools/utils/testkit.py 自动构建到 .tmp/testkit.exe（与 loadclient 同规矩）

# 守卫类（改完对应东西就跑）
python -m tools.dev.check_packaging    # 改 pom/换依赖后
python -m tools.dev.check_docs         # 改 docs 后（查必备文档/死链/导航）
python -m tools.dev.check_lang         # 改共享契约后（防三端并行实现腐烂）
python -m tools.dev.check_lang --anchor  # 改了 /__api 形状
python -m tools.dev.e2e_smoke          # 大改动后（真起进程，先 clean package）
python -m tools.dev.check_all          # 全量自证：上面几项一次跑齐（最慢，发布前用）
```

改完对应东西，跑上面与之相关的那几条；**发布前或准备推送前**跑 `check_all`
一次跑齐全部（仓库没有 CI，漏跑一条不会有东西响）。

完整清单见 [CLAUDE.md](CLAUDE.md) 的「常用命令」。

## 三、提交约定

- **每完成一个阶段就 commit**（结合 git 做增量审查与回退）。
- **中文提交信息必须写文件**再 `git_helper commit -F`：git-bash 的 GBK 代码页会
  静默毁掉全角标点、把 `\n` 转成真实换行，**且不报错、句子照样读得通**。
  ```bash
  python -m tools.dev.git_helper add <路径...>    # 按路径暂存，不要 -A
  python -m tools.dev.git_helper commit -F .tmp/msg.txt
  ```
- 写完自检：`bytes.decode('utf-8')` 严格解 + 数 `chr(0xFF0C)` 是否为 0（为 0 即被吞）。
- **别凭记忆断言"某条提交坏了"**。要判断就 `git log --format=%B -n 1 <sha>` 看原文：
  本会话我曾在正文其实完好（518 字）的提交上追加了一条"补说明"提交，纯属误判。

提交卫生自查（需要时跑）：
```bash
git log --format=%H%x00%s%x00%b | head -40   # 看每条的主题+正文
```
- **不要提交**：`scripts/**/*.zip` 之外的临时目录/包（zip 已被 gitignore 显式放行）。

## 四、验证纪律（本项目实测沉淀，重要）

1. **改完自己的修复再审一轮** —— 本会话多次在这里抓到自己的错。
2. **测试要有牙**：写完测试问「它能被写错的实现打破吗？」；不确定就**反向注入一个缺陷**试一次
   （本会话靠这个抓到 3 处恒真测试）。
3. **小改动只做针对性验证；全量 e2e 仅大改动或用户明确要求时跑。**
4. **昂贵命令只跑一次**，输出落 `.tmp/`（固定名、覆盖式）后读文件，不反复重跑。
5. **验运行时行为前，先确认产物含本次改动**（`unzip -p jar .../X.class | grep 新字段`）——
   本会话曾因 fat jar 没重打包，把"代码 bug"误诊一整轮。
6. **改公共函数前先 grep 全部调用方**（`grep -rn "函数名(" tools/`）——本项目
   `wait_port` 被 6+ 处调用，改它时差点给 MQ 探测引入回归。
7. **一个返回值不要承载两种语义**。本会话实例：`acquireTimeout()` 返回 false 兼有
   「没占位（不限制）」与「排队超时」两个含义，调用方无法区分 ⇒ `limit<=0` 也进了
   排队分支，4 个基础用例被误杀成"组级闸排队超时"。
8. **排队等待与执行超时必须是两段预算**，别用一个定时器覆盖全程。本会话因此修了
   三端同一条缺陷：排队被算进 `scriptTimeoutMs`，设了 `scriptMaxInflight` 的组
   并发一高就集体 500 —— 比不加闸更糟。
9. **跨端契约改动要三端同步，并用 e2e 守**（`e2e_lang_stub` 31 项）。
   只改一端 = 制造分叉，而且不会有人立刻发现。

详细纪律见 [docs/大模型使用规范-项目适配.md](docs/大模型使用规范-项目适配.md) 附录 C。

## 五、三端一致性（改共享契约时）

`仓库根` / `impl/go` / `impl/rust` 共享同一份 `transaction.yaml` 契约（后两者在 `preview/multi-lang` 分支；`main` 上只在本分支内改动不受影响）。
**任何一端的能力改动都要三端同步**，并以这两道守卫证明：

```bash
python -m tools.dev.check_lang        # 构建守卫
python -m tools.dev.e2e_lang_stub     # 五模式 31 项，Go↔Rust 同入参响应解码后一致
```

**反复出现的形态**：各册限制登记表里标「已解决」的项，常**只在一个端落实**。
查法：把那行拿去另两端 grep，且要 grep 到**行为**，不是只看有没有同名方法。

## 六、写文档

- 设计正文放 `docs/开发手册/设计方案/`（平台公共 = 地基、挡板运行时 = 六协议、多语言重构 = 演进方向）；
- **改行为请同步改文档**；
- 文档里给数字必须**标口径**（同机/容器、客户端/服务端），否则会驱动错误决策
  （本会话「声明式 ≈1.4×」的错误结论就是这么流传开的）。

### 相对路径别手数（本会话在此错了 3 次）

`docs/<通道>/*.md` 引用**同通道内**的子目录，不要加 `../`（如 `docs/开发手册/testing.md` 引
`设计方案/...` 同级）；跨通道才加（如 `docs/运维手册/04` 引 `../开发手册/设计方案/...`）。
写完直接跑守卫（它就是这条经验的固化版）：

```bash
hutil docs    # 必备文档在不在 / 全仓死链 / 新文档挂没挂导航
```
