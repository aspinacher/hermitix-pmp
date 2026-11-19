// websocket —— hermitix-load 协议插件：WebSocket 客户端（RFC 6455 子集）。
//
// 用途：压 WebSocket 网关/长连接服务（IM、行情推送、协同编辑）。
// 场景：protocol: {driver: websocket}
// 脚本：api.send(step, "ping payload") → 发一条文本帧，收一帧返回。
//
// 与 winsock 的差别只在一层：TCP 之上多了 WebSocket 握手 + 帧编解码。
//   - 握手：HTTP Upgrade，带 Sec-WebSocket-Key（base64 的 16 随机字节，
//     不需要强随机——握手不需要密码学强度，只需要服务端回声一致）；
//   - 帧：FIN+opcode + MASK（客户端必须掩码，服务端会拒绝未掩码帧）
//     + 7/16/64 位长度；
//   - 收：解析对端帧（服务端到客户端不掩码），收一个完整帧即返回。
//
// 不做的部分（明确记录，避免误用）：
//   - 不分片重组（对端极少分片；真碰到就报 protocol_error 而不是拼假数据）；
//   - 不自动回 Pong（收到 Ping 直接当作响应返回，脚本侧自己判 opcode）；
//   - 不维持连接池：每请求一个会话，与 tcp 插件同样无状态。
//
// 契约：见 protocols/README.md（函数名逐字 / malloc+free / ABI /
// Duration 纳秒 / Body JSON 转义）。请求 JSON 的 Message 即帧负载，
// Options 可带 path（默认 "/"）。

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>
#include <time.h>

#pragma comment(lib, "ws2_32.lib")

#define HERMITIX_PLUGIN_ABI 1

static WSADATA g_wsa;
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "websocket";
}

// ---------------------------------------------------------------------------
// JSON 取值/转义（同 tcp.c）。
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

// find_obj 取 "key":{...} 对象体副本。宿主把强类型请求包在 req 里：
// {"step":"...","req":{...}}；Lua 的 api.send payload 落在 req.Payload。
// 平铺取值会把 payload 漏成空——winsocket e2e 就是这么假绿过的。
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
// base64：握手要 Sec-WebSocket-Key。自己写 30 行，不为一个常量表引库。
// ---------------------------------------------------------------------------

static const char B64[] =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

static void base64(const unsigned char* in, size_t n, char* out, size_t outsz) {
    size_t o = 0;
    for (size_t i = 0; i < n && o + 4 < outsz; i += 3) {
        unsigned v = (unsigned)in[i] << 16;
        if (i + 1 < n) v |= (unsigned)in[i + 1] << 8;
        if (i + 2 < n) v |= (unsigned)in[i + 2];
        out[o++] = B64[(v >> 18) & 63];
        out[o++] = B64[(v >> 12) & 63];
        out[o++] = (i + 1 < n) ? B64[(v >> 6) & 63] : '=';
        out[o++] = (i + 2 < n) ? B64[v & 63] : '=';
    }
    out[o] = 0;
}

// ---------------------------------------------------------------------------

typedef struct {
    char default_endpoint[256];
    char default_path[128];
    int  default_timeout_ms;
} ws_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    ws_session* s = (ws_session*)calloc(1, sizeof(ws_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:8080");
    snprintf(s->default_path, sizeof(s->default_path), "/");
    s->default_timeout_ms = 5000;
    if (cfg) {
        copy_str(cfg, "endpoint", s->default_endpoint,
                 sizeof(s->default_endpoint), s->default_endpoint);
        copy_str(cfg, "path", s->default_path,
                 sizeof(s->default_path), s->default_path);
        s->default_timeout_ms = get_int(cfg, "timeoutMs", s->default_timeout_ms);
    }
    return s;
}

static long long now_ms(void) {
    return (long long)GetTickCount64();
}

// 建连 + WebSocket 握手。成功返回 fd，失败返回 INVALID_SOCKET 并在 why 里给原因。
static SOCKET ws_connect(const char* host, int port, const char* path,
                         int timeout_ms, char* why, size_t whysz) {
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

    // 握手：随机 16 字节做 key。GetTickCount 混时间就够——握手不校验强度，
    // 服务端只看我们 echo 回来的 key 是否一致。
    unsigned char raw[16];
    long long t = now_ms();
    for (int i = 0; i < 16; i++) raw[i] = (unsigned char)((t >> ((i % 8) * 8)) ^ (i * 37 + 11));
    char key[64];
    base64(raw, 16, key, sizeof(key));

    char req[1024];
    int n = snprintf(req, sizeof(req),
        "GET %s HTTP/1.1\r\n"
        "Host: %s:%d\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        "Sec-WebSocket-Key: %s\r\n"
        "Sec-WebSocket-Version: 13\r\n"
        "\r\n",
        path[0] ? path : "/", host, port, key);
    int sent = 0;
    while (sent < n) {
        int k = send(fd, req + sent, n - sent, 0);
        if (k == SOCKET_ERROR) break;
        sent += k;
    }
    if (sent < n) {
        snprintf(why, whysz, "握手发送失败 wsa=%d", WSAGetLastError());
        closesocket(fd);
        freeaddrinfo(res);
        return INVALID_SOCKET;
    }

    // 读响应头：直到 \r\n\r\n。只看状态行含 101 与 Upgrade——
    // 不校验 Sec-WebSocket-Accept（那不是压测要断言的正确性维度，
    // 而且我们没实现 SHA1；服务端接受不接受的证据是它后面的帧）。
    char hdr[2048];
    size_t hl = 0;
    for (;;) {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, &rset, NULL, NULL, &tv) <= 0) {
            snprintf(why, whysz, "握手响应超时");
            closesocket(fd);
            freeaddrinfo(res);
            return INVALID_SOCKET;
        }
        int k = recv(fd, hdr + hl, (int)(sizeof(hdr) - hl - 1), 0);
        if (k <= 0) {
            snprintf(why, whysz, "握手读取失败 wsa=%d", WSAGetLastError());
            closesocket(fd);
            freeaddrinfo(res);
            return INVALID_SOCKET;
        }
        hl += (size_t)k;
        hdr[hl] = 0;
        if (strstr(hdr, "\r\n\r\n")) break;
        if (hl >= sizeof(hdr) - 1) {
            snprintf(why, whysz, "握手响应头超长");
            closesocket(fd);
            freeaddrinfo(res);
            return INVALID_SOCKET;
        }
    }
    if (!strstr(hdr, "101") || !strstr(hdr, "Upgrade")) {
        snprintf(why, whysz, "握手被拒: %.80s", hdr);
        closesocket(fd);
        freeaddrinfo(res);
        return INVALID_SOCKET;
    }
    freeaddrinfo(res);
    return fd;
}

// 发一个掩码文本帧。客户端到服务端必须掩码（RFC 6455 §5.1）。
static int ws_send_frame(SOCKET fd, const char* payload, size_t len) {
    unsigned char hdr[14];
    size_t hl = 0;
    hdr[hl++] = 0x81; // FIN=1, opcode=1(text)
    if (len < 126) {
        hdr[hl++] = (unsigned char)(0x80 | len);
    } else if (len < 65536) {
        hdr[hl++] = 0x80 | 126;
        hdr[hl++] = (unsigned char)(len >> 8);
        hdr[hl++] = (unsigned char)(len & 0xFF);
    } else {
        hdr[hl++] = 0x80 | 127;
        for (int i = 7; i >= 0; i--) hdr[hl++] = (unsigned char)((uint64_t)len >> (i * 8));
    }
    // 掩码键：4 字节，压测场景任意即可（不是加密）。
    unsigned char mask[4];
    long long t = now_ms();
    mask[0] = (unsigned char)(t);
    mask[1] = (unsigned char)(t >> 8);
    mask[2] = (unsigned char)(t >> 16);
    mask[3] = (unsigned char)(t >> 24);
    memcpy(hdr + hl, mask, 4);
    hl += 4;

    size_t total = hl + len;
    unsigned char* buf = (unsigned char*)malloc(total);
    if (!buf) return -1;
    memcpy(buf, hdr, hl);
    for (size_t i = 0; i < len; i++) buf[hl + i] = (unsigned char)payload[i] ^ mask[i % 4];

    size_t sent = 0;
    while (sent < total) {
        int k = send(fd, (const char*)buf + sent, (int)(total - sent), 0);
        if (k == SOCKET_ERROR) { free(buf); return -1; }
        sent += (size_t)k;
    }
    free(buf);
    return 0;
}

// 收一个完整帧（服务端→客户端不掩码）。返回负载长度，失败 <0。
// opcode/分片情况通过 *op 回给调用方。
static int ws_recv_frame(SOCKET fd, char* payload, size_t payloadsz,
                         int timeout_ms, int* op) {
    unsigned char h[2];
    // 逐字节收头部两字节（TCP 上 recv 可能只给一部分）。
    size_t got = 0;
    while (got < 2) {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, &rset, NULL, NULL, &tv) <= 0) return -1;
        int k = recv(fd, (char*)h + got, 2 - (int)got, 0);
        if (k <= 0) return -1;
        got += (size_t)k;
    }
    *op = h[0] & 0x0F;
    int fin = (h[0] & 0x80) != 0;
    size_t len = h[1] & 0x7F;
    size_t he = 2;
    if (len == 126) {
        unsigned char e[2];
        size_t g = 0;
        while (g < 2) {
            int k = recv(fd, (char*)e + g, 2 - (int)g, 0);
            if (k <= 0) return -1;
            g += (size_t)k;
        }
        len = ((size_t)e[0] << 8) | e[1];
    } else if (len == 127) {
        unsigned char e[8];
        size_t g = 0;
        while (g < 8) {
            int k = recv(fd, (char*)e + g, 8 - (int)g, 0);
            if (k <= 0) return -1;
            g += (size_t)k;
        }
        len = 0;
        for (int i = 0; i < 8; i++) len = (len << 8) | e[i];
    }
    (void)he;
    if (!fin) return -2; // 分片：本报文不重组，如实报告
    if (len >= payloadsz) len = payloadsz - 1;
    size_t r = 0;
    while (r < len) {
        int k = recv(fd, payload + r, (int)(len - r), 0);
        if (k <= 0) return -1;
        r += (size_t)k;
    }
    payload[r] = 0;
    return (int)r;
}

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "ws";
    char endpoint[256] = "127.0.0.1:8080";
    char path[128] = "/";
    char body[8192] = "";
    int timeout_ms = 5000;
    long long t0 = now_ms();

    const ws_session* s = (const ws_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        snprintf(path, sizeof(path), "%s", s->default_path);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "payload", body, sizeof(body), body);
        copy_str(hold, "message", body, sizeof(body), body);
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        copy_str(hold, "path", path, sizeof(path), path);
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
    if (port <= 0 || port > 65535) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":0,"
            "\"Body\":\"端口非法: %s\"}", step, endpoint);
        return out;
    }

    char why[256] = "";
    SOCKET fd = ws_connect(host, port, path, timeout_ms, why, sizeof(why));
    if (fd == INVALID_SOCKET) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"%s\"}", step, d, why);
        return out;
    }

    // 连上先回一封服务端欢迎帧（很多长连接服务连上就推）——
    // 先收一帧再发，避免把服务端的首帧误留到下一个响应里。
    {
        char pre[4096];
        int op = 0;
        int n = ws_recv_frame(fd, pre, sizeof(pre), 500, &op);
        if (n == -2) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":%lld,"
                "\"Body\":\"对端发送了分片帧,本驱动不重组\"}", step,
                (now_ms() - t0) * 1000000LL);
            closesocket(fd);
            return out;
        }
        (void)n; // 首帧内容不当作响应:随后才是我们请求的应答
        (void)op;
    }

    if (body[0]) {
        if (ws_send_frame(fd, body, strlen(body)) != 0) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
                "\"Body\":\"帧发送失败 wsa=%d\"}", step, d, WSAGetLastError());
            closesocket(fd);
            return out;
        }
    }

    {
        char recv_buf[8192];
        int opcode = 0;
        int n = ws_recv_frame(fd, recv_buf, sizeof(recv_buf), timeout_ms, &opcode);
        long long d = (now_ms() - t0) * 1000000LL;
        if (n == -2) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":%lld,"
                "\"Body\":\"对端发送了分片帧,本驱动不重组\"}", step, d);
            closesocket(fd);
            return out;
        }
        if (n < 0) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
                "\"Body\":\"读取响应帧超时或失败\"}", step, d);
            closesocket(fd);
            return out;
        }
        char escaped[12000];
        json_escape(recv_buf, escaped, sizeof(escaped));
        // opcode 回填进 StatusCode 的十进制:1=text,2=binary,8=close,9=ping。
        // 脚本侧 api.check 可据此断言帧类型,不用猜。
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"StatusCode\":%d,\"ErrKind\":\"ok\","
            "\"Duration\":%lld,\"Body\":\"%s\"}", step, opcode, d, escaped);
    }
    closesocket(fd);
    return out;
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
