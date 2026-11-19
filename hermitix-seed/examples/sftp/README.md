# SFTP 投递

```bash
cd ../../ && HERMITIX_SFTP_PWD=口令 hx run examples/sftp/scripts/投递.groovy -w examples/sftp
```

**需要**：远端 SFTP 服务器（本示例指向 `127.0.0.1`）+ classpath 上的 JSch
（`com.jcraft:jsch`——重依赖不进 shaded jar，缺库时报中文指路）+ **远端目录已存在**。

看点：`post:` 链的最后一级是**投递**——造数产物不进本地台账也能交给下游系统。
口令只走环境变量（或 `-D<同名>` 兜底）；`cleanup: true` 上传成功即删本地
（清单只登记存活文件）。不校验 host key（`StrictHostKeyChecking=no`）——
测试环境不为造数工具维护 known_hosts。