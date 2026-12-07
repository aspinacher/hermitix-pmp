# -*- coding: utf-8 -*-
"""input_guard.py —— 输入合成 API 静态禁入（dsh 全局「Ctrl 锁死」自查协同件）。

背景：协同会话 2026-12-07 通报多项目自测锁死 Ctrl 键（keydown 发了 keyup 没发）。
本工作区（hermitix-pmp）已自查无输入合成代码；本件把「将来有人加输入合成」
变成立刻可见的事：仓库一旦出现输入合成 API 字样即 FAIL，不等真锁死才发现。

判据（区分大小写，避免 XTest 误中 XxxTestService 类名——2026-12-07 实战教训）：
  SendInput( / keybd_event( / mouse_event( / SendKeys( / XTestFakeInput / XTestPress
  / VK_CONTROL / KEYEVENTF_KEYUP / KEYEVENTF_KEYDOWN
豁免：行尾带 `# input-synthesis-ok` 注释（文档叙述性提及不违规——本批「排查输入合成」
  的文档/检讨自身含这些字样，禁误伤）。

用法：python tools/srclint/input_guard.py（cwd 无关）；退出码 0＝无违规。
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))

# 输入合成 API 模式（区分大小写）
PATTERNS = [
    r"SendInput\s*\(",
    r"keybd_event\s*\(",
    r"mouse_event\s*\(",
    r"SendKeys\s*\(",
    r"SendKeysWait",
    r"XTestFakeInput",
    r"XTestPress",
    r"XTestRelease",
    r"VK_CONTROL",
    r"KEYEVENTF_KEYUP",
    r"KEYEVENTF_KEYDOWN",
    r"XSendEvent",
    r"xtest_fake_input",
]

EXEMPT = "input-synthesis-ok"
SCAN_EXTS = (".java", ".ts", ".tsx", ".js", ".py", ".rs", ".cs", ".sh", ".ps1", ".md")
SKIP_DIRS = ("node_modules", "target", ".git", "dist", "pages", "assets", "backup",
             "_doc-archive", ".task-memory", ".tmp", ".evidence")


def main():
    violations = []
    scanned = 0
    for root, dirs, files in os.walk(REPO):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for name in files:
            if not name.endswith(SCAN_EXTS):
                continue
            path = os.path.join(root, name)
            try:
                text = open(path, encoding="utf-8", errors="replace").read()
            except OSError:
                continue
            scanned += 1
            for lineno, line in enumerate(text.splitlines(), 1):
                # 自身豁免：本文件与叙述性排查文档含 API 字样不算违规（docstring/检讨）
                if EXEMPT in line or os.path.abspath(path) == os.path.abspath(__file__):
                    continue
                for pat in PATTERNS:
                    if re.search(pat, line):
                        rel = os.path.relpath(path, REPO)
                        violations.append((rel, lineno, pat, line.strip()[:90]))
    # 规则22⑨：非空断言——扫描文件数为 0 判失效不判通过
    if scanned == 0:
        print("INPUT_GUARD: FAIL（扫描文件数为 0，非空断言）")
        return 1
    if violations:
        print("INPUT_GUARD: FAIL（发现 %d 处输入合成 API，违反静态禁入）" % len(violations))
        for rel, lineno, pat, snippet in violations[:20]:
            print("  - %s:%d [%s] %s" % (rel, lineno, pat, snippet))
        print("处置：改用 UIA/InvokePattern/菜单命令等非合成输入；确需合成须加行尾 `# input-synthesis-ok` 豁免并说明")
        return 1
    print("INPUT_GUARD: PASS（扫描 %d 个文件，输入合成 API 0 处）" % scanned)
    return 0


if __name__ == "__main__":
    sys.exit(main())
