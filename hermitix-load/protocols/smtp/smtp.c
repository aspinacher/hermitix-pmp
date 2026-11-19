// smtp —— hermitix-load 协议插件：SMTP 邮件发送（RFC 5321 子集）。
//
// 用途：压邮件网关/投递链路（事务处理能力是真实容量问题：
// 一封邮件的链路是 greeting → EHLO → MAIL FROM → RCPT TO → DATA → QUIT，
// 压这段链路评估的是网关的并发会话与队列处理能力）。
// 场景：protocol: {driver: smtp}
// 脚本：api.send(step, {endpoint=..., from=..., to=..., subject=..., body=...})
// 响应：ErrKind=ok 时 StatusCode 为最后的服务器应答码
//       (220/250/235/354/221 等)，data 阶段失败会如实报 transport_error。
//
// 与 tcp 的差别：SMTP 是**有状态的会话**——每一步都要读服务器的
// 应答码再发下一条。所以本驱动:
//   1. 连上先读 greeting(220);
//   2. EHLO(250);
//   3. MAIL FROM / RCPT TO(各 250);
//   4. DATA → 354 → 内容 → "." 单独一行 → 250;
//   5. QUIT(221) 后关闭。
// 每一步的应答码都检查，任意一步不符就把该步的应答回给上层——
// 压测里"网关卡在哪一步"正是定位问题需要的信息。
//
// 不做 STARTTLS/AUTH:登录态压测走专门场景，且 TLS 在 C 里要引
// OpenAPI。这是明确记录的能力边界，不是遗漏。
//
// 编译：gcc -shared -O2 -o smtp.dll smtp.c -lws2_32

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>

#pragma comment(lib, "ws2_32.lib")

#define HERMITIX_PLUGIN_ABI 1

static WSADATA g_wsa;
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "smtp";
}

// ---------------------------------------------------------------------------
// JSON 取值（同协议族：优先 req 内层，再平铺兜底）。
// ---------------------------------------------------------------------------

static const char* find_key(const char* json, const char* key) {
    char pat[64];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    const char* p = strstr(json, pat);
    if (!p) return NULL;
    p += strlen(pat);
    while (*p == ' ' || *p == ':') p++;
    if (*p != '"') return NULL;
    return p + 1;
}

static void copy_str(const char* json, const char* key,
                     char* out, size_t outsz, const char* def) {
    const char* p = find_key(json, key);
    if (!p) { snprintf(out, outsz, "%s", def ? def : ""); return; }
    size_t i = 0;
    while (*p && *p != '"' && i + 1 < outsz) out[i++] = *p++;
    out[i] = 0;
}

static int get_int(const char* json, const char* key, int def) {
    const char* p = find_key(json, key);
    if (!p) return def;
    return atoi(p);
}

static char* find_obj(const char* json, const char* key) {
    char pat[64];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    const char* p = strstr(json, pat);
    if (!p) return NULL;
    p += strlen(pat);
    while (*p == ' ' || *p == ':') p++;
    if (*p != '{') return NULL;
    int depth = 0;
    const char* start = p;
    for (const char* q = p; *q; q++) {
        if (*q == '{') depth++;
        else if (*q == '}') {
            depth--;
            if (depth == 0) {
                size_t n = (size_t)(q - start + 1);
                char* out = (char*)malloc(n + 1);
                if (!out) return NULL;
                memcpy(out, start, n);
                out[n] = 0;
                return out;
            }
        }
    }
    return NULL;
}

static void json_escape(const char* in, char* out, size_t outsz) {
    size_t o = 0;
    for (size_t i = 0; in[i] && o + 8 < outsz; i++) {
        unsigned char c = (unsigned char)in[i];
        if (c < 0x20) {
            o += (size_t)snprintf(out + o, outsz - o, "\\u%04x", c);
        } else if (c == '"' || c == '\\') {
            out[o++] = '\\';
            out[o++] = (char)c;
        } else {
            out[o++] = (char)c;
        }
    }
    if (o < outsz) out[o] = 0;
    else out[outsz - 1] = 0;
}

// ---------------------------------------------------------------------------

typedef struct {
    char default_endpoint[256];
    int  default_timeout_ms;
} smtp_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    smtp_session* s = (smtp_session*)calloc(1, sizeof(smtp_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:25");
    s->default_timeout_ms = 10000; // SMTP 会话步骤多，默认放宽
    if (cfg) {
        copy_str(cfg, "endpoint", s->default_endpoint,
                 sizeof(s->default_endpoint), s->default_endpoint);
        s->default_timeout_ms = get_int(cfg, "timeoutMs", s->default_timeout_ms);
    }
    return s;
}

static long long now_ms(void) {
    return (long long)GetTickCount64();
}

// smtp_line 读一行(以 \r\n 结束)。返回行内容长度(不含换行)，失败 <0。
// SMTP 是行协议,一次交互=一行命令+一行应答。
static int smtp_line(SOCKET fd, char* buf, size_t bufsz, int timeout_ms) {
    size_t got = 0;
    while (got + 1 < bufsz) {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, &rset, NULL, NULL, &tv) <= 0) return -1;
        char ch;
        int k = recv(fd, &ch, 1, 0);
        if (k <= 0) return -1;
        if (ch == '\n') break;
        if (ch != '\r') buf[got++] = ch;
    }
    buf[got] = 0;
    return (int)got;
}

// expect 读一条完整应答(可能是多行)，取最后一行做应答码判断。
//
// RFC 5321 的多行应答:中间行形如 "250-扩展\r\n"，末行 "250 OK\r\n"。
// 只读第一行会把中间行残留到下一步——症状是"DATA 步收到 250 OK rcpt"。
// 判定规则:行首三位数字后紧跟 '-' 是续行,是 ' ' 才是末行。
static int expect(SOCKET fd, int want, char* got, size_t gotsz, int timeout_ms) {
    for (int guard = 0; guard < 64; guard++) {
        if (smtp_line(fd, got, gotsz, timeout_ms) < 0) return 0;
        size_t n = strlen(got);
        if (n >= 4 && got[3] == '-') continue; // 续行,继续读
        break;
    }
    return atoi(got) == want;
}

static int send_all(SOCKET fd, const char* data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        int k = send(fd, data + sent, (int)(len - sent), 0);
        if (k == SOCKET_ERROR) return -1;
        sent += (size_t)k;
    }
    return 0;
}

// fail_step 前置声明:定义在 do() 之后(它要用 now_ms),但调用在前。
static void fail_step(char* out, const char* step, long long t0,
                      const char* stage, const char* got);

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "smtp";
    char endpoint[256] = "127.0.0.1:25";
    char from[256] = "sender@example.com";
    char to[512] = "rcpt@example.com";
    char subject[256] = "loadtest";
    char msg[2048] = "hello from hermitix-load load test";
    int timeout_ms = 10000;
    long long t0 = now_ms();

    const smtp_session* s = (const smtp_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "from", from, sizeof(from), from);
        copy_str(hold, "to", to, sizeof(to), to);
        copy_str(hold, "subject", subject, sizeof(subject), subject);
        copy_str(hold, "payload", msg, sizeof(msg), msg);
        copy_str(hold, "message", msg, sizeof(msg), msg);
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        timeout_ms = get_int(hold, "timeoutMs", timeout_ms);
        copy_str(request_json, "step", step, sizeof(step), step);
        free(req);
    }

    char* out = (char*)malloc(16384);
    if (!out) return NULL;
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":0,"
        "\"Body\":\"未处理\"}", step);

    // host:port
    char host[256];
    const char* colon = strrchr(endpoint, ':');
    if (!colon) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":0,"
            "\"Body\":\"endpoint 缺端口: %s\"}", step, endpoint);
        return out;
    }
    size_t hll = (size_t)(colon - endpoint);
    if (hll >= sizeof(host)) hll = sizeof(host) - 1;
    memcpy(host, endpoint, hll);
    host[hll] = 0;
    int port = atoi(colon + 1);
    if (port <= 0 || port > 65535) port = 25;

    struct addrinfo hints, *res = NULL;
    ZeroMemory(&hints, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_protocol = IPPROTO_TCP;
    char portstr[16];
    snprintf(portstr, sizeof(portstr), "%d", port);
    if (getaddrinfo(host, portstr, &hints, &res) != 0 || !res) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"地址解析失败: %s\"}", step, d, host);
        return out;
    }

    SOCKET fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd == INVALID_SOCKET) {
        freeaddrinfo(res);
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":0,"
            "\"Body\":\"socket 创建失败\"}", step);
        return out;
    }
    u_long nb = 1;
    ioctlsocket(fd, FIONBIO, &nb);
    int rc = connect(fd, res->ai_addr, (int)res->ai_addrlen);
    if (rc == SOCKET_ERROR && WSAGetLastError() != WSAEWOULDBLOCK) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"连接失败 wsa=%d\"}", step,
            (now_ms() - t0) * 1000000LL, WSAGetLastError());
        closesocket(fd);
        freeaddrinfo(res);
        return out;
    }
    if (rc == SOCKET_ERROR) {
        fd_set wset;
        FD_ZERO(&wset);
        FD_SET(fd, &wset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, NULL, &wset, NULL, &tv) <= 0) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
                "\"Body\":\"连接超时\"}", step, (now_ms() - t0) * 1000000LL);
            closesocket(fd);
            freeaddrinfo(res);
            return out;
        }
    }

    char line[4096];
    // 1) greeting: 220
    if (!expect(fd, 220, line, sizeof(line), timeout_ms)) {
        fail_step(out, step, t0, "greeting", line);
        goto done;
    }
    // 2) EHLO: 250
    {
        char ehlo[512];
        int n = snprintf(ehlo, sizeof(ehlo), "EHLO hermitix-load-loadtest\r\n");
        if (send_all(fd, ehlo, (size_t)n) != 0 ||
            !expect(fd, 250, line, sizeof(line), timeout_ms)) {
            fail_step(out, step, t0, "EHLO", line);
            goto done;
        }
    }
    // 3) MAIL FROM: 250
    {
        char cmd[600];
        int n = snprintf(cmd, sizeof(cmd), "MAIL FROM:<%s>\r\n", from);
        if (send_all(fd, cmd, (size_t)n) != 0 ||
            !expect(fd, 250, line, sizeof(line), timeout_ms)) {
            fail_step(out, step, t0, "MAIL FROM", line);
            goto done;
        }
    }
    // 4) RCPT TO: 250（多个收件人用分号分隔都发）
    {
        char one[256];
        size_t pos = 0;
        int any = 0, failed = 0;
        while (pos < strlen(to)) {
            const char* semi = strchr(to + pos, ';');
            size_t len = semi ? (size_t)(semi - (to + pos)) : strlen(to + pos);
            if (len >= sizeof(one)) len = sizeof(one) - 1;
            memcpy(one, to + pos, len);
            one[len] = 0;
            pos += len + (semi ? 1 : 0);
            if (one[0]) {
                char cmd[600];
                int n = snprintf(cmd, sizeof(cmd), "RCPT TO:<%s>\r\n", one);
                any = 1;
                if (send_all(fd, cmd, (size_t)n) != 0 ||
                    !expect(fd, 250, line, sizeof(line), timeout_ms)) {
                    failed = 1;
                    break;
                }
            }
        }
        (void)any;
        if (failed) {
            fail_step(out, step, t0, "RCPT TO", line);
            goto done;
        }
    }
    // 5) DATA: 354
    if (send_all(fd, "DATA\r\n", 6) != 0 ||
        !expect(fd, 354, line, sizeof(line), timeout_ms)) {
        fail_step(out, step, t0, "DATA", line);
        goto done;
    }
    // 6) 内容 + 结束行". ": 250
    {
        char body[3072];
        int n = snprintf(body, sizeof(body),
            "Subject: %s\r\nFrom: <%s>\r\nTo: <%s>\r\n\r\n%s\r\n.\r\n",
            subject, from, to, msg);
        if (send_all(fd, body, (size_t)n) != 0 ||
            !expect(fd, 250, line, sizeof(line), timeout_ms)) {
            fail_step(out, step, t0, "BODY/DOT", line);
            goto done;
        }
    }
    // 7) QUIT: 221（拿不到也当成功:数据已被接受，退出bye是礼貌问题）
    send_all(fd, "QUIT\r\n", 7);
    expect(fd, 221, line, sizeof(line), 1000);

    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":250,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"smtp 会话完成 %s -> %s\"}",
        step, (now_ms() - t0) * 1000000LL, from, to);

done:
    closesocket(fd);
    freeaddrinfo(res);
    return out;
}

// fail_step 某一步的应答码不符:把这一步名与服务器应答带回上层
// ——压测里"网关卡在哪一步"正是定位需要的信息。
static void fail_step(char* out, const char* step, long long t0,
                      const char* stage, const char* got) {
    long long d = (now_ms() - t0) * 1000000LL;
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
        "\"Body\":\"%s 步应答不符: %s\"}", step, d, stage, got);
}

__declspec(dllexport) void hermitix_driver_free(char* p) {
    free(p);
}

__declspec(dllexport) void hermitix_driver_close(void* handle) {
    free(handle);
    InterlockedDecrement(&g_wsa_refcount);
    if (g_wsa_refcount == 0) {
        WSACleanup();
    }
}
