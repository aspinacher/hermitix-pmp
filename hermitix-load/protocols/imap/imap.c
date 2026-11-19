// imap —— hermitix-load 协议插件：IMAP 邮箱访问（RFC 3501 子集）。
//
// 用途：压邮件系统的邮箱访问链路（LOGIN/SELECT/FETCH/NOOP/LOGOUT）。
// 场景：protocol: {driver: imap}
// 脚本：api.send(step, {endpoint=..., user=..., pass=...})
//
// tag 机制(与 pop3/smtp 的本质差别):IMAP 每个命令都带一个客户端
// 生成的标签（如 A1 LOGIN ...），应答有三类：
//   *  "A1 OK ..."      —— 该命令完成，OK/NO/BAD 是结果；
//   "* OK ..."          —— 非请求的服务器通知（greeting/untagged）；
//   "* ..."             —— FETCH 的多行数据，直到 "* ..." 单独一行。
// 只读一行会把 untagged 行当成命令应答——所以 imap_cmd() 逐行读到
// 带本 tag 的行为止，并且把中间行数出来（SELECT 会回 EXISTS/RECENT
// 等非请求行，那是正常形态）。
//
// 安全默认同 pop3：**只读**。EXPN/SEARCH 不碰，DELETE/EXPUNGE 需要
// 显式 op=expunge 才发——压测不删用户邮件。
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
    return "imap";
}

// ---------------------------------------------------------------------------
// 取值助手(同协议族)。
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
} imap_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    imap_session* s = (imap_session*)calloc(1, sizeof(imap_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:143");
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

// imap_line 读一行(至 \r\n)。失败返回 -1。
static int imap_line(SOCKET fd, char* buf, size_t bufsz, int timeout_ms) {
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

// 前置声明:三个 helper 定义在 do() 之后(它们要用 now_ms / 被填充的
// 输出缓冲)，但 imap_cmd 与 do() 在调用它们。
static int send_all(SOCKET fd, const char* data, size_t len);
static void append_summary(char* summary, size_t summarysz, const char* piece);
static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got);

// imap_cmd 发一条带 tag 的命令并读到该 tag 的完成行。
// untagged 行(* 开头)正常跳过并计数:SELECT 的 EXISTS/RECENT 就是那样。
// 参数 untagged_out 回传 untagged 行数(诊断用,可为 NULL)。
// 返回 1=该 tag 的应答是 OK；0=超时/读失败/应答是 NO|BAD。
static int imap_cmd(SOCKET fd, const char* tag, const char* cmdline,
                    int timeout_ms, char* final_line, size_t finalsz,
                    int* untagged_out) {
    char full[1024];
    int n = snprintf(full, sizeof(full), "%s %s\r\n", tag, cmdline);
    if (send_all(fd, full, (size_t)n) != 0) return 0;

    int untagged = 0;
    char line[4096];
    for (int guard = 0; guard < 256; guard++) {
        if (imap_line(fd, line, sizeof(line), timeout_ms) < 0) {
            if (untagged_out) *untagged_out = untagged;
            return 0;
        }
        if (strncmp(line, tag, strlen(tag)) == 0) {
            snprintf(final_line, finalsz, "%s", line);
            if (untagged_out) *untagged_out = untagged;
            // "A1 OK ..." vs "A1 NO/BAD ..."：tag 后第一个词是状态。
            const char* p = line + strlen(tag);
            while (*p == ' ') p++;
            return strncmp(p, "OK", 2) == 0;
        }
        if (line[0] == '*') untagged++; // untagged，正常跳过
    }
    if (untagged_out) *untagged_out = untagged;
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

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "imap";
    char endpoint[256] = "127.0.0.1:143";
    char user[128] = "loadtest";
    char pass[128] = "loadtest";
    char op[32] = "";
    int timeout_ms = 10000;
    long long t0 = now_ms();

    const imap_session* s = (const imap_session*)handle;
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
    if (port <= 0 || port > 65535) port = 143;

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
    char summary[768] = "";

    // 0) greeting:untagged "* OK ..." 或 "* PREAUTH ..."
    if (imap_line(fd, line, sizeof(line), timeout_ms) < 0 || line[0] != '*') {
        fail_stage(out, step, t0, "greeting", line);
        goto done;
    }

    // 1) LOGIN
    {
        char cmd[384];
        snprintf(cmd, sizeof(cmd), "LOGIN %s %s", user, pass);
        int untagged = 0;
        if (!imap_cmd(fd, "A1", cmd, timeout_ms, line, sizeof(line), &untagged)) {
            fail_stage(out, step, t0, "LOGIN", line);
            goto done;
        }
    }
    // 2) SELECT INBOX —— untagged 行(EXISTS/RECENT/FLAGS)是正常形态
    {
        int untagged = 0;
        if (!imap_cmd(fd, "A2", "SELECT INBOX", timeout_ms, line, sizeof(line),
                      &untagged)) {
            fail_stage(out, step, t0, "SELECT", line);
            goto done;
        }
        char piece[64];
        snprintf(piece, sizeof(piece), "untagged=%d ", untagged);
        append_summary(summary, sizeof(summary), piece);
    }
    // 3) FETCH 1 BODY[HEADER.FIELDS (SUBJECT)] —— 冒一次真实读取
    {
        int untagged = 0;
        if (!imap_cmd(fd, "A3", "FETCH 1 BODY[HEADER.FIELDS (SUBJECT)]",
                      timeout_ms, line, sizeof(line), &untagged)) {
            fail_stage(out, step, t0, "FETCH", line);
            goto done;
        }
        append_summary(summary, sizeof(summary), "FETCH ok ");
    }
    // 4) NOOP —— 保活探针
    {
        int untagged = 0;
        if (!imap_cmd(fd, "A4", "NOOP", timeout_ms, line, sizeof(line),
                      &untagged)) {
            fail_stage(out, step, t0, "NOOP", line);
            goto done;
        }
        append_summary(summary, sizeof(summary), "NOOP ok ");
    }
    // 5) 显式 op=expunge 才删(默认只读)
    if (strcmp(op, "expunge") == 0) {
        int untagged = 0;
        if (!imap_cmd(fd, "A5", "STORE 1 +FLAGS (\\Deleted)", timeout_ms,
                      line, sizeof(line), &untagged)) {
            fail_stage(out, step, t0, "STORE", line);
            goto done;
        }
        if (!imap_cmd(fd, "A6", "EXPUNGE", timeout_ms, line, sizeof(line),
                      &untagged)) {
            fail_stage(out, step, t0, "EXPUNGE", line);
            goto done;
        }
        append_summary(summary, sizeof(summary), "EXPUNGE ok ");
    }
    // 6) LOGOUT
    {
        int untagged = 0;
        imap_cmd(fd, "A7", "LOGOUT", 1000, line, sizeof(line), &untagged);
    }

    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":1,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"%s\"}",
        step, (now_ms() - t0) * 1000000LL, summary);

done:
    closesocket(fd);
    freeaddrinfo(res);
    return out;
}

static void append_summary(char* summary, size_t summarysz, const char* piece) {
    size_t used = strlen(summary);
    if (used + strlen(piece) + 1 >= summarysz) return;
    snprintf(summary + used, summarysz - used, "%s", piece);
}

static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got) {
    long long d = (now_ms() - t0) * 1000000LL;
    char esc[256];
    json_escape(got, esc, sizeof(esc));
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
        "\"Body\":\"%s 步应答不符: %s\"}", step, d, stage, esc);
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
