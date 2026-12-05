FROM eclipse-temurin:25-jre-alpine
# 非 root 运行（NFR-03 最小权限；alpine 内置 nobody/1000 族）
RUN addgroup -g 10001 hermitix && adduser -u 10001 -G hermitix -s /sbin/nologin -D hermitix
WORKDIR /app
COPY --chown=hermitix:hermitix hermitix-app.jar /app/app.jar
# HERMITIX_TMP_DIR 必须指向显式目录（IR-15 fail-closed：缺它启动即拒）——部署方注入
ENV HERMITIX_PORT=8080
# JVM 容器参数：按容器内存百分比设堆，避免默认 1/4 在受限 cgroup 下过大
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:InitialRAMPercentage=25 -Djava.security.egd=file:/dev/./urandom"
EXPOSE 8080
# alpine 无 curl：用 busybox wget；healthcheck 与 deploy-test 的 curl 断言双层互补
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=8 \
  CMD wget -q -O - "http://127.0.0.1:${HERMITIX_PORT}/actuator/health" | grep -q UP || exit 1
USER hermitix
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
