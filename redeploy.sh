#!/bin/bash
set -e
cd /d/workspace/hermitix-pmp/hermitix-orbit
export JAVA_HOME='C:/Users/aspinacher/.jdks/jdk-25.0.5+8'
# 先用 maven 把各插件 jar 产出回 target/plugins（deploy 前置）
D:/SoftWare/apache-maven/bin/mvn -B -pl app/plugins/mock,app/plugins/ops,app/plugins/artifact -am package -DskipTests -q 2>&1 | tail -2 || true
mkdir -p target/plugins
for p in mock ops artifact; do
  jar=$(ls app/plugins/$p/target/*.jar 2>/dev/null | grep -v original | head -1)
  if [ -n "$jar" ]; then cp "$jar" target/plugins/$p.jar; echo "copied $p.jar"; fi
done
ls target/plugins/ | head -30
