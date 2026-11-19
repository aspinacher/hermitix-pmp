# 09 · fileServer 挡板（M14a / M14b）

> **读者**：**使用者 / 联调**、**挡板开发者**
> fileServer 是**第九模式**（`--mode=fileServer`，协议层挡板，无 Groovy 脚本——
> 与 Kafka/MQTT 的「无引擎」豁免同口径）：**HTTP 文件端点**（M14a，对账/报送文件的
> 「curl 拉推」联调形态）+ **内嵌 SFTP**（M14b，真协议形态）。

---

## 1. 职责定位

银行批量场景（对账文件、批量代发、监管报送）长期缺「文件交互」设施——补一个**零客户端
依赖**的联调闭环：被测系统用 curl/脚本即可上传产出、拉取输入、删改清理，不必先起真 FTP/SFTP
服务端。文件空间与 **M01 脚本 API 同一 fileRoot**：fileServer 上传的文件，JOB 组脚本
（`request.files`）可直接消费——「协议层进文件、脚本层用文件」跨形态闭环。

**不做**（语义边界，诚实记录）：HTTP 侧鉴权（内网联调定位）、二进制/流式传输（仅 UTF-8
文本）、断点续传与 Range、文件版本管理、大文件分块；SFTP 侧仅密码认证（公钥后置）、
不做 fail2ban/限速。

## 2. 进程与配置

```yaml
# application-fileServer.yaml
hermitix:
  fileServer:
    port: 12000            # HTTP 文件端点
    bossThreads: 1
    workerThreads: 2
    ssh:                   # M14b：users 非空才起（SSH 必须有认证）
      port: 2222
      users: {}            # user → password
      hostKeyFile: hermitix-fileserver-hostkey.ser
```

- **`hermitix.fileRoot`**（全局键，缺省 `files`）：文件根——与 M01 脚本 API 同一空间；
  相对运行 CWD，路径限定根内（越界拒做）。
- 监控端点同全局：`:19999/metrics`。

## 3. 协议实现（HTTP 文件端点，路径前缀 `/files/`）

| 端点 | 语义 | 状态码 |
|---|---|---|
| `GET /files/{path}` | 是文件：内容（`text/plain; charset=utf-8`）；是目录：JSON 列表 `{"dir":..,"entries":[{"name":..,"size":..}]}` | 200 / **404** |
| `GET /files?list=/{dir}` | 显式列目录（与目录 GET 同输出） | 200 |
| `PUT /files/{path}` | 上传/覆盖（body=文本，**父目录自动建**）；返回 `{"path":..,"size":..}` | **201** / 400（空路径、目录路径、越出 fileRoot） |
| `DELETE /files/{path}` | 删除文件；**幂等**——不存在也 204（`deleteIfExists`，curl 脚本重复删除不报错）；目录非空/越出 → 400 | **204** / 400 |
| 其他方法 | 仅支持 GET/PUT/DELETE | 405 |
| 非 `/files/` 前缀 | fileServer 仅提供文件端点 | 404 |

> 目录判定：`RootedFileStore.list` 对非目录返回空表且 `exists` 为真、`read` 为 null ⇒ 目录
> （与 M01 list 口径一致）。响应显式带 `Content-Length` ⇒ keep-alive 可复用
> （curl 每命令独立连接亦无碍）。上传写 INFO 日志（关键动作）、读不记（高频）。

## 4. 文件空间与 M01 共享（`RootedFileStore`）

- **路径安全**：`resolve + normalize` 后必须仍以 fileRoot 开头，否则拒做并告警——
  与扩展 jar 解压的 zip-slip 校验同款（测试实证：`PUT /files/../secret.txt` → 400 且
  fileRoot 外不落盘）。
- **进程级单例**：引擎（M01 脚本 API）与 fileServer 共享同一引用——对账文件跨组/跨形态
  流转是场景本意，不是泄漏。

## 5. M14b：SFTP 真协议（`SftpServerSupport`）

- **Apache MINA SSHD 2.12.1**（sshd-core/common/sftp 已 vendor 到本地 m2，照 luaj 先例）：
  SSH 传输层（密钥交换/加密/认证）全由库承担，挡板只做装配。
- **挂 fileServer 进程内**（不新增第十模式）：`ssh.users` 非空即起；SFTP 会话的 `/`
  = fileServer 的 fileRoot（`RootedFileSystemProvider` 限定根——与 HTTP 端点同一文件
  空间，且物理隔离于系统目录）。
- **host key**：首启自动生成 EC P-256 并序列化到 `ssh.hostKeyFile`（缺省运行 CWD 下），
  重启复用 ⇒ 客户端 known-hosts 稳定（不会每次悬空确认）。
- 启动失败（端口占用等）抛 `IllegalStateException` 带原因，不静默。

## 6. 测试

| 测试类 | 覆盖 |
|---|---|
| FileServerTest | PUT 落 fileRoot + GET 同内容（物理存在于 `files/` 下）；目录 JSON 列表（name/size）；DELETE 后 GET 404 + **重复删除幂等 204**；路径逃逸 `/files/../secret` 拒做；非 `/files/` 前缀 404 |
| SftpServerSupportTest | 全链：密码认证 → put → get 内容一致、会话根=fileRoot；错密码连接被拒 |

## 7. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|---|---|---|---|
| F-1 | HTTP 侧仅 UTF-8 文本（body 整体 `toString`，无二进制/流式） | 图片、压缩包类文件不可用 | base64 通道或 ByteBuf 直写（按需求） | 中 |
| F-2 | HTTP 侧无鉴权（内网联调定位） | 公网明文暴露不可用 | 前置网关鉴权 | 低 |
| F-3 | 无 Range/断点续传、无版本管理 | 大文件重传全量 | 按需求 | 低 |
| F-4 | 目录 `size` 由全量 read 计算（无 stat 元数据直读） | 大目录列表慢 | `Files.size` 直读 | 低 |
| F-5 | ~~e2e-smoke 未覆盖 fileServer/kafka/mqtt~~ **fileServer 已入冒烟（2026-11-17，七模式 34/34 全绿，12 项断言）**；剩 kafka/mqtt 两模式未覆盖 | 回归面缺两模式 | 扩 e2e-smoke（kafka/mqtt） | 中 |
