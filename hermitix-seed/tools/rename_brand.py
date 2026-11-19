"""重命名旧品牌名 → hermitgen（含「加一层 hermitgen」的包结构调整）。

一次性把全项目（源码 + 资源 + 文档 + 工程记忆）里的旧品牌名统一换成 hermitgen，
并把 Java 包根从 com.bb_docs.* 调整为 com.bb_docs.hermitgen.*。

遵守全局规则：不直连 bash/PowerShell。先预览后落盘，每步打印结果。

用法：
    python tools/rename_brand.py            # 预览（不落盘）
    python tools/rename_brand.py --apply    # 真正执行
"""

from __future__ import annotations

import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APPLY = "--apply" in sys.argv
SELF = Path(__file__).resolve()  # 本脚本自身不参与替换

# 源码根（这些目录下的 .java 需要做包名迁移）
JAVA_ROOTS = [ROOT / "src" / "main" / "java", ROOT / "src" / "test" / "java"]

# 不触碰的目录（IDE 本地状态等，交给 IntelliJ 自己刷新）
SKIP_DIRS = {"target", ".git", "output", ".idea", "node_modules", "__pycache__", "out", "build"}

TEXT_EXTS = {".java", ".py", ".md", ".xml", ".json", ".js", ".html", ".css", ".txt",
             ".yml", ".yaml", ".groovy", ".iml"}


def log(msg: str) -> None:
    print(msg, flush=True)


# ---------------------------------------------------------------------------
# 一、包名迁移：com.bb_docs.<x> → com.bb_docs.hermitgen.<x>
# ---------------------------------------------------------------------------

# 完整限定名（两侧都不是标识符字符，避免命中子串）
QUALIFIED = re.compile(r"(?<![A-Za-z0-9_.])(com\.bb_docs(?:\.[A-Za-z_][A-Za-z0-9_]*)*)(?![A-Za-z0-9_.])")


def new_pkg(qualified: str) -> str:
    """已含 hermitgen 层则原样返回，否则插入这一层。"""
    if qualified == "com.bb_docs.hermitgen" or qualified.startswith("com.bb_docs.hermitgen."):
        return qualified
    if qualified == "com.bb_docs":
        return "com.bb_docs.hermitgen"
    return qualified.replace("com.bb_docs.", "com.bb_docs.hermitgen.", 1)


def migrate_pkg(text: str) -> tuple[str, int]:
    count = 0

    def fix(m: re.Match) -> str:
        nonlocal count
        out = new_pkg(m.group(1))
        if out != m.group(1):
            count += 1
        return out

    return QUALIFIED.sub(fix, text), count


# ---------------------------------------------------------------------------
# 二、品牌名替换（顺序敏感：先长后短，避免子串被抢先替换）
# ---------------------------------------------------------------------------

BRAND = [
    ("AethixScript", "HermitScript"),
    ("com.bb_docs.builtin", "com.bb_docs.hermitgen.builtin"),
    ("aethixApi", "hermitgenApi"),
    ("AETHIX-", "HERMITGEN-"),
    ("aethix-pack.zip", "hermitgen-pack.zip"),
    ("aethix-fixed", "hermitgen-fixed"),
    ("aethix-e2e", "hermitgen-e2e"),
    ("aethix_jdbc", "hermitgen_jdbc"),
    ("META-INF/aethix/", "META-INF/hermitgen/"),
    (".aethix/", ".hermitgen/"),
    ("~/.aethix/", "~/.hermitgen/"),
    (".aethix", ".hermitgen"),
    ("aethix.yaml", "hermitgen.yaml"),
    ("aethix", "hermitgen"),
]


def brand_replace(text: str) -> tuple[str, bool]:
    out = text
    for old, new in BRAND:
        out = out.replace(old, new)
    return out, out != text


# ---------------------------------------------------------------------------
# 三、路径迁移
# ---------------------------------------------------------------------------

def plan_moves() -> list[tuple[Path, Path]]:
    """返回 (旧, 新) 列表。目录移动必须在新目录不存在时按子包逐个搬。"""
    moves: list[tuple[Path, Path]] = []

    # Java 包目录插入 hermitgen 层
    for base in JAVA_ROOTS:
        pkg_root = base / "com" / "bb_docs"
        if not pkg_root.is_dir() or (pkg_root / "hermitgen").is_dir():
            continue
        for child in sorted(pkg_root.iterdir()):
            if child.name == "hermitgen":
                continue
            moves.append((child, pkg_root / "hermitgen" / child.name))

    # 单文件改名
    for f in sorted(ROOT.rglob("*")):
        if not f.is_file() or set(f.parts) & SKIP_DIRS:
            continue
        rel = f.relative_to(ROOT)
        if f.name == "aethix.yaml":
            moves.append((f, f.with_name("hermitgen.yaml")))
        elif f.name == "AethixScript.java":
            moves.append((f, f.with_name("HermitScript.java")))
        elif f.name == "aethix-project.md":
            moves.append((f, f.with_name("hermitgen-project.md")))
        elif len(rel.parts) >= 3 and rel.parts[-3:-1] == ("META-INF", "aethix"):
            moves.append((f, f.parent.parent / "hermitgen" / f.name))
    return moves


def apply_moves(moves: list[tuple[Path, Path]]) -> None:
    # 先建目标父目录，再逐个搬（目录搬迁要保证父目录已就位）
    for old, new in sorted(moves, key=lambda p: len(p[1].parts)):
        new.parent.mkdir(parents=True, exist_ok=True)
        old.rename(new)
        log(f"  移动 {old.relative_to(ROOT)}  ->  {new.relative_to(ROOT)}")


def plan_text() -> list[Path]:
    out = []
    for dirpath, dirnames, filenames in os.walk(ROOT):
        d = Path(dirpath)
        if set(d.relative_to(ROOT).parts) & SKIP_DIRS:
            dirnames[:] = []
            continue
        for fn in filenames:
            f = d / fn
            if f.suffix.lower() in TEXT_EXTS:
                out.append(f)
    return sorted(out)


def in_java_root(p: Path) -> bool:
    return any(r in p.parents for r in JAVA_ROOTS)


def rewrite_text() -> list[Path]:
    changed = []
    for f in plan_text():
        if f == SELF:
            continue
        try:
            text = f.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            continue
        before = text
        text, _ = brand_replace(text)
        if in_java_root(f):
            text, _ = migrate_pkg(text)
        if text != before:
            changed.append(f)
            if APPLY:
                f.write_text(text, encoding="utf-8", newline="")
            log(f"  {'改' if APPLY else '将改'} {f.relative_to(ROOT)}")
    return changed


def main() -> int:
    log(f"模式：{'执行落盘' if APPLY else '预览（不加 --apply 不落盘）'}")
    moves = plan_moves()
    log(f"== 路径迁移（{len(moves)} 处） ==")
    for old, new in moves:
        log(f"  {old.relative_to(ROOT)}  ->  {new.relative_to(ROOT)}")
    if APPLY:
        log("== 执行路径迁移 ==")
        apply_moves(moves)

    log("== 内容替换 ==")
    changed = rewrite_text()
    log(f"合计：{len(moves)} 处路径，{len(changed)} 个文件内容")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
