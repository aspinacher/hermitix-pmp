#!/usr/bin/env python3
"""yaml_audit.py —— 仓库 YAML 深度解析门禁（compose 结构断言＋CI 同构断言）。

依赖 PyYAML（bundled python 无内置，一次性隔离安装，不入库）：
    python -m pip install --target .tmp/pylibs PyYAML
缺库时本工具显式提示安装命令并 exit 2（禁静默跳过＝禁假绿）。
"""
import io
import os
import re
import sys

ANCHOR = os.path.join("product", "prototypes", "tools", "build.py")


def find_repo_root():
    """从当前工作目录逐级上跳找锚文件（带上限，杜绝死循环）。

    不用 __file__/abspath 链：本会话实测该写法在 execSync 直跑场景会挂起，
    根因未明（同逻辑在别处正常）——按止损纪律换稳妥实现并留此注记。
    """
    path = os.getcwd()
    for _ in range(8):
        if os.path.isfile(os.path.join(path, ANCHOR)):
            return path
        parent = os.path.dirname(path)
        if parent == path:
            break
        path = parent
    raise SystemExit("yaml_audit: 未找到仓库根（缺少 " + ANCHOR + "）")


def load_yaml(repo):
    libs = os.path.join(repo, ".tmp", "pylibs")
    if os.path.isdir(libs):
        sys.path.insert(0, libs)
    try:
        import yaml
    except ImportError:
        print("yaml_audit: 缺 PyYAML——执行: python -m pip install --target .tmp/pylibs PyYAML")
        raise SystemExit(2)
    return yaml


def main():
    repo = find_repo_root()
    yaml = load_yaml(repo)
    errors = []

    compose_rel = os.path.join("scripts", "deploy", "env", "docker-compose.template.yml")
    raw = io.open(os.path.join(repo, compose_rel), encoding="utf-8").read()
    try:
        compose = yaml.safe_load(raw)
    except Exception as exc:
        errors.append("compose YAML 不可解析: %s" % exc)
        compose = {}
    svcs = compose.get("services", {}) or {}
    for need in ("mysql", "kafka"):
        if need not in svcs:
            errors.append("compose 缺 service: %s" % need)
    vols = set((compose.get("volumes", {}) or {}).keys())
    for need in ("hermitix-mysql-data", "hermitix-kafka-data"):
        if need not in vols:
            errors.append("compose 缺 volume: %s" % need)
    for name, svc in svcs.items():
        for port in svc.get("ports", []) or []:
            if not str(port).startswith("127.0.0.1:"):
                errors.append("compose %s 端口未仅绑回环: %s" % (name, port))
        if "healthcheck" not in svc:
            errors.append("compose %s 缺 healthcheck" % name)
    required = re.findall(r"\$\{([A-Z_]+):\?required\}", raw)
    if len(required) < 9:
        errors.append("compose required 变量不足 9 个: %d" % len(required))

    ci_raw = io.open(os.path.join(repo, ".github", "workflows", "ci.yml"), encoding="utf-8").read()
    try:
        ci = yaml.safe_load(ci_raw)
    except Exception as exc:
        errors.append("ci.yml YAML 不可解析: %s" % exc)
        ci = {}
    jobs = ci.get("jobs", {}) or {}
    for need in ("deliverables", "prototype", "backend", "frontend"):
        if need not in jobs:
            errors.append("CI 缺 job: %s" % need)
    for jname, job in jobs.items():
        for step in job.get("steps", []) or []:
            if "run" not in step and "uses" not in step:
                errors.append("CI job %s 有空步骤" % jname)
    if "PYTHONUTF8" not in (ci.get("env") or {}):
        errors.append("CI env 缺 PYTHONUTF8")
    # 同构判定按工具文件名集合：CI prototype job 在 product/prototypes 下用短路径
    # （tools/build.py），本地用全路径——同一命令的两种合法写法。
    ci_names = set(os.path.basename(c) for c in re.findall(r"python ([\w./]+\.py)", ci_raw))
    local_text = io.open(os.path.join(repo, "scripts", "verify-all.sh"), encoding="utf-8").read()
    local_names = set(os.path.basename(c) for c in re.findall(r"python ((?:tools|product)[\w./]+\.py)", local_text))
    if ci_names != local_names:
        errors.append("CI 与本地门禁不一致: ci_only=%s local_only=%s" % (
            sorted(ci_names - local_names), sorted(local_names - ci_names)))

    print("YAML 机检：compose 结构断言＋ci.yml 同构断言")
    for e in errors:
        print("  " + e)
    if errors:
        print("YAML_AUDIT: FAIL %d 处" % len(errors))
        return 1
    print("YAML_AUDIT: PASS（compose 结构＋CI 同构断言全过）")
    return 0


if __name__ == "__main__":
    sys.exit(main())

