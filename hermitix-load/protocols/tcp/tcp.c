// tcp —— hermitix-load 协议插件:裸 TCP(LoadRunner Windows Socket 协议的等价物)。
//
// 用途:压没有 HTTP 语义的自研协议(二进制报文、定长/分隔符协议)。
// 场景里写 protocol: {driver: tcp, mode: api},脚本用 api.send(step, body)
// 发一段字节、拿回一段字节。
//
// 编译(64 位 MinGW,与宿主 ABI 一致):
//	gcc -shared -O2 -o tcp.dll tcp.c -lws2_32
// 或交给 tools/lib/buildprotocols 一次编全部协议到 bin/plugins/。
//
// 与 examples/plugin/echo 的差别:那是"演示 ABI 的最小样例"，
// 这是**真发请求的真驱动**——dial 目标、带超时 send/recv、
// 如实回填 Duration 与 ErrKind。两处都遵守同样的三条契约
// (函数名逐字一致 / malloc + 导出 free / ABI 版本号)。
//
// 请求 JSON(宿主序列化,字段名大小写不敏感):
//
//	{"Step":"...", "Endpoint":"127.0.0.1:9000", "Body":"...",
//	 "Message":"...", "TimeoutMs":5000, "Options":{...}}
//
// 响应 JSON 必须是能反序列化成 proto.Result 的形状:
//
//	{"Step":"...","StatusCode":0,"Body":"...","ErrKind":"ok","Duration":1234567}
//
// Duration 单位是纳秒;ErrKind 合法值 ok/transport_error/protocol_error/
// check_failed(init_failed 只属于 open 阶段)。

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <time.h>

#pragma comment(lib, "ws2_32.lib")

#define HERMITIX_PLUGIN_ABI 1

// open 阶段就启动 Winsock:整个 DLL 共用一份引用计数。
static WSADATA g_wsa;
// 引用计数必须用 long:InterlockedIncrement 的 intrinsic 签名是
// volatile long*,传 int* 会被编译器判不兼容指针类型(实测)。
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    // 驱动名即场景里 protocol.driver 要填的值。不能叫 tcp——
    // 内置已有一个同名的 Go 驱动(pkg/proto/tcpdriver),重名会被
    // LoadPlugins 主动拒绝("驱动名已被占用"),插件静默不生效。
    // 用 LoadRunner 里的经典命名 winsock,语义也正好对上。
    return "winsock";
}

// ---------------------------------------------------------------------------
// 极简 JSON 取字串/取整数(不引入第三方库:插件要"拷过去就能用")。
// 只认扁平对象里 "key":"str" 与 "key":123;宿主发的就是这类形状。
// 找不到返回默认值——真实驱动对缺失字段要有可用的缺省行为。
// ---------------------------------------------------------------------------

static const char* find_key(const char* json, const char* key) {
    char pat[64];
    snprintf(pat, sizeof(pat), "\"%s\"", key);
    const char* p = strstr(json, pat);
    if (!p) return NULL;
    p += strlen(pat);
    while (*p == ' ' || *p == ':') p++;
    if (*p != '"') return NULL;
    p++;
    return p; /* 指向字符串内容起点 */
}

static void copy_str(const char* json, const char* key,
                     char* out, size_t outsz, const char* def) {
    const char* p = find_key(json, key);
    if (!p) { snprintf(out, outsz, "%s", def ? def : ""); return; }
    size_t i = 0;
    while (*p && *p != '"' && i + 1 < outsz) out[i++] = *p++;
    out[i] = 0;
}

// find_obj 取 "key":{...} 的对象体（含花括号的副本，调用方 free）。
// 宿主把强类型请求包在 req 里:{"step":"...","req":{...}}。
// 在 req 内部取值时用它；平铺的旧写法会把 payload 漏成空串，
// 而空 body 也能被 echo 服务器"验证通过"——那是假绿。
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

static int get_int(const char* json, const char* key, int def) {
    const char* p = find_key(json, key);
    if (!p) return def;
    return atoi(p);
}

// JSON 字符串转义:Body 里可能有引号/反斜杠/换行,不转义会把外层
// JSON 结构破坏掉(echo.c 的文件头专门点了这个坑)。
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
    out[o] = 0;
}

// ---------------------------------------------------------------------------
// 会话句柄:存最后一次连接的上下文。open 时不做真实连接——
// endpoint 是随每次请求来的,连接在 do 里按请求建立(无状态驱动),
// 句柄只承载 open 阶段解析到的默认值。
// ---------------------------------------------------------------------------

typedef struct {
    char default_endpoint[256];
    int  default_timeout_ms;
} tcp_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    tcp_session* s = (tcp_session*)calloc(1, sizeof(tcp_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:9000");
    s->default_timeout_ms = 5000;
    if (cfg) {
        copy_str(cfg, "endpoint", s->default_endpoint,
                 sizeof(s->default_endpoint), s->default_endpoint);
        s->default_timeout_ms = get_int(cfg, "timeoutMs", s->default_timeout_ms);
    }
    return s;
}

// 毫秒单调时钟:Windows 用 GetTickCount64,不依赖 time()(它只到秒)。
static long long now_ms(void) {
    return (long long)GetTickCount64();
}

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "tcp";
    char endpoint[256] = "127.0.0.1:9000";
    char path2[128] = "";
    char body[8192] = "";
    int timeout_ms = 5000;
    long long t0 = now_ms();

    tcp_session* s = (tcp_session*)handle;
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
        copy_str(hold, "path", path2, sizeof(path2), path2);
        timeout_ms = get_int(hold, "timeoutMs", timeout_ms);
        copy_str(request_json, "step", step, sizeof(step), step);
        free(req);
    }

    char* out = (char*)malloc(16384);
    if (!out) return NULL;
    out[0] = 0;

    // 解析 host:port(C ABI,没有 net.SplitHostPort 可用)。
    char host[256];
    int port = 0;
    {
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
        port = atoi(colon + 1);
        if (port <= 0 || port > 65535) {
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":0,\"Body\":\"端口非法: %s\"}", step, endpoint);
            return out;
        }
    }

    struct addrinfo hints, *res = NULL;
    ZeroMemory(&hints, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_protocol = IPPROTO_TCP;

    char portstr[16];
    snprintf(portstr, sizeof(portstr), "%d", port);

    SOCKET fd = INVALID_SOCKET;
    if (getaddrinfo(host, portstr, &hints, &res) != 0 || !res) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":%lld,\"Body\":\"DNS 解析失败: %s\"}",
            step, d, host);
        return out;
    }

    fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd == INVALID_SOCKET) {
        freeaddrinfo(res);
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
            "\"Duration\":0,\"Body\":\"socket 创建失败\"}", step);
        return out;
    }

    // 连接超时:用非阻塞 connect + select,不用阻塞 connect
    // (阻塞 connect 会把超时交给系统默认值,报表上的 netMs 就不可控)。
    u_long nb = 1;
    ioctlsocket(fd, FIONBIO, &nb);
    int rc = connect(fd, res->ai_addr, (int)res->ai_addrlen);
    freeaddrinfo(res);
    if (rc == SOCKET_ERROR) {
        int err = WSAGetLastError();
        if (err != WSAEWOULDBLOCK) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"连接失败: wsa=%d\"}", step, d, err);
            closesocket(fd);
            return out;
        }
        fd_set wset;
        FD_ZERO(&wset);
        FD_SET(fd, &wset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        rc = select(0, NULL, &wset, NULL, &tv);
        if (rc <= 0) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"连接超时: %s\"}", step, d, endpoint);
            closesocket(fd);
            return out;
        }
    }

    // 发:整段发完才作数(短写是 TCP 的正常形态)。
    if (body[0]) {
        size_t total = strlen(body), sent = 0;
        while (sent < total) {
            int n = send(fd, body + sent, (int)(total - sent), 0);
            if (n == SOCKET_ERROR) break;
            sent += (size_t)n;
        }
        if (sent < total) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"发送失败: sent=%zu/%zu\"}",
                step, d, sent, total);
            closesocket(fd);
            return out;
        }
    }

    // 收:首个 recv 带超时;首包到即返回(不等更多)。
    // 定长/分隔符协议这一层在脚本侧组合——驱动保持简单可靠。
    {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        rc = select(0, &rset, NULL, NULL, &tv);
        if (rc <= 0) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"读取超时: %s\"}", step, d, endpoint);
            closesocket(fd);
            return out;
        }
        char recv_buf[8192];
        int n = recv(fd, recv_buf, sizeof(recv_buf) - 1, 0);
        if (n == SOCKET_ERROR) {
            long long d = (now_ms() - t0) * 1000000LL;
            snprintf(out, 16384,
                "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\","
                "\"Duration\":%lld,\"Body\":\"读取失败: wsa=%d\"}",
                step, d, WSAGetLastError());
            closesocket(fd);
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
