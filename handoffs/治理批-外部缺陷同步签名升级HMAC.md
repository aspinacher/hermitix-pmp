# 治理批-外部缺陷同步签名升级HMAC

## 1. 交付

- hmacSha256 静态方法＋verifyHmac 三参验签（secret 作密钥 payload 作消息）＋receiveExternalDefect 切换 HMAC 口径＋API 测试 HMAC 三态。

## 2. 架构口径

- 签名强度对齐——哈希全等升级为 HMAC：**泄露面收窄**（签名可验不可逆推 secret）。

## 3. 踩坑

- 口径变更必须全链同步（测试与端点同批）；
- 删除切割边界前后各查一行（孤立注解残留）。

## 4. 验证证据

- mvnw clean verify PASS（363 测试）；verify-all 19 门禁 rc=0。

