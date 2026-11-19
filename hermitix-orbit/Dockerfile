# 运行镜像：**容器内不做任何源码构建打包**。
#
# 为什么不在镜像里构建：前端要 Node、后端要 Maven 与整套依赖缓存，三阶段镜像因此又大又慢；
# 更麻烦的是容器里跑的是**另一套工具链**（OL9 的旧 Maven 3.8.x vs 宿主机的 3.9.x），
# 同一个构建在两边结果不同，出问题要两处排查。构建本来就该在宿主机做一次、产物复用。
#
# 前置（宿主机；顺序由 `hermitix-orbit-tool deploy` 保证）：
#   npm 前端构建（S-232 P1 起 deploy 自带）→ target/frontend-dist（经 compose 卷挂载，不进 jar）
#   mvn package                  → target/hermitix-orbit.jar
#   hermitix-orbit-tool build_plugin   → target/plugins/<id>.jar
# 然后：docker build -t hermitix-orbit .
#
# 产出的镜像里：应用 jar 只带后端（前端经 compose 卷挂 target/frontend-dist，S-232 P1），插件包在 /app/plugins。

FROM oraclelinux:9-slim

RUN microdnf install -y java-25-openjdk-headless curl \
    && microdnf clean all

WORKDIR /app
# 应用 jar 只带后端：页面经 WEB_DIR 卷挂载（S-232 P1 分离部署；单 jar 形态须搭配前端产物目录）。
# 注意必须按**确切名**拷贝——pom 的 finalName 是 hermitix-orbit，shade 产物就是 target/hermitix-orbit.jar，
# 用 `hermitix-orbit-*.jar` 通配是匹配不到的。
COPY target/hermitix-orbit.jar /app/app.jar
# 插件目录随镜像分发；启动时由插件运行时扫描加载
COPY target/plugins /app/plugins
# **不随镜像带挡板服务**：挡板是独立项目 disguiser（gitee.com/aspinacher/disguiser），
# 平台只负责把它的 fat jar 作为**制品**下发（见《用户手册/运维中心》「制品 → 组件模板 →
# 部署 → 交易配置」）。挡板要跑在自己的容器/进程里，由运维中心按需拉起，不进应用镜像。

ENV JAVA_OPTS="" \
    PLUGIN_DIR=/app/plugins
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fs http://localhost:8080/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
