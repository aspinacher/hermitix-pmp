---
name: mechanical-refactor-hidden-references
description: 机械重命名/搬包后必须单独核对硬编码类名字符串，尤其是 classpath 资源清单
metadata:
  type: feedback
---

做**机械式重命名或搬包**（脚本批量替换 `package`/`import`/限定名）后，除了编译，
必须再单独核对**硬编码类名字符串的配置文件**。

**Why**：本次 hermitix-seed 重构连续踩到两次同一个陷阱——纯文本替换只覆盖 `.java` 里的
`package`/`import` 语句，而 `src/main/resources/META-INF/hermitix/builtin.json` 的
`entrypoints` 是**加载期反射**（`Class.forName`）的目标，不参与编译检查。第一次改名、
第二次搬包都因为漏改它，导致**内置生成器/输出端全部注册失败**：症状是
「未注册的生成器 xxx」「未注册的输出端 yyy」，一次性挂掉十几个测试类，
且报错信息离根因很远（容易误以为是打包或 classpath 问题）。
同类风险点：`pom.xml` 的 `<mainClass>`、启动脚本里的主类字符串、任何
`Class.forName` / 配置文件里的全限定名。

**How to apply**：改完机械替换后，先全仓 grep 一遍新包名前缀，确认没有「引用到已不存在
的旧包名」的残留；再专门看一遍反射入口与资源清单。判断标准不是「编译通过」，
而是**跑一次真正加载这些类的路径**（例如内置插件加载、`java -jar` 冒烟）。
