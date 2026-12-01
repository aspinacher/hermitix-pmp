#!/usr/bin/env python3
"""零漂移指纹复核：连续两次全量重建的 sha256 快照比对。

用法：python product/prototypes/tools/zero_drift.py（任意工作目录均可，
路径按本文件位置解析仓库根，不依赖调用方的 cwd）
判定：两次重建快照一致 -> 退出码 0；出现漂移或重建失败 -> 退出码 1。

被 scripts/verify-all.sh、scripts/verify-all.ps1 与 .github/workflows/ci.yml
共用（单一实现，防止多入口漂移）。
"""

import hashlib
import os
import subprocess
import sys

# 仓库根：从本文件位置向上查找含 product/prototypes/tools/build.py 的目录
# （结构锚定，不数层级、不依赖调用方 cwd，也兼容 __file__ 为相对路径的调用方式）
def find_repo_root(start):
    path = os.path.dirname(os.path.abspath(start))
    while True:
        if os.path.isfile(os.path.join(path, "product", "prototypes", "tools", "build.py")):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            raise SystemExit("零漂移复核：未找到仓库根（缺少 product/prototypes/tools/build.py）")
        path = parent


REPO_ROOT = find_repo_root(__file__)
SNAPSHOT_TARGETS = (
    os.path.join("product", "prototypes", "pages"),
    os.path.join("product", "prototypes", "assets"),
    os.path.join("product", "prototypes", "index.html"),
)
BUILDER = os.path.join("product", "prototypes", "tools", "build.py")


def snap():
    fingerprints = {}
    for target in SNAPSHOT_TARGETS:
        path = os.path.join(REPO_ROOT, target)
        if os.path.isfile(path):
            files = [path]
        else:
            files = [
                os.path.join(dirpath, name)
                for dirpath, _, names in os.walk(path)
                for name in names
            ]
        for file_path in sorted(files):
            with open(file_path, "rb") as handle:
                fingerprints[file_path] = hashlib.sha256(handle.read()).hexdigest()
    return fingerprints


def main():
    before = snap()

    rebuild = subprocess.run(
        [sys.executable, os.path.join(REPO_ROOT, BUILDER)],
        capture_output=True,
        text=True,
        cwd=REPO_ROOT,
    )
    if rebuild.returncode != 0:
        sys.stderr.write(rebuild.stdout + rebuild.stderr)
        sys.exit("零漂移复核：重建失败")

    after = snap()
    drift = [path for path in before if before[path] != after[path]]
    verdict = "NONE（一致）" if not drift else "DRIFT: %s" % drift
    print("零漂移指纹：%d 文件，%s" % (len(before), verdict))
    sys.exit(1 if drift else 0)


if __name__ == "__main__":
    main()