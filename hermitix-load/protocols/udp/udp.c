// udp —— hermitix-load 协议插件：UDP 数据报。
//
// 用途：压 DNS/QUIC/自研 UDP 协议、统计无连接场景的丢包与延迟。
// 场景：protocol: {driver: udp_endpoint}，脚本用 api.send(step, body)。
//
// 与 tcp/winsock 的关系：同一套 C ABI、同一套骨架（解析 → IO →
// 转义 → 回填），差别只在语义：
//   - TCP 有连接，UDP 无连接：每个请求独立 sendto；
//   - TCP 收流，UDP 收一个**数据报**：recv 一次即返回，不做重组；
//   - TCP 超时=连接/读超时，UDP 超时=读超时（发送是即时的）。
//
// 编译：gcc -shared -O2 -o udp.dll udp.c -lws2_32
// 驱动名 udp_endpoint（udp 这个名字留给未来可能的 Go 内置驱动，
// 与 tcp→winsock 同一条纪律：插件名不撞内置）。
//
// 契约（与所有协议插件一致，详见 protocols/README.md）：
//   1. 函数名逐字一致；
//   2. 返回给宿主的字符串 malloc 分配并导出 hermitix_driver_free；
//   3. ABI 版本一致；
//   4. Duration 纳秒、ErrKind 六分类之一；
//   5. Body 必须 JSON 转义（否则破坏外层 JSON）。

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

#pragma comment(lib, "ws2_32.lib")

#define HERMITIX_PLUGIN_ABI 1

static WSADATA g_wsa;
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "udp_endpoint";
}

// ---------------------------------------------------------------------------
// 扁平 JSON 取值：只认 "key":"str" 与 "key":num（宿主的请求就是这形状）。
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
// 平铺取值会把 payload 漏成空串，而空 body 被 echo 服务器"验证通过"
// ——那是假绿（websocket e2e 当场拆穿过）。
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
    for (size_t i = 0; in[i] && o + 7 < outsz; i++) {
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
} udp_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    udp_session* s = (udp_session*)calloc(1, sizeof(udp_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:5353");
    s->default_timeout_ms = 3000; // UDP 语义默认比 TCP 短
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

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "udp";
    char endpoint[256] = "127.0.0.1:5353";
    char body[8192] = "";
    int timeout_ms = 3000;
    long long t0 = now_ms();

    const udp_session* s = (const udp_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "payload", body, sizeof(body), body);
        copy_str(hold, "message", body, sizeof(body), body);
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        timeout_ms = get_int(hold, "timeoutMs", timeout_ms);
        copy_str(request_json, "step", step, sizeof(step), step);
        free(req);
    }

    char* out = (char*)malloc(16384);
    if (!out) return NULL;

    // host:port 拆分（C ABI，无 net.SplitHostPort）。
    char host[256];
    const char* colon = strrchr(endpoint, ':');
    if (!colon) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":0,\"Body\":\"endpoint 缺端口: %s\"}", step, endpoint);
        return out;
    }
    size_t hl = (size_t)(colon - endpoint);
    if (hl >= sizeof(host)) hl = sizeof(host) - 1;
    memcpy(host, endpoint, hl);
    host[hl] = 0;
    int port = atoi(colon + 1);
    if (port <= 0 || port > 65535) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":0,\"Body\":\"端口非法: %s\"}", step, endpoint);
        return out;
    }

    struct addrinfo hints, *res = NULL;
    ZeroMemory(&hints, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_DGRAM; // 与 tcp 的唯一语义分叉：数据报
    hints.ai_protocol = IPPROTO_UDP;

    char portstr[16];
    snprintf(portstr, sizeof(portstr), "%d", port);
    if (getaddrinfo(host, portstr, &hints, &res) != 0 || !res) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":%lld,\"Body\":\"DNS 解析失败: %s\"}", step, d, host);
        return out;
    }

    SOCKET fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd == INVALID_SOCKET) {
        freeaddrinfo(res);
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":0,\"Body\":\"socket 创建失败\"}", step);
        return out;
    }

    // 发送：UDP 不需要连，sendto 即可。整段发完。
    if (body[0]) {
        size_t total = strlen(body), sent = 0;
        while (sent < total) {
            int n = sendto(fd, body + sent, (int)(total - sent), 0,
                           res->ai_addr, (int)res->ai_addrlen);
            if (n == SOCKET_ERROR) break;
            sent += (size_t)n;
        }
        if (sent < total) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"发送失败: sent=%zu/%zu wsa=%d\"}",
                step, d, sent, total, WSAGetLastError());
            closesocket(fd);
            freeaddrinfo(res);
            return out;
        }
    }

    // 接收：一个数据报。select 带超时；超时即丢包（UDP 语义：
    // 没有"连接失败"，只有"没等到回包"）。
    {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        int rc = select(0, &rset, NULL, NULL, &tv);
        if (rc <= 0) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"读取超时(丢包?): %s\"}",
                step, d, endpoint);
            closesocket(fd);
            freeaddrinfo(res);
            return out;
        }
        char recv_buf[8192];
        // UDP 的 recv 收的是一个数据报：多收会截断，这里如实截断并
        // 让 Body 带上前缀的完整内容——宁可截断也不重组出假数据。
        int n = recv(fd, recv_buf, sizeof(recv_buf) - 1, 0);
        if (n == SOCKET_ERROR) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"读取失败: wsa=%d\"}",
                step, d, WSAGetLastError());
            closesocket(fd);
            freeaddrinfo(res);
            return out;
        }
        recv_buf[n > 0 ? n : 0] = 0;
        long long d = (now_ms() - t0) * 1000000LL;
        char escaped[12000];
        json_escape(recv_buf, escaped, sizeof(escaped));
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"StatusCode\":0,\"ErrKind\":\"ok\","
            "\"Duration\":%lld,\"Body\":\"%s\"}", step, d, escaped);
    }

    closesocket(fd);
    freeaddrinfo(res);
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
