---
name: java-do-is-a-reserved-word
description: Java 的 do 是保留字（老式 do-while），Go 的 Do 方法直接照搬会编译失败
metadata:
  type: feedback
---

**Java 的 `do` 是保留字**（老式 do-while 迭代语句，Java 5 起废弃但仍是关键字），
不能作方法名。从 Go 照搬接口时，`Do` → `do` 会直接编译失败：

```
error: 需要<标识符>
  public Result do(String step, Object req) {
```

**Why:** 2026-11-10 写 Java 版 http 驱动时踩到。错误信息完全指不到
真因——"需要<标识符>"看着像语法写错，实际是**方法名撞了关键字**。
我为此绕了远路：怀疑 `Result` 解析失败、怀疑 `HttpRequest` 同名冲突、
怀疑 javadoc 里的 `{@link}`，还去查了 api 包、写了最小复现文件才定位。

**How to apply:**
- Go → Java 搬接口时留意这些保留字：`do`、`while`（循环用的那个另说）、
  `record`（Java 14+ 是上下文关键字）、`var`/`yield`/`sealed`/`permits`
  （上下文关键字，部分位置合法）。
- 撞到"需要<标识符>"而代码看着没问题时，**先怀疑标识符撞了关键字**，
  而不是自己的语法。用最小复现文件 bisect（写个只有两行的小类），
  比盯着大文件看快得多。
- 命名替代：Go 的 `Do` 在 Java 侧用 `execute`（或 `invoke`/`call`）。
  注意这只是**驱动层内部**的方法名；公开 API（`Api` 接口）本来就叫
  `http`/`send`，不受影响。
- 同名 import 的坑另算：`java.net.http.HttpRequest` 与
  `com.bb_docs.hermitix.load.api.HttpRequest` 同名时，要么全限定名、要么改包名——
  那个的报错是"找不到符号"，比这个好认。

相关：[[cross-language-parity-needs-identical-inputs]]（搬语言时，
语言本身的限制也要一起搬）。
