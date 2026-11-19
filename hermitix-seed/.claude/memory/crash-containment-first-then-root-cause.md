---
name: crash-containment-first-then-root-cause
description: 宿主类应用崩溃的处置次序——先隔离后根因；vendor 归档补丁的完整防呆清单
metadata:
  type: lesson
---

2026-11-17 DSH 一夜 9 次崩溃（7 host + 2 renderer）的处置沉淀。

- **崩溃分层看**：host 子进程 OOM（0xE0000008）是根因层；主进程 onexit 处理器抛未处理异常带崩整个应用是隔离层。
  修隔离（host 死→复用 vendor restoreHost 路径自动重启+窗口重挂、限次退避；renderer 死→reload 限次）先于根因见效；
  根因（vendor 会话态堆积）短期不可修，只加堆余量（--max-old-space-size=6144）降低频次。
- **动 vendor 归档前四查**：①熔断位——exe 内哨兵 dL7pKGdnNz796PbbjQWNKmHXBZaB9tsX 后跟 [版本][数量][ASCII '0'/'1']，
  EmbeddedAsarIntegrityValidation=OFF 才可改 asar；②按错误字符串定位代码——bundle 行号与运行时栈行号错位，不可信；
  ③补丁引用的作用域符号逐一核实存在；④锚点逐字节核对并带 expectCount 校验，跨版本必须重对（rc.1→rc.3 实测锚点未变但不可假设）。
- **staged 手术**：运行中的应用绝不就地改名/覆写；产物写旁路 → 逐文件 sha256 自校验 → Electron 自带 asar 读取器交叉验证 →
  退出应用后脚本换档（先备份 app.asar.bak-<时间戳>，换档后哈希复核，失败自动回滚）。
- **GUI 子系统进程退出码不可信**：pwsh `&` 不等待 GUI 进程、$LASTEXITCODE 为空；以输出完成标记（如 "[完成]"）判成败。
- 工具链与档案在 hermitix-seed 仓库 `方案文档/`（commit 479351b）：崩溃防治.md（档案+守则）、主程补丁/（方案+规格+引擎+换档脚本）。

相关：[[dont-write-unverified-root-cause]]、[[registered-gap-needs-new-symptom-treatment]]、[[deliverables-to-local-files]]
