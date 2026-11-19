// dns —— hermitix-load 协议插件：DNS 查询压测。
//
// 用途：压 DNS 解析服务器的容量与延迟（扩容评估的经典场景），
// 统计 QPS、丢包、响应码分布。场景：
//     protocol: {driver: dns}
// 脚本用 api.send(step, "example.com") 发一次 A 记录查询。
//
// 与 udp_endpoint 的关系：同一 C ABI、同骨架（Winsock + select 超时
// + JSON 转义 + Duration 回填），差别在**报文层**：
//   - 自己拼 DNS 查询报文（头部 + 问题段），而不是把脚本文本当字节发；
//   - 解析响应码（RCODE）如实写进 StatusCode，超时的才是 transport_error。
//
// 为什么不用 getaddrinfo：那测的是**系统解析器**（含本地缓存、
// hosts、系统 DNS 顺序），不是被测 DNS 服务器。压测要的是
// "这一次 UDP 查询打到指定服务器发生了什么"——缓存命中会让
// 服务器看到的 QPS 远低于你以为的，结论全错。
//
// 请求 JSON（宿主序列化）：Message = 域名；Options 里可带
//   qtype（默认 1 = A；28 = AAAA；15 = MX）、recurse（默认 1）。
// 响应 JSON：ErrKind=ok 且 StatusCode=RCODE（0=NOERROR）。
//
// 契约：见 protocols/README.md（函数名逐字 / malloc+free / ABI 版本 /
// Duration 纳秒 / Body JSON 转义）。

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>

#pragma comment(lib, "ws2_32.lib")

#define HERMITIX_PLUGIN_ABI 1

// 查询 ID：每请求自增并在响应里校验，防串包（压测时同一 socket
// 收到上一个请求的迟回响应是常见形态）。
// 用 long 计数（InterlockedIncrement 的 intrinsic 签名是
// volatile long*，见 protocols/README.md 的踩坑记录），
// 取低 16 位当 ID——自增到 65536 后回绕无妨（ID 只需短暂唯一）。
static long g_query_id = 0;

static WSADATA g_wsa;
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "dns";
}

// ---------------------------------------------------------------------------
// 取值助手（同 udp.c：扁平 JSON，只认 "key":"str" 与 "key":num）。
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
// 平铺取值会把 query 名字漏成空——见 protocols/README.md 的踩坑记录。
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
// DNS 报文构造与解析（RFC 1035 的子集：头部 + 单问题 + 响应码）。
// ---------------------------------------------------------------------------

// 写一个 16 位大端字段。
static void put16(unsigned char* p, uint16_t v) {
    p[0] = (unsigned char)(v >> 8);
    p[1] = (unsigned char)(v & 0xFF);
}

static uint16_t get16(const unsigned char* p) {
    return (uint16_t)((p[0] << 8) | p[1]);
}

// 域名 → DNS 名字格式（长度前缀标签序列，以 0 结尾）。
// 返回写入的字节数；失败返回 0。
static size_t encode_qname(const char* host, unsigned char* out, size_t outsz) {
    size_t o = 0;
    const char* p = host;
    while (*p) {
        const char* dot = strchr(p, '.');
        size_t label = dot ? (size_t)(dot - p) : strlen(p);
        if (label == 0 || label > 63 || o + 1 + label + 1 > outsz) return 0;
        out[o++] = (unsigned char)label;
        memcpy(out + o, p, label);
        o += label;
        p += label;
        if (*p == '.') p++;
    }
    if (o + 1 > outsz) return 0;
    out[o++] = 0;
    return o;
}

// 越过响应里的名字段（支持压缩指针 0xC0 前缀）。
static size_t skip_name(const unsigned char* msg, size_t msglen, size_t off) {
    while (off < msglen) {
        unsigned char len = msg[off];
        if (len == 0) return off + 1;
        if ((len & 0xC0) == 0xC0) return off + 2; // 压缩指针
        off += 1 + len;
    }
    return off;
}

typedef struct {
    char default_endpoint[256];
    int  default_timeout_ms;
} dns_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    dns_session* s = (dns_session*)calloc(1, sizeof(dns_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "8.8.8.8:53");
    s->default_timeout_ms = 2000;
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
    char step[128] = "dns";
    char endpoint[256] = "8.8.8.8:53";
    char qname[512] = "";
    int timeout_ms = 2000;
    int qtype = 1;  // 1=A, 28=AAAA, 15=MX
    long long t0 = now_ms();

    const dns_session* s = (const dns_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "payload", qname, sizeof(qname), qname);
        copy_str(hold, "message", qname, sizeof(qname), qname);
        copy_str(hold, "qname", qname, sizeof(qname), qname);
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        timeout_ms = get_int(hold, "timeoutMs", timeout_ms);
        qtype = get_int(hold, "qtype", qtype);
        copy_str(request_json, "step", step, sizeof(step), step);
        free(req);
    }

    char* out = (char*)malloc(16384);
    if (!out) return NULL;
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":0,"
        "\"Body\":\"未处理: %s\"}", step, qname);

    if (!qname[0]) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":0,"
            "\"Body\":\"缺少查询域名(Message)\"}", step);
        return out;
    }

    // host:port 解析。
    char host[256];
    const char* colon = strrchr(endpoint, ':');
    if (!colon) {
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":0,"
            "\"Body\":\"endpoint 缺端口: %s\"}", step, endpoint);
        return out;
    }
    size_t hl = (size_t)(colon - endpoint);
    if (hl >= sizeof(host)) hl = sizeof(host) - 1;
    memcpy(host, endpoint, hl);
    host[hl] = 0;
    int port = atoi(colon + 1);
    if (port <= 0 || port > 65535) port = 53;

    struct addrinfo hints, *res = NULL;
    ZeroMemory(&hints, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_DGRAM;
    hints.ai_protocol = IPPROTO_UDP;
    char portstr[16];
    snprintf(portstr, sizeof(portstr), "%d", port);
    if (getaddrinfo(host, portstr, &hints, &res) != 0 || !res) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"DNS 服务器地址解析失败: %s\"}", step, d, host);
        return out;
    }

    // 构造查询：12 字节头 + 问题段。
    unsigned char q[2048];
    memset(q, 0, sizeof(q));
    uint16_t id = (uint16_t)InterlockedIncrement(&g_query_id);
    put16(q + 0, id);
    put16(q + 2, 0x0100); // RD=1（期望递归）
    put16(q + 4, 1);      // QDCOUNT
    size_t qlen = 12;
    size_t n = encode_qname(qname, q + qlen, sizeof(q) - qlen - 4);
    if (n == 0) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":%lld,"
            "\"Body\":\"域名非法或过长: %s\"}", step, d, qname);
        freeaddrinfo(res);
        return out;
    }
    qlen += n;
    put16(q + qlen, (uint16_t)qtype); qlen += 2;
    put16(q + qlen, 1);               qlen += 2; // QCLASS=IN

    SOCKET fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd == INVALID_SOCKET) {
        freeaddrinfo(res);
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":0,"
            "\"Body\":\"socket 创建失败\"}", step);
        return out;
    }

    int sents = sendto(fd, (const char*)q, (int)qlen, 0,
                       res->ai_addr, (int)res->ai_addrlen);
    if (sents == SOCKET_ERROR) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"查询发送失败: wsa=%d\"}", step, d, WSAGetLastError());
        closesocket(fd);
        freeaddrinfo(res);
        return out;
    }

    fd_set rset;
    FD_ZERO(&rset);
    FD_SET(fd, &rset);
    struct timeval tv;
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    if (select(0, &rset, NULL, NULL, &tv) <= 0) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"查询超时: %s -> %s\"}", step, d, qname, endpoint);
        closesocket(fd);
        freeaddrinfo(res);
        return out;
    }

    unsigned char resp[4096];
    int rn = recv(fd, (char*)resp, sizeof(resp), 0);
    if (rn == SOCKET_ERROR) {
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
            "\"Body\":\"读取失败: wsa=%d\"}", step, d, WSAGetLastError());
        closesocket(fd);
        freeaddrinfo(res);
        return out;
    }
    long long dur = (now_ms() - t0) * 1000000LL;

    if (rn < 12 || get16(resp) != id) {
        // ID 不匹配：压测下迟回响应串包是真实形态，如实报出来，
        // 而不是把上个查询的答案当成这次的——那会让延迟统计失真。
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"ErrKind\":\"protocol_error\",\"Duration\":%lld,"
            "\"Body\":\"响应 ID 不匹配或响应过短\"}", step, dur);
        closesocket(fd);
        freeaddrinfo(res);
        return out;
    }

    int rcode = resp[3] & 0x0F;
    int ancount = get16(resp + 6);
    // 找到首个 A 记录（问题段之后）取 IP——给 Body 一个可读内容。
    size_t off = 12;
    size_t qn = skip_name(resp, (size_t)rn, off);
    if (qn + 4 <= (size_t)rn) qn += 4; else qn = (size_t)rn;
    char a_ip[64] = "";
    for (int i = 0; i < ancount && qn + 12 <= (size_t)rn; i++) {
        qn = skip_name(resp, (size_t)rn, qn);
        if (qn + 10 > (size_t)rn) break;
        int rtype = get16(resp + qn);
        int rdlen = get16(resp + qn + 8);
        qn += 10;
        if (rtype == 1 && rdlen == 4 && qn + 4 <= (size_t)rn) {
            snprintf(a_ip, sizeof(a_ip), "%u.%u.%u.%u",
                     resp[qn], resp[qn + 1], resp[qn + 2], resp[qn + 3]);
            break;
        }
        qn += rdlen;
    }

    // RCODE=0 且无 A 记录（NOERROR/NODATA）也算 ok：服务器行为正确，
    // 只是该域名没有这个类型——脚本侧 api.check 自己判。
    // StatusCode 如实回填 RCODE，让上层能按响应码统计。
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":%d,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"%s -> %s rcode=%d answers=%d\"}",
        step, rcode, dur, qname, a_ip[0] ? a_ip : "(no A)", rcode, ancount);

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
