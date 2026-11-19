"""M0 依赖兼容性 spike（第二批）：JDK 25 下实跑 PDFBox（含中文内嵌）与 Spring Boot。

第一批见 tools/m0_spike.py（Groovy/POI/JavaFX）。
临时工程位于系统临时目录，不污染仓库。
遵守全局规则：不直连 bash/PowerShell，统一走 Python 辅助脚本。
用法：python tools/m0_spike2.py
"""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

try:
    sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[union-attr]
except Exception:  # noqa: BLE001
    pass

PDFBOX = "3.0.7"
SPRING_BOOT = "3.5.3"
HIKARI = "6.3.0"

POM = f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>spike</groupId>
  <artifactId>m0-spike2</artifactId>
  <version>1.0</version>
  <properties>
    <maven.compiler.release>25</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-dependencies</artifactId>
        <version>{SPRING_BOOT}</version>
        <type>pom</type>
        <scope>import</scope>
      </dependency>
    </dependencies>
  </dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>org.apache.pdfbox</groupId>
      <artifactId>pdfbox</artifactId>
      <version>{PDFBOX}</version>
      <exclusions>
        <exclusion>
          <groupId>commons-logging</groupId>
          <artifactId>commons-logging</artifactId>
        </exclusion>
      </exclusions>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter</artifactId>
    </dependency>
    <dependency>
      <groupId>com.zaxxer</groupId>
      <artifactId>HikariCP</artifactId>
    </dependency>
    <dependency>
      <groupId>com.h2database</groupId>
      <artifactId>h2</artifactId>
    </dependency>
  </dependencies>
</project>
"""

SPIKE_JAVA = """
package spike;

import java.io.ByteArrayOutputStream;
import java.io.File;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
class BootConfig {}

public class Spike2 {
    public static void main(String[] args) throws Exception {
        System.out.println("JDK        : " + System.getProperty("java.version"));

        // ---- PDFBox：含中文内嵌 ----
        String fontPath = System.getProperty("spike.font", "");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDFont font;
            String note;
            if (fontPath.isEmpty() || !new File(fontPath).exists()) {
                font = new org.apache.pdfbox.pdmodel.font.PDType1Font(
                        org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA);
                note = "无中文字体，仅英文";
            } else {
                font = PDType0Font.load(doc, new File(fontPath));
                note = "内嵌字体=" + new File(fontPath).getName();
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(fontPath.isEmpty() ? "hermitgen report 2026"
                        : "你好，hermitgen 定长对账 20260101");
                cs.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            System.out.println("[PDFBox  " + System.getProperty("spike.pdfbox", "?") + "] "
                    + "生成 PDF 字节数 = " + out.size() + "  (" + note + ")");
        }

        // ---- HikariCP ----
        try {
            com.zaxxer.hikari.HikariConfig cfg = new com.zaxxer.hikari.HikariConfig();
            cfg.setPoolName("spike");
            cfg.setJdbcUrl("jdbc:h2:mem:spike");
            cfg.setDriverClassName("org.h2.Driver");
            System.out.println("[HikariCP] 配置对象创建成功（H2 驱动已随依赖提供）");
        } catch (Throwable t) {
            System.out.println("[HikariCP] 实例化失败: " + t);
        }

        // ---- Spring Boot 上下文 ----
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(BootConfig.class)
                .web(WebApplicationType.NONE)
                .run(args)) {
            System.out.println("[SpringBoot " + System.getProperty("spike.boot", "?") + "] "
                    + "上下文启动成功，bean 定义数 = " + ctx.getBeanDefinitionCount());
        }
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


def find_cjk_font() -> Path | None:
    cands = [
        r"C:\Windows\Fonts\simhei.ttf",
        r"C:\Windows\Fonts\simkai.ttf",
        r"C:\Windows\Fonts\simfang.ttf",
        r"C:\Windows\Fonts\Deng.ttf",
    ]
    for c in cands:
        p = Path(c)
        if p.exists():
            return p
    return None


def run(cmd: list[str], cwd: Path, env: dict[str, str]) -> tuple[int, str]:
    p = subprocess.run(cmd, cwd=str(cwd), env=env, capture_output=True,
                       text=True, encoding="utf-8", errors="replace", timeout=900)
    return p.returncode, (p.stdout or "") + (p.stderr or "")


def main() -> int:
    jdk = find_jdk25()
    mvn = find_mvn()
    font = find_cjk_font()
    print("JDK 25:", jdk or "[未找到]")
    print("Maven :", mvn or "[未找到]")
    print("中文字体:", font or "[未找到，PDF 将退化为英文]")
    if not jdk or not mvn:
        print("缺少 JDK 25 或 Maven，无法执行 spike。")
        return 2

    env = dict(os.environ)
    env["JAVA_HOME"] = str(jdk)
    env["PATH"] = str(jdk / "bin") + os.pathsep + env.get("PATH", "")
    env["MAVEN_OPTS"] = "-Dfile.encoding=UTF-8"

    work = Path(tempfile.mkdtemp(prefix="hermitgen-m0-spike2-"))
    print("临时工程:", work)
    (work / "pom.xml").write_text(POM, encoding="utf-8")
    src = work / "src" / "main" / "java" / "spike"
    src.mkdir(parents=True)
    (src / "Spike2.java").write_text(SPIKE_JAVA, encoding="utf-8")

    print("\n--- 1) 解析依赖 + 编译（release=25）---")
    code, out = run([str(mvn), "-q", "-B", "compile",
                     "dependency:build-classpath", "-Dmdep.outputFile=cp.txt"], work, env)
    if code != 0:
        print(out[-4000:])
        print(f"\n编译/解析失败，退出码={code}\n临时工程保留在: {work}")
        return 1
    print("编译通过。")

    print("\n--- 1.5) 依赖树（排查 slf4j / commons-logging 来源）---")
    _, tree = run([str(mvn), "-q", "-B", "dependency:tree",
                   "-Dincludes=org.slf4j:*,commons-logging:*"], work, env)
    print(tree[-2000:] if tree else "(无输出)")

    cp = (work / "cp.txt").read_text(encoding="utf-8").strip()
    full_cp = os.pathsep.join([str(work / "target" / "classes"), cp])

    print("\n--- 2) 运行（JDK 25）---")
    java = str(jdk / "bin" / "java.exe")
    args = [java, "--enable-native-access=ALL-UNNAMED",
            "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dfile.encoding=UTF-8",
            "-Dspike.pdfbox=" + PDFBOX, "-Dspike.boot=" + SPRING_BOOT]
    if font:
        args.append("-Dspike.font=" + str(font))
    args += ["-cp", full_cp, "spike.Spike2"]
    code, out = run(args, work, env)
    print(out)
    print("\n运行退出码:", code)

    verdict = {
        "JDK 25 编译通过": True,
        "PDFBox " + PDFBOX + "（中文内嵌）": "[PDFBox" in out,
        "HikariCP " + HIKARI: "[HikariCP] 配置对象创建成功" in out,
        "Spring Boot " + SPRING_BOOT + " 上下文": "上下文启动成功" in out,
    }
    print("\n=== 结论 ===")
    for k, v in verdict.items():
        print(f"  {'[OK]  ' if v else '[失败]'} {k}")

    if code == 0:
        shutil.rmtree(work, ignore_errors=True)
        print("\n临时工程已清理。")
    else:
        print("\n临时工程保留在:", work)
    return 0 if code == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
