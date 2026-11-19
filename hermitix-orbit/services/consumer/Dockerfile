# 结果输出消费器（Go 版，替代原 Python consumer.py）。
#
# **宿主机编译 + 精简运行镜像**（不在容器里装 Go）：
#  宿主上 `cd services/consumer && go build -o ../../../target/bin/consumer ./cmd/consumer`
#  再把二进制 COPY 进 oraclelinux:9-slim。
#
# 为什么不在镜像里装 Go：OL9 的仓库没有 golang 包，go-toolset 模块名也不对，
# 拉 docker.io/library/golang 又不可达（构建机网络限制）。宿主机已有 Go 1.23，
# 交叉编译出静态二进制即可，镜像只负责「运行」。
#
# 构建（上下文为仓库根）：
#  docker build -f services/consumer/Dockerfile -t hermitix-orbit-consumer:local .

FROM oraclelinux:9-slim

# curl 只为容器健康检查（compose 可用 curl 探活）；消费器本身无监听端口
RUN microdnf install -y curl && microdnf clean all

# 二进制由宿主机预编译（见文件头）；它是**本地产物**，不入库（target/ 已忽略）
COPY target/bin/consumer /consumer

# 消费器无监听端口；存活靠进程本身（compose 已配 restart: unless-stopped）
ENTRYPOINT ["/consumer"]
