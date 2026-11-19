# 脚本 zip 包示例（新栈第一等形态）

一个 zip 文件 = 一个可跑测试：`scenario.yaml` + 脚本 + 数据文件。
引擎**不解压**就能按后缀认出脚本形态（jar/groovy/lua），桌面场景列表
里 zip 直接可见可跑。

## 本示例的内容

```
examples/zip/
├── scenario.yaml    # lua 形态（显式写 type，也可以不写——按后缀认）
├── script.lua       # 打 mockserver 的 /health
└── data/
    └── baseUrl.dat  # 参数化（本地 .dat 通道）
```

## 打包（PowerShell，一条命令）

```powershell
Compress-Archive -Path examples/zip/scenario.yaml, examples/zip/script.lua, examples/zip/data `
  -DestinationPath examples/zip/lua-demo.zip -Force
```

> 注意：要把 `scenario.yaml`、`script.lua`、`data/` 放在 zip **根**上
> （引擎从包根读 scenario.yaml，脚本相对路径按包根解析）。
> `Compress-Archive -Path` 传多个条目时根结构正是如此。

## 跑

1. `tools\build\build.cmd all`（demo.jar 同理，zip 形态也支持 jar+配置）
2. `tools\build\build.cmd desktop`（起 serve + 桌面）
3. 把 `lua-demo.zip` 放进工作目录（或 `scenarios/` 子目录）→ 桌面
   "刷新列表" → 选中（显示 `zip 包(lua)`）→ "保存并启动"
4. 前提：mockserver 在 18080（`bin\mockserver.exe`）

CLI 等价：`Runner.run(<zip 路径>)`——CLI 与 serve 走同一条执行路径。

## 与单文件形态的关系

| | 单文件场景 | zip 包 |
|---|---|---|
| 适用 | 本地开发、脚本就在旁边 | **分发**：一个文件丢给执行机 |
| 脚本路径 | 相对场景文件所在目录 | 相对包根（展开目录） |
| 识别 | 文件扩展名 | zip 中央目录后缀（不解压） |
