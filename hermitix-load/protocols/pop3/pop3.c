// pop3 —— hermitix-load 协议插件：POP3 邮件收取（RFC 1939 子集）。
//
// 用途：压邮件系统的收取链路（STAT/LIST/RETR/DELE/QUIT）。
// 场景：protocol: {driver: pop3}
// 脚本：api.send(step, {endpoint=..., user=..., pass=...})
// 响应：ErrKind=ok 时 StatusCode 为最后应答码(+OK 成功 / -ERR 失败
//       在 Body 里说明)。Stats 行（"1 2048"）会带进 Body 供脚本断言。
//
// 会话链： greeting(+OK) → USER(+OK) → PASS(+OK) →
//          STAT(+OK m n) → LIST(+OK) → RETR 1(+OK) → QUIT(+OK)
// 默认走"只读"路径:RETR 一封就退——要的是压链路，不是删用户邮件。
// 想清空邮箱请显式传 op:"delete"，驱动才会发 DELE + QUIT 生效。
//
// 与 smtp 同族的陷阱：POP3 的 LIST 应答是多行（+OK 后逐封列，"." 结束）。
// 多行没读干净会把 "." 行当成下一步的应答——照抄 smtp 的续行逻辑。
//
// 契约：见 protocols/README.md。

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
    return "pop3";
}

// ---------------------------------------------------------------------------
// JSON / 连接助手（同协议族）。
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

typedef struct {
    char default_endpoint[256];
    int  default_timeout_ms;
} pop3_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    pop3_session* s = (pop3_session*)calloc(1, sizeof(pop3_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:110");
    s->default_timeout_ms = 10000;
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

// pop3_line 读一行(至 \r\n)。失败返回 -1。
static int pop3_line(SOCKET fd, char* buf, size_t bufsz, int timeout_ms) {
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

// expect_ok 读一行并判 +OK/-ERR。成功返回 1;把整行放进 got。
static int expect_ok(SOCKET fd, char* got, size_t gotsz, int timeout_ms) {
    if (pop3_line(fd, got, gotsz, timeout_ms) < 0) return 0;
    return strncmp(got, "+OK", 3) == 0;
}

// expect_ok_multiline POP3 的多行应答（LIST/RETR/UIDL）:
// "+OK ..." 之后逐行列，直到单独一行 "."。不读干净会把 "."
// 当成下一步应答。参数 want 允许把 "." 行也读掉。
static int expect_ok_multiline(SOCKET fd, char* got, size_t gotsz,
                               int timeout_ms, int max_lines) {
    if (!expect_ok(fd, got, gotsz, timeout_ms)) return 0;
    for (int i = 0; i < max_lines; i++) {
        if (pop3_line(fd, got, gotsz, timeout_ms) < 0) return 0;
        if (strcmp(got, ".") == 0) return 1;
    }
    return 0;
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

// fail_stage 前置声明(定义在 do() 之后,它要用 now_ms)。
static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got);

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "pop3";
    char endpoint[256] = "127.0.0.1:110";
    char user[128] = "loadtest";
    char pass[128] = "loadtest";
    char op[32] = "";
    int timeout_ms = 10000;
    long long t0 = now_ms();

    const pop3_session* s = (const pop3_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        copy_str(hold, "user", user, sizeof(user), user);
        copy_str(hold, "pass", pass, sizeof(pass), pass);
        copy_str(hold, "payload", pass, sizeof(pass), pass);
        copy_str(hold, "op", op, sizeof(op), op);
        timeout_ms = get_int(hold, "timeoutMs", timeout_ms);
        copy_str(request_json, "step", step, sizeof(step), step);
        free(req);
    }

    char* out = (char*)malloc(16384);
    if (!out) return NULL;
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":0,"
        "\"Body\":\"未处理\"}", step);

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
    if (port <= 0 || port > 65535) port = 110;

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
    char summary[512] = "";
    int is_delete = strcmp(op, "delete") == 0;

    // 1) greeting
    if (!expect_ok(fd, line, sizeof(line), timeout_ms)) {
        fail_stage(out, step, t0, "greeting", line);
        goto done;
    }
    // 2) USER
    {
        char cmd[256];
        int n = snprintf(cmd, sizeof(cmd), "USER %s\r\n", user);
        if (send_all(fd, cmd, (size_t)n) != 0 ||
            !expect_ok(fd, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "USER", line);
            goto done;
        }
    }
    // 3) PASS
    {
        char cmd[256];
        int n = snprintf(cmd, sizeof(cmd), "PASS %s\r\n", pass);
        if (send_all(fd, cmd, (size_t)n) != 0 ||
            !expect_ok(fd, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "PASS", line);
            goto done;
        }
    }
    // 4) STAT —— "COUNT SIZE" 两数字，收进 summary 供脚本断言
    {
        if (send_all(fd, "STAT\r\n", 6) != 0 ||
            !expect_ok(fd, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "STAT", line);
            goto done;
        }
        snprintf(summary, sizeof(summary), "STAT=%s ", line + 3);
    }
    // 5) LIST —— 多行,以 "." 结束
    if (send_all(fd, "LIST\r\n", 6) != 0 ||
        !expect_ok_multiline(fd, line, sizeof(line), timeout_ms, 128)) {
        fail_stage(out, step, t0, "LIST", line);
        goto done;
    }
    // 6) RETR 1 —— 取一封正文(多行),只读 pipeline 压测用
    if (send_all(fd, "RETR 1\r\n", 8) != 0 ||
        !expect_ok_multiline(fd, line, sizeof(line), timeout_ms, 256)) {
        fail_stage(out, step, t0, "RETR", line);
        goto done;
    }
    {
        char piece[256];
        snprintf(piece, sizeof(piece), "RETR ok(last=%s) ", line);
        size_t used = strlen(summary);
        snprintf(summary + used, sizeof(summary) - used, "%s", piece);
    }
    // 7) delete 路径:显式 op=delete 才发 DELE(默认不删用户邮件)
    if (is_delete) {
        if (send_all(fd, "DELE 1\r\n", 8) != 0 ||
            !expect_ok(fd, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "DELE", line);
            goto done;
        }
    }
    // 8) QUIT —— 拿不到 221 也当成功(数据已取/指令已发)
    send_all(fd, "QUIT\r\n", 7);
    expect_ok(fd, line, sizeof(line), 1000);

    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":1,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"%s\"}",
        step, (now_ms() - t0) * 1000000LL, summary);

done:
    closesocket(fd);
    freeaddrinfo(res);
    return out;
}

// fail_stage 把卡住的步名与服务器应答带回上层(pop3 无数字码,+OK/-ERR 即可判)。
static void fail_stage(char* out, const char* step, long long t0,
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
