// ftp —— hermitix-load 协议插件：FTP 控制面压测（RFC 959 子集）。
//
// 用途：压 FTP 服务器的**会话与控制指令处理能力**
// (USER/PASS/PWD/TYPE/PASV/LIST/RETR/SIZE/QUIT)。
// 场景：protocol: {driver: ftp}
// 脚本：api.send(step, {endpoint=..., user=..., pass=..., file=...})
//
// 双连接的取舍(与 LoadRunner 的 FTP 协议一致):
//   压"服务端能撑多少并发控制会话"是真实的容量问题(每个连接都有
//   内存与进程开销)，而 LIST/RETR 要另开数据连接，压数据面会
//   把文件系统与带宽卷进来——那不是控制面压测要的结论。
//   所以本驱动默认只做控制链:PASV 后**关闭**数据连接( negotiating
//   但不传输)，需要真传输时传 op=transfer 才 LIST 一个文件列表。
//   想压数据面用 winsock 自写或后续扩展,不混在一个驱动里。
//
// 应答规则(与 smtp/pop3 同族):FTP 应答也是多行("230-...\r\n230 ..."),
// 只读一行会把续行残留给下一步。见 expect() 的三位码 + '-' 判定。
//
// 契约:见 protocols/README.md(函数名逐字/malloc+free/ABI/纳秒 Duration/
// Body JSON 转义;请求在 req 内层)。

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
    return "ftp";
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
} ftp_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    ftp_session* s = (ftp_session*)calloc(1, sizeof(ftp_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:21");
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

static int ftp_line(SOCKET fd, char* buf, size_t bufsz, int timeout_ms) {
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

// expect 读完整应答(FTP 多行:续行三位码后跟 '-',末行跟 ' ')。
static int expect(SOCKET fd, int want, char* got, size_t gotsz, int timeout_ms) {
    for (int guard = 0; guard < 64; guard++) {
        if (ftp_line(fd, got, gotsz, timeout_ms) < 0) return 0;
        size_t n = strlen(got);
        if (n >= 4 && got[3] == '-') continue;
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

// passive_hostport 从 227 应答里解析 (h1,h2,h3,h4,p1,p2) 出 host:port。
// 形如 "227 Entering Passive Mode (127,0,0,1,195,94)"。
static int passive_hostport(const char* line, char* host, size_t hostsz,
                            int* port) {
    const char* lp = strchr(line, '(');
    if (!lp) return 0;
    unsigned h[4], p1, p2;
    if (sscanf(lp + 1, "%u,%u,%u,%u,%u,%u", &h[0], &h[1], &h[2], &h[3],
               &p1, &p2) != 6) {
        return 0;
    }
    snprintf(host, hostsz, "%u.%u.%u.%u", h[0], h[1], h[2], h[3]);
    *port = (int)((p1 << 8) | p2);
    return 1;
}

// 前置声明:append_summary / fail_stage 定义在 do() 之后(它们要用
// now_ms 与被填充的 out),但调用在前。
static void append_summary(char* summary, size_t summarysz, const char* piece);
static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got);

// connect_ctl 建控制连接(非阻塞 connect + select 超时)。失败返回 INVALID_SOCKET。
static SOCKET connect_ctl(const char* host, int port, int timeout_ms,
                          char* why, size_t whysz) {
    struct addrinfo hints, *res = NULL;
    ZeroMemory(&hints, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_protocol = IPPROTO_TCP;
    char portstr[16];
    snprintf(portstr, sizeof(portstr), "%d", port);
    if (getaddrinfo(host, portstr, &hints, &res) != 0 || !res) {
        snprintf(why, whysz, "地址解析失败: %s", host);
        return INVALID_SOCKET;
    }
    SOCKET fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd == INVALID_SOCKET) {
        snprintf(why, whysz, "socket 创建失败");
        freeaddrinfo(res);
        return INVALID_SOCKET;
    }
    u_long nb = 1;
    ioctlsocket(fd, FIONBIO, &nb);
    int rc = connect(fd, res->ai_addr, (int)res->ai_addrlen);
    if (rc == SOCKET_ERROR && WSAGetLastError() != WSAEWOULDBLOCK) {
        snprintf(why, whysz, "连接失败 wsa=%d", WSAGetLastError());
        closesocket(fd);
        freeaddrinfo(res);
        return INVALID_SOCKET;
    }
    if (rc == SOCKET_ERROR) {
        fd_set wset;
        FD_ZERO(&wset);
        FD_SET(fd, &wset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, NULL, &wset, NULL, &tv) <= 0) {
            snprintf(why, whysz, "连接超时: %s:%d", host, port);
            closesocket(fd);
            freeaddrinfo(res);
            return INVALID_SOCKET;
        }
    }
    freeaddrinfo(res);
    return fd;
}

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "ftp";
    char endpoint[256] = "127.0.0.1:21";
    char user[128] = "anonymous";
    char pass[128] = "loadtest@example.com";
    char file[256] = "";
    char op[32] = "";
    int timeout_ms = 10000;
    long long t0 = now_ms();

    const ftp_session* s = (const ftp_session*)handle;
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
        copy_str(hold, "file", file, sizeof(file), file);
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
    if (port <= 0 || port > 65535) port = 21;

    char why[256] = "";
    SOCKET ctl = connect_ctl(host, port, timeout_ms, why, sizeof(why));
    if (ctl == INVALID_SOCKET) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"%s\"}", step, d, why);
        return out;
    }

    char line[4096];
    char summary[768] = "";
    int is_transfer = strcmp(op, "transfer") == 0;

    // 1) 220 greeting
    if (!expect(ctl, 220, line, sizeof(line), timeout_ms)) {
        fail_stage(out, step, t0, "greeting", line);
        goto done;
    }
    // 2) USER
    {
        char cmd[320];
        int n = snprintf(cmd, sizeof(cmd), "USER %s\r\n", user);
        if (send_all(ctl, cmd, (size_t)n) != 0 ||
            !expect(ctl, 331, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "USER", line);
            goto done;
        }
    }
    // 3) PASS
    {
        char cmd[320];
        int n = snprintf(cmd, sizeof(cmd), "PASS %s\r\n", pass);
        if (send_all(ctl, cmd, (size_t)n) != 0 ||
            !expect(ctl, 230, line, sizeof(line), timeout_ms)) {
            fail_stage(out, step, t0, "PASS", line);
            goto done;
        }
    }
    // 4) TYPE I(二进制,真实客户端都会发)
    if (send_all(ctl, "TYPE I\r\n", 8) != 0 ||
        !expect(ctl, 200, line, sizeof(line), timeout_ms)) {
        fail_stage(out, step, t0, "TYPE", line);
        goto done;
    }
    // 5) PWD
    if (send_all(ctl, "PWD\r\n", 5) != 0 ||
        !expect(ctl, 257, line, sizeof(line), timeout_ms)) {
        fail_stage(out, step, t0, "PWD", line);
        goto done;
    }
    {
        char piece[256];
        char esc[128];
        // PWD 应答形如 257 "/" is cwd——含引号。必须转义，
        // 否则外层 JSON 在此被破坏(实测"response is not valid JSON",
        // 而报错指不到是这个引号;README 第一条坑,自己又踩一次)。
        json_escape(line + 3, esc, sizeof(esc));
        snprintf(piece, sizeof(piece), "PWD=%s ", esc);
        append_summary(summary, sizeof(summary), piece);
    }
    // 6) PASV → 数据连接
    if (send_all(ctl, "PASV\r\n", 6) != 0 ||
        !expect(ctl, 227, line, sizeof(line), timeout_ms)) {
        fail_stage(out, step, t0, "PASV", line);
        goto done;
    }
    {
        char dhost[256];
        int dport = 0;
        if (!passive_hostport(line, dhost, sizeof(dhost), &dport)) {
            fail_stage(out, step, t0, "PASV解析", line);
            goto done;
        }
        SOCKET data = connect_ctl(dhost, dport, timeout_ms, why, sizeof(why));
        if (data == INVALID_SOCKET) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
                "\"Body\":\"数据连接失败: %s\"}", step,
                (now_ms() - t0) * 1000000LL, why);
            goto done;
        }
        // 控制面压测(默认):协商成功即关闭数据连接——LIST 传输会
        // 把文件系统与带宽卷进来,那不是控制面要测的结论。
        if (is_transfer && file[0]) {
            char cmd[600];
            int n = snprintf(cmd, sizeof(cmd), "RETR %s\r\n", file);
            send_all(ctl, cmd, (size_t)n);
            if (!expect(ctl, 150, line, sizeof(line), timeout_ms)) {
                fail_stage(out, step, t0, "RETR", line);
                closesocket(data);
                goto done;
            }
            closesocket(data); // 只验链路能建+指令被受理,不收数据
            if (!expect(ctl, 226, line, sizeof(line), timeout_ms)) {
                fail_stage(out, step, t0, "RETR完成", line);
                goto done;
            }
            append_summary(summary, sizeof(summary), "RETR ok ");
        } else {
            // 不发 LIST:直接关数据连接会让服务端留一条半开会话,
            // 真实客户端用 ABOR 或直接 QUIT 都能收尾,这里显式关。
            closesocket(data);
            append_summary(summary, sizeof(summary), "PASV ok ");
        }
    }
    // 7) QUIT
    send_all(ctl, "QUIT\r\n", 6);
    expect(ctl, 221, line, sizeof(line), 1000);

    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":230,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"%s\"}",
        step, (now_ms() - t0) * 1000000LL, summary);

done:
    closesocket(ctl);
    return out;
}

// append_summary 摘要拼接(防溢出:到界即停)。
static void append_summary(char* summary, size_t summarysz, const char* piece) {
    size_t used = strlen(summary);
    if (used + strlen(piece) + 1 >= summarysz) return;
    snprintf(summary + used, summarysz - used, "%s", piece);
}

// fail_stage 把卡住的步名与服务器应答带回上层。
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
