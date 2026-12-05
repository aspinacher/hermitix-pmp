FROM eclipse-temurin:25-jre-alpine
WORKDIR /app
COPY hermitix-app.jar /app/app.jar
# hardcode-exempt: 端口由 HERMITIX_PORT 注入（IR-15/运行纪律），镜像内固定 8080 仅冒烟默认
ENV HERMITIX_PORT=8080
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
