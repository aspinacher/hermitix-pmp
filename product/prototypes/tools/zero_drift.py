#!/usr/bin/env python3
"""零漂移指纹复核：连续两次全量重建的 sha256 快照比对。

用法（在仓库根执行）：python product/prototypes/tools/zero_drift.py
判定：两次重建快照一致 -> 退出码 0；出现漂移或重建失败 -> 退出码 1。

被 scripts/verify-all.sh 与 scripts/verify-all.ps1 共用（单一实现，防止两入口漂移）。
"""

import hashlib
import os
import subprocess
import sys

SNAPSHOT_TARGETS = (
    "product/prototypes/pages",
    "product/prototypes/assets",
    "product/prototypes/index.html",
)
BUILDER = os.path.join("product", "prototypes", "tools", "build.py")


def snap(root):
    fingerprints = {}
    for target in SNAPSHOT_TARGETS:
        path = os.path.join(root, target)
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
    root = os.getcwd()
    before = snap(root)

    rebuild = subprocess.run(
        [sys.executable, BUILDER], capture_output=True, text=True
    )
    if rebuild.returncode != 0:
        sys.stderr.write(rebuild.stdout + rebuild.stderr)
        sys.exit("零漂移复核：重建失败")

    after = snap(root)
    drift = [path for path in before if before[path] != after[path]]
    verdict = "NONE（一致）" if not drift else "DRIFT: %s" % drift
    print("零漂移指纹：%d 文件，%s" % (len(before), verdict))
    sys.exit(1 if drift else 0)


if __name__ == "__main__":
    main()