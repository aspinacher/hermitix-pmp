"""M0 依赖兼容性 spike：在临时目录构造最小 Maven 工程，用 JDK 25 实跑
Groovy / POI / JavaFX，验证它们在 JDK 25 下能否编译并运行。

临时工程位于系统临时目录，不污染仓库。
遵守全局规则：不直连 bash/PowerShell，统一走 Python 辅助脚本。
用法：python tools/m0_spike.py
"""

from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

try:
    sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[union-attr]
except Exception:  # noqa: BLE001
    pass

GROOVY = "5.0.6"
POI = "5.5.1"
JAVAFX = "21.0.8"

POM = f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>spike</groupId>
  <artifactId>m0-spike</artifactId>
  <version>1.0</version>
  <properties>
    <maven.compiler.release>25</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>
  <dependencies>
    <dependency>
      <groupId>org.apache.groovy</groupId>
      <artifactId>groovy</artifactId>
      <version>{GROOVY}</version>
    </dependency>
    <dependency>
      <groupId>org.apache.poi</groupId>
      <artifactId>poi-ooxml</artifactId>
      <version>{POI}</version>
    </dependency>
    <dependency>
      <groupId>org.openjfx</groupId>
      <artifactId>javafx-controls</artifactId>
      <version>{JAVAFX}</version>
      <classifier>win</classifier>
    </dependency>
    <dependency>
      <groupId>org.openjfx</groupId>
      <artifactId>javafx-graphics</artifactId>
      <version>{JAVAFX}</version>
      <classifier>win</classifier>
    </dependency>
    <dependency>
      <groupId>org.openjfx</groupId>
      <artifactId>javafx-base</artifactId>
      <version>{JAVAFX}</version>
      <classifier>win</classifier>
    </dependency>
  </dependencies>
</project>
"""

SPIKE_JAVA = """
import groovy.lang.GroovyShell;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import java.io.ByteArrayOutputStream;

public class Spike {
    public static void main(String[] args) throws Exception {
        System.out.println("JDK              : " + System.getProperty("java.version")
                + " (" + System.getProperty("java.vm.name") + ")");

        Object sum = new GroovyShell().evaluate("(1..5).sum()");
        System.out.println("[Groovy  " + System.getProperty("spike.groovy", "?") + "] "
                + "eval (1..5).sum() = " + sum);

        try (SXSSFWorkbook wb = new SXSSFWorkbook()) {
            var sheet = wb.createSheet("t");
            sheet.createRow(0).createCell(0).setCellValue("你好, hermitgen");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            System.out.println("[POI     ] 写出 xlsx 字节数 = " + out.size());
        }

        Class<?> label = Class.forName("javafx.scene.control.Label", false,
                ClassLoader.getSystemClassLoader());
        System.out.println("[JavaFX  ] 类加载成功 = " + label.getName()
                + "  (module=" + label.getModule().getName() + ")");
    }
}
"""


def find_jdk25() -> Path | None:
    home = Path.home() / ".jdks"
    for d in sorted(home.glob("*25*")):
        if (d / "bin" / "java.exe").exists():
            return d
    return None


def find_mvn() -> Path | None:
    base = Path.home() / ".m2" / "wrapper" / "dists"
    for p in sorted(base.glob("*/**/bin/mvn.cmd")):
        return p
    return None


def run(cmd: list[str], cwd: Path, env: dict[str, str]) -> tuple[int, str]:
    p = subprocess.run(cmd, cwd=str(cwd), env=env, capture_output=True,
                       text=True, encoding="utf-8", errors="replace", timeout=900)
    return p.returncode, (p.stdout or "") + (p.stderr or "")


def main() -> int:
    jdk = find_jdk25()
    mvn = find_mvn()
    print("JDK 25:", jdk or "[未找到 ~/.jdks/*25*]")
    print("Maven :", mvn or "[未找到 wrapper mvn]")
    if not jdk or not mvn:
        print("缺少 JDK 25 或 Maven，无法执行 spike。")
        return 2

    env = dict(os.environ)
    env["JAVA_HOME"] = str(jdk)
    env["PATH"] = str(jdk / "bin") + os.pathsep + env.get("PATH", "")
    env["MAVEN_OPTS"] = "-Dfile.encoding=UTF-8"

    work = Path(tempfile.mkdtemp(prefix="hermitgen-m0-spike-"))
    print("临时工程:", work)
    (work / "pom.xml").write_text(POM, encoding="utf-8")
    src = work / "src" / "main" / "java"
    src.mkdir(parents=True)
    (src / "Spike.java").write_text(SPIKE_JAVA, encoding="utf-8")

    print("\n--- 1) 解析依赖 + 编译（release=25）---")
    code, out = run([str(mvn), "-q", "-B",
                     "compile",
                     "dependency:build-classpath",
                     "-Dmdep.outputFile=cp.txt"], work, env)
    print(out[-4000:] if out else "(无输出)")
    if code != 0:
        print(f"\n编译/解析失败，退出码={code}")
        print("临时工程保留在:", work)
        return 1

    cp_file = work / "cp.txt"
    cp = cp_file.read_text(encoding="utf-8").strip()
    full_cp = os.pathsep.join([str(work / "target" / "classes"), cp])

    print("\n--- 2) 运行（JDK 25）---")
    java = str(jdk / "bin" / "java.exe")
    code, out = run([java,
                     "--enable-native-access=ALL-UNNAMED",
                     "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                     "-Dfile.encoding=UTF-8",
                     "-Dspike.groovy=" + GROOVY,
                     "-cp", full_cp, "Spike"], work, env)
    print(out)
    print("\n运行退出码:", code)

    print("\n=== 结论 ===")
    verdict = {
        "JDK 25 编译通过": code == 0 or "[Groovy" in out,
        "Groovy " + GROOVY: "[Groovy" in out,
        "POI " + POI: "[POI" in out,
        "JavaFX " + JAVAFX: "[JavaFX" in out,
    }
    for k, v in verdict.items():
        print(f"  {'[OK]' if v else '[失败]'}  {k}")

    if code == 0:
        shutil.rmtree(work, ignore_errors=True)
        print("\n临时工程已清理。")
    else:
        print("\n临时工程保留在:", work)
    return 0 if code == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
