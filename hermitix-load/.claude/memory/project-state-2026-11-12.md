---
name: project-state-2026-11-12
description: 会话收尾快照:桌面应用(GTK4 全原生)与工具链 Go 化全部落地,待用户布局复审;下次接手先看这里
metadata:
  type: project
---

2026-11-12 会话结束时 hermitix-load 的状态(java-impl 分支):

**1. GTK4 原生桌面应用已完整落地**(docs/15 §5.5 + docs/20,D0–D8 全 ✅):
`tools\build\build.cmd gtk` → `bin/hermitix-load-gtk.exe gui --native`。
三页(设计/运行/结果)、场景摘要四块、脚本编辑(校验+保存)、cairo 四图、
SLA 判定表(数据不足≠未达成)、多压测焦点切换、TDM 健康度行。
**全程无浏览器**(用户明确要求,推翻了 docs/15 §5.2/§5.4 的旧结论,文档已改写)。
关窗即停服务;绿色版交付 = exe + bin/gtk-runtime/(30 个 DLL 32.6MB,
由 tools/lib/gtkruntime 按导入闭包自动收集)。
**唯一待办:用户布局复审(L4)**——复审意见落到 docs/20 或直接改代码。

**2. tools/ 的 Python 已全部换成 Go**(B1–B6,18 个 .py 删除):
入口 `tools\build\build.cmd` / `test.cmd` / `java.cmd`(定位 go.exe → go run);
verify 系 10 个 = `go run ./tools/verify/<name>`;mockserver 43 项端点对拍等价;
verify 系 16 项真跑全过(含 linux 容器、DLL 现场编译、报表逐字节比对)。
verify_native(桌面应用七阶段冒烟)常驻可用。

**3. 遗留/注意**:
- **GUI 运行期间插件 DLL 被锁**:hermitix-load-gtk 起窗即加载 bin/plugins 下的
  协议插件,Windows 锁住已加载 DLL → verify_plugin 与任何插件重编译都会
  "删不掉旧 DLL"失败。先关 GUI 再跑插件相关验证(错误信息已指明原因)。
- GTK 启动时有无害尺寸告警(measure 336 vs 518),观察项
- verify_all 的 start_mock 沿用 py 语义(10 秒端口不通仍返回进程),有意保持
- examples/lua/scenario.yaml 的 script.path 二次拼接是既存坏示例,未动
- Java 并行实现仍在阶段 3 前(本会话未推进,见 project-java-impl-branch)

**How to apply:** 改桌面壳后必跑 `build.cmd gtk`(含 vet -tags gtk + DLL 收集);
改引擎后跑 `test.cmd` + `go run ./tools/verify/regress_all --no-linux`。

相关:[[project-构建环境]]、[[gotk4-native-shell-decisions]]、[[native-app-means-native-widgets]]、[[batch-cmd-ascii-only]]、[[project-java-impl-branch]]
