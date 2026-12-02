# -*- coding: utf-8 -*-
"""anti_hardcode.py —— 源码反硬编码静态门禁：端口/主机/URL 字面量必须带豁免理由。

守护用户级「反硬编码」强制纪律的机器等价物（防意外回潮，不防故意绕过——
与零漂移指纹同定位）。判据全部由正则实算、零硬编码清单，堵三类最常见回潮：

  1) 监听端口字面量：port/PORT 关键字（前后均非字母）后隔 ≤5 个非字母数字
     字符出现 2-5 位数字。覆盖 `server.port=9090`、`-Dserver.port=8080`、
     `Number(process.env.PORT || 5173)` 等形态；`port: ${VAR}`／`port=0`
     （环境变量占位／临时端口）不产生命中。
  2) 主机字面量：127.0.0.1／0.0.0.0／localhost。
  3) 接口 URL 字面量：http(s):// 后跟非空主机路径。

命中即违规，除非该行或紧邻上一行带行内标记 `hardcode-exempt: <理由>`
（标记与代码同行演进，不会像行号清单那样漂移）。
理由必填：剥尾空白后 ≥4 字符且非占位词（n/a、tbd、- 等），否则该豁免本身判违规。
标记注释语法不限（# // <!-- --> 均可），只认标记文本；**.properties 无行内注释语法**，
标记必须单独占一行置于值行上方（整行 `#` 注释是 properties 唯一注释形式）——反例实测：
行尾标记会被 properties 解析器并入值，直接破坏 Maven Wrapper 引导（backend gate 阻断）。

两类排除：
  - 显式豁免（行内标记）：dev/preview 自有 socket 默认值、错误信息示例文案等
    「工具参数/文案」类，必须附具体理由；
  - 模式排除（判据内置，无需标记）：XML 命名空间／schemaLocation 标识行
    （含 xmlns／xsi:／schemaLocation 的行——是 schema 标识不是端点）。

扫描范围（源码与工具配置；文档不在范围——README/交接的示例命令属文档）：
  hermitix-orbit/（*.java／*.yml／*.yaml／*.properties／*.xml，排除 target）
  hermitix-web/src/（*.ts／*.tsx）
  hermitix-web/ 根（*.config.ts）
  scripts/（*.sh／*.ps1）
  .github/（*.yml）
`tools/`（门禁自身载体）与 *.json（无行内注释语法、标记约定不可用；包元数据
在发版评审人工把关）不在范围。

用法：python tools/srclint/anti_hardcode.py（cwd 无关，按本文件位置锚定仓库根）。
"""

import fnmatch
import os
import re
import sys

# 仓库根：从本文件位置向上查找含 tools/doclint/delivery_gate.py 的目录
# （结构锚定，不数层级、不依赖调用方 cwd，与 anchor_check.py 同一手法）
def find_repo_root(start):
    path = os.path.dirname(os.path.abspath(start))
    while True:
        if os.path.isfile(os.path.join(path, "tools", "doclint", "delivery_gate.py")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            raise SystemExit("反硬编码校验：未找到仓库根（缺少 tools/doclint/delivery_gate.py）")
        path = parent


REPO_ROOT = find_repo_root(__file__)

# 扫描范围：(相对仓库根的目录, 递归后缀元组)；不含 tools/（判据载体自身）
SCANS = [
    ("hermitix-orbit", ("*.java", "*.yml", "*.yaml", "*.properties", "*.xml")),
    ("hermitix-web/src", ("*.ts", "*.tsx")),
    ("hermitix-web", ("*.config.ts",)),
    ("scripts", ("*.sh", "*.ps1")),
    (".github", ("*.yml",)),
]
SKIP_DIRS = {"node_modules", "target", "dist", ".vite", "coverage", "build", ".evidence", ".tmp"}

URL_RE = re.compile(r"https?://[^\s'\"<>）】]+")
HOST_RE = re.compile(r"\b(?:127\.0\.0\.1|0\.0\.0\.0|localhost)\b")
PORT_RE = re.compile(r"(?<![A-Za-z])(?:port|PORT)(?![A-Za-z])[^A-Za-z0-9]{0,5}(\d{2,5})")
# XML 命名空间/schema 标识行：schema 标识不是端点地址，按模式排除
XML_NS_RE = re.compile(r"xmlns|schemaLocation|xsi:")
# 行内豁免标记：`hardcode-exempt: <理由>`（同行或紧邻上一行）
MARKER_RE = re.compile(r"hardcode-exempt:\s*(.*)$")
PLACEHOLDER_REASONS = {"", "n/a", "na", "none", "nil", "null", "-", "exempt", "exempted", "tbd", "todo", "x", "xx", "xxx"}
MIN_REASON_LEN = 4


def valid_reason(text):
    reason = text.strip()
    return len(reason) >= MIN_REASON_LEN and reason.lower() not in PLACEHOLDER_REASONS


def iter_scope_files():
    seen = set()
    for rel_dir, suffixes in SCANS:
        base = os.path.join(REPO_ROOT, rel_dir)
        if not os.path.isdir(base):
            continue
        for dirpath, dirnames, filenames in os.walk(base):
            dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
            for name in sorted(filenames):
                if not any(fnmatch.fnmatch(name, suf) for suf in suffixes):
                    continue
                path = os.path.join(dirpath, name)
                if path not in seen:
                    seen.add(path)
                    yield path


def main():
    files = list(iter_scope_files())
    if not files:
        print("反硬编码校验 FAIL：扫描范围为空——SCANS 配置漂移或目录缺失")
        return 1

    violations = []
    exempt = 0
    xml_ns = 0
    for path in files:
        rel = os.path.relpath(path, REPO_ROOT).replace(os.sep, "/")
        try:
            with open(path, encoding="utf-8") as f:
                lines = f.read().splitlines()
        except (OSError, UnicodeDecodeError) as exc:
            violations.append((rel, 0, "解码", "无法按 UTF-8 读取：%s" % exc))
            continue
        for idx, line in enumerate(lines):
            if XML_NS_RE.search(line):
                xml_ns += 1
                continue
            hits = [(kind, m) for kind, pattern in
                    (("端口", PORT_RE), ("主机", HOST_RE), ("URL", URL_RE))
                    for m in [pattern.search(line)] if m]
            marker = MARKER_RE.search(line)
            if marker is None and idx > 0:
                # 上一行标记只对「本行确有命中」时生效，避免无命中行被顺带豁免虚增计数
                if hits:
                    marker = MARKER_RE.search(lines[idx - 1])
            if marker is not None:
                if valid_reason(marker.group(1)):
                    exempt += 1
                elif hits:
                    violations.append((rel, idx + 1, "豁免", "hardcode-exempt 理由为空或占位词"))
                continue
            for kind, m in hits:
                violations.append((rel, idx + 1, kind, m.group(0)[:60]))

    if violations:
        print("反硬编码校验 FAIL：发现 %d 处未标记硬编码/无效豁免：" % len(violations))
        for rel, lineno, kind, snippet in violations:
            print("  %s:%d [%s] %s" % (rel, lineno, kind, snippet))
        print("处置：改由环境变量/配置注入；确属工具参数或文案的，行内加 // hardcode-exempt: <具体理由>")
        return 1

    print(
        "反硬编码校验 PASS：扫描 %d 个文件；未标记硬编码命中 0；显式豁免 %d 处（均带理由）；"
        "XML 命名空间/schema 行按模式排除 %d 处。" % (len(files), exempt, xml_ns)
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())