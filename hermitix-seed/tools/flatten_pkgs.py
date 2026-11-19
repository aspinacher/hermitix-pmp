"""把过度细分的包扁平化（见本次重构：目录结构太复杂）。

kernel 下 gen/seed/naming 三个子包合计才 20 个文件 814 行，拆分没有收益，
反而让 import 变长、阅读要靠跳转；plugin.builtin 下 gen/sink/dialect 同理。
合并为单一父包。

spi / spi.model **故意不合并**：那是面向第三方插件作者的 API 表面，
docs/23 插件开发指南按这个分界描述，合并会破坏对外契约。

用法：
    python tools/flatten_pkgs.py            # 预览（不落盘）
    python tools/flatten_pkgs.py --apply    # 执行
"""

from __future__ import annotations

import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APPLY = "--apply" in sys.argv

MAIN = ROOT / "src" / "main" / "java" / "com" / "bb_docs" / "hermitgen"
TEST = ROOT / "src" / "test" / "java" / "com" / "bb_docs" / "hermitgen"

ROOT_PKG = "com.bb_docs.hermitgen"

# 父包（相对 hermitgen 根的路径） -> 要并入父包的子包
MERGES = {
    "kernel": ["gen", "seed", "naming"],
    "plugin/builtin": ["gen", "sink", "dialect"],
}


def log(msg: str) -> None:
    print(msg, flush=True)


def parent_pkg_of(parent: str) -> str:
    return ROOT_PKG + ("." + parent.replace("/", ".") if parent else "")


def move_files() -> int:
    moved = 0
    for parent, subs in MERGES.items():
        for base in (MAIN, TEST):
            dest = base / parent
            if not dest.is_dir():
                continue
            for sub in subs:
                sub_dir = base / parent / sub
                if not sub_dir.is_dir():
                    continue
                for f in sorted(sub_dir.glob("*.java")):
                    if f.name == "package-info.java":
                        continue
                    target = dest / f.name
                    if target.exists():
                        log(f"  !! 目标已存在，跳过：{target.name}")
                        continue
                    if APPLY:
                        shutil.move(str(f), str(target))
                    moved += 1
                if APPLY:
                    sub_dir.rmdir()
    return moved


def rewrite_refs() -> int:
    fixed = 0
    for parent, subs in MERGES.items():
        pkg = parent_pkg_of(parent)
        for base in (MAIN, TEST):
            if not base.is_dir():
                continue
            for f in sorted(base.rglob("*.java")):
                text = f.read_text(encoding="utf-8")
                before = text
                for sub in subs:
                    src = pkg + "." + sub
                    if src not in text:
                        continue
                    # import com.x.<父>.<子>.Y; -> import com.x.<父>.Y;
                    text = text.replace("import " + src + ".", "import " + pkg + ".")
                    # 其它限定名 com.x.<父>.<子>.Y -> com.x.<父>.Y
                    text = text.replace(src + ".", pkg + ".")
                    # 被搬上来的文件：package 声明去子包层级
                    text = re.sub(r"^package " + re.escape(src) + r";",
                                  "package " + pkg + ";", text, count=1, flags=re.M)
                if text != before:
                    fixed += 1
                    if APPLY:
                        f.write_text(text, encoding="utf-8", newline="")
                    log(f"  {'改' if APPLY else '将改'} {f.relative_to(ROOT)}")
    return fixed


def merge_parent_info() -> None:
    """保留父包 package-info，删除子包的（已被 move 忽略，这里补删）。"""
    for parent in MERGES:
        for base in (MAIN, TEST):
            for sub in MERGES[parent]:
                p = base / parent / sub / "package-info.java"
                if p.exists():
                    if APPLY:
                        p.unlink()
                    log(f"  {'删' if APPLY else '将删'} {p.relative_to(ROOT)}")


def main() -> int:
    log(f"模式：{'执行落盘' if APPLY else '预览（不加 --apply 不落盘）'}")
    for parent, subs in MERGES.items():
        pkg = parent_pkg_of(parent)
        log(f"== 合并 {pkg}.{{{','.join(subs)}}} → {pkg} ==")
    merge_parent_info()
    moved = move_files()
    log(f"-- 移动 {moved} 个文件；重写引用 --")
    fixed = rewrite_refs()
    log(f"合计：移动 {moved} 个文件，改 {fixed} 个文件的包声明/导入")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
