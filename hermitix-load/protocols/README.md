# protocols/ —— 协议插件源码

> **形态状态（2026-11-27 治理标注）**：本目录是 **C ABI DLL 存量过渡形态**。现行 canonical 已拍板
> 为 **jar 插件**（2026-11-17 全协议 jar 化），jar 插件方案与协议清单见第一档归档
> `../../_doc-archive-2026-11-25/hermitix-load-docs/协议插件/`（根树暂无专项件，挂账在案）。
> 设计 authority ＝ 根 `../../docs/` 六册树（`压测-` 前缀件）；本目录旧指针所指
> `docs/19`、`docs/22` 均已归档，路径见下。

每个子目录一个协议，编成 `bin/plugins/<name>.dll`，
丢进 `hermitix.exe` 同级的 `plugins/` 即生效（引擎不重编、不改一行）。
契约与调试见 [docs/19（已归档）](../../_doc-archive-2026-11-25/hermitix-load-docs/19-VuGen插件开发设计.md)；
协议覆盖矩阵见 [docs/22（已归档）](../../_doc-archive-2026-11-25/hermitix-load-docs/22-协议矩阵.md)。

## 已有

| 目录 | 驱动名 | 说明 |
|---|---|---|
| `tcp/` | `winsock` | 裸 TCP（LoadRunner Windows Socket 等价物）：非阻塞 connect+select 超时、完整 send、超时 recv |
| `udp/` | `udp_endpoint` | UDP 数据报：sendto + 单个数据报收包；超时即丢包（UDP 没有"连接失败"） |
| `dns/` | `dns` | DNS 查询压测：自拼 RFC1035 报文（不经过系统解析器，避开缓存失真），ID 校验防串包，RCODE 如实回填 |
| `websocket/` | `websocket` | WS 客户端：HTTP Upgrade 握手（自写 base64 key）+ 掩码帧编解码，opcode 回填 StatusCode |
| `smtp/` | `smtp` | SMTP 会话链压测：多行应答处理、每步应答码校验、失败时报出卡住的步名 |
| `pop3/` | `pop3` | POP3 收取链：USER/PASS/STAT/LIST/RETR，STAT 计数带回 Body；**默认只读**，显式 op=delete 才发 DELE |
| `ftp/` | `ftp` | FTP 控制会话链：多行应答处理、PASV 数据连接（默认协商后即关）；op=transfer 才发 RETR |
| `ldap/` | `ldap` | LDAP bind+search：手写 BER TLV（0x60/0x63 构造，0x0A len value 取 resultCode）；bind 失败回 ok+StatusCode=rcode |
| `imap/` | `imap` | IMAP tag 机制会话：LOGIN/SELECT/FETCH/NOOP，读到本 tag 完成行为止（untagged 跳过并计数）；默认只读 |

## 编译

```bash
go run ./tools/lib/buildprotocols          # 全部
go run ./tools/lib/buildprotocols tcp      # 指定
```

没 gcc 时打印安装指引并以 0 退出——协议插件是可选件，
内置驱动（http/tcp）不受影响。

## 验证一个新协议（照抄 winsock 的验收路径）

1. 起一个真对端（python socket 即可）；
2. 场景里 `script.protocol.driver: <你的名字>`；
3. 脚本显式带 endpoint 与 payload：
   `api.send("步名", {payload="...", endpoint="127.0.0.1:PORT", timeoutMs=3000})`
   —— payload 是字符串时驱动会收到 `{"req":{"Payload":"..."}}`；
4. 跑并断言 **res.ok 且 错误率 0.00%**（别只断言 status，
   那是 tcp/udp 假绿过的教训，见下）；
5. 启动日志应出现 `已加载 N 个协议插件: [...]`。

## 写新协议的注意点（踩过的）

- **宿主请求 JSON 是 `{"step":"...","req":{...}}`，不是平铺的**。
  平铺取 `"Message"` 永远取不到 payload，而对端 echo 空也能让
  `status==0` 通过——**假绿**。用 `find_obj(json,"req")` 拿内层对象，
  再取其 `payload`（大小写不敏感地同时试 payload/message）。
- 驱动名不能撞内置（`tcp`/`http`/`echo` 已占用），
  `LoadPlugins` 拒绝重名是设计行为。
- `InterlockedIncrement` 要 `long*`，不是 `int*`
  （MinGW intrinsic 签名是 `volatile long*`，编译器才报得出）。
- 场景必须显式 `protocol: {driver: ...}`；漏写时默认走 http，
  报“当前驱动不支持自定义报文”而不是协议错误，极易误判。
- Body 回填前必须 JSON 转义，否则宿主报“插件响应不是合法 JSON”。
- `Duration` 单位纳秒；如实填，否则报表“网络段耗时”恒 0。
- Winsock 系记得 `-lws2_32`（buildprotocols 按目录名自动加，
  新协议记得往 `needsWinsock` 加一行）。
- UDP 的 recv 收的是**一个数据报**：宁截断，不重组出假数据。

（BER 坑：tag 与长度是两个独立字节，0x61 >= 0x80 不是长表标志；ENUMERATED 是三字节 TLV，读 2 字节会把长度当值。）