---
name: no-backticks-in-heredoc-commands
description: 绝不用 heredoc / -c 传含反引号或中文的字符串给 shell——反引号会被当命令替换吃掉、GBK 控制台把中文弄花，已连错三次并弄坏过登记簿表格
metadata:
  node_type: memory
  type: feedback
---

**改文件内容不要经过 shell 命令**（`python -c "…"` / `bash <<'EOF'` /
`sed -i`），尤其当字符串里含**反引号**（`` ` ``）或中文。

**Why**：2026-11-02~03 一晚连错三次，每次都把内容弄坏：
1. 反引号被 shell 当**命令替换**吃掉——`` `ops_node` `` 变成空串，
   `` `0ee6565f` `` 报 `command not found`，正文里留下一串空洞
2. GBK 控制台把中文显示成乱码，还会让 `print` 直接抛
   `UnicodeEncodeError`
3. 最重的一次：改待办登记簿表格时，shell 把整行内容吃掉一半，
   S-173 / S-187 两行都被截断，只能 `git checkout` 还原重做

**How to apply**：
- **写文件内容一律用 Write 工具**（`Write(path, content)`），不走 shell
- 必须用脚本做**按行号/按锚点的替换**时，把**新内容先写进 `target/` 文件**，
  脚本只读文件、按索引替换——脚本本身不含中文和反引号
- 长 commit message 同理：先 `Write` 到 `target/commit-msg.txt`，再
  `git commit -F target/commit-msg.txt`
- 输出含中文时，别信控制台显示；要核对就写进 target/ 文件再读

关联：[[scratch-files-target-only]]、[[working-honesty-and-hygiene]]（落盘铁律在那儿）。
