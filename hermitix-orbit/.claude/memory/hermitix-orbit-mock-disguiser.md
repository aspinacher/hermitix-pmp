---
name: hermitix-orbit-mock-disguiser
description: 挡板方向铁律：运行时用外部 disguiser，hermitix-orbit 只做挡板的管理台+配置台（部署/启停/状态/交易配置/下发），不自研运行时
metadata: 
  node_type: memory
  type: feedback
  originSessionId: dc7f1ca0-fd18-4bff-b3b9-e6b91cd38aed
  modified: 2026-10-26T04:25:20.260Z
---

**挡板（mock）方向铁律：disguiser 是运行时，hermitix-orbit 是管理台 + 配置台。**

- **Why**：用户 2026-10-25 连续两次纠偏 S-92 设计——先「挡板应该使用 disguiser 来实现而不是自己重新开发」，
  我仍按自研内置运行时写了一版设计册与 `MockRuntime`；随后用户再明确：「**方向错了，已经有开发好的
  挡板服务，当前项目负责的是管理挡板，配置挡板**」。即：运行时已存在（gitee.com/aspinacher/disguiser），
  平台的职责边界 = **管理**（实例部署/启停/状态）+ **配置**（交易规则、打包、下发），不是**实现**模拟本身。
- **How to apply**：S-92 及一切挡板相关设计，先问「管理与配置怎么做」，而不是「模拟引擎怎么实现」。
  一般化教训：**平台对既有成熟外部件（disguiser、JMeter、执行机）一律只做管理与编排，不重造运行时**——
  设计册里把「引入外部件」列为被否备选前，必须先确认这个外部件不是用户已经开发好的自家人。

## 附：交易脚本编辑器 = IDE，不是 AI 辅助（2026-10-26 定向）

- **用户原话**：「开发挡板交易的脚本需要集成 opencode 或开发一个类似的页面」→（我按 AI 辅助实现后）
  「**不是 ai 辅助编写代码，我需要的只是一个类似 vscode 的 ide**」。
- **结论**：挡板脚本的开发体验 = **类 VS Code 的单页 IDE**（交易树 + 多标签编辑器 + Ctrl+S +
  顶栏动作 + 状态栏；交易目录投影成 `transaction.yaml` / `main.groovy` 两个虚拟文件，所见即所发）。
  已实现的 opencode 转发/会话/消息/AI 抽屉/`mock:script` 权限**全部删除**。
- **一般化教训**：**用户说「集成某工具」时先问清要它的哪种能力**——「集成 opencode」可能是要
  「像 IDE 那样的工作台」而不是「AI 写代码」。把外部 AI 代理接进平台是重决定（口令、出网、
  会话状态），下手前先确认意图；一次做错要整体回滚，成本远高于先问一句。
- 实现落点：`app/plugins/mock/frontend/src/MockScriptIde.tsx`（页）+ `mockOps.ts`（编排共用）+
  `app/frontend/shared/src/CodeEditor.tsx`（**Monaco** 封装——用户 2026-10-26
  「可以使用 Monaco」批准由 CodeMirror 换掉；worker 本地打包零外链、经 `dependencyAlias` 一份依赖）。
- 相关：[[hermitix-orbit-no-hardcode]]（实例命令模板等落数据行，代码只填默认）、[[hermitix-orbit-build-env]]。

## 附：部署目标＝环境池（2026-10-26 定向，S-94）

- **用户原话**：「挡板**不支持部署到平台本机**，挡板支持**容器部署和虚拟机部署**（使用容器来模拟
  虚拟机），**部署挡板的环境也需要支持池化管理**」。
- **落地**：managed 实例 `nodeId` 必填（禁本机＝**选择面只列 REMOTE 机器**，后端不查 kind——不互读表）；
  `deploy_form`＝CONTAINER/VM；`mock_env_pool`(+`mock_env_pool_node`) **平台级**环境池；内置动作
  加容器形态两条（`docker run` / `docker rm -f`），**种子按名幂等**（老库能补齐新动作）。
- **教训**：挡板是**关联系统替身**，必须活在 **SUT 可达的独立环境**里——它不是平台的附属进程，
  起在平台本机＝让 SUT 依赖平台自身。一般化：**平台托管的外部件，部署目标要与其他被测链路同层，
  不能落在平台自己身上**。

关联：[[hermitix-orbit-plugin-system]]。
