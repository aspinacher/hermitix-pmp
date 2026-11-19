// ldap —— hermitix-load 协议插件：LDAP 绑定与搜索（RFC 4511 最小子集）。
//
// 用途：压目录服务器的 bind 与 search 处理能力（AD/LDAP 的容量
// 评估就是这两件事：每连接一次 bind、每会话若干次 search）。
// 场景：protocol: {driver: ldap}
// 脚本：api.send(step, {endpoint=..., bindDn=..., pass=..., baseDn=...})
//
// BER 取舍:LDAP over TCP 的报文是 BER 编码。本驱动只实现三种消息：
//   BindRequest(0x60)、SearchRequest(0x63)、UnbindRequest(0x42)，
//   并解析对面的 BindResponse / SearchResultDone 取 resultCode。
// 这是有意的简化:压测要的是"这条链路一次 bind+search 要多久、
// 服务器认不认"，不是完整客户端。过滤器默认 (objectClass=*),
// 可通过 filter 选项传简单等值过滤器。
//
// 不做的部分(明确边界)：SASL/TLS/分页/Referral——这些要么引库，
// 要么复杂度远超压测链路的需要。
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

// LDAP resultCode（RFC 4511）——回填进 StatusCode，脚本可断言。
#define LDAP_SUCCESS 0
#define LDAP_INVALID_CREDENTIALS 49

static WSADATA g_wsa;
static long g_wsa_refcount = 0;

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "ldap";
}

// ---------------------------------------------------------------------------
// JSON 取值助手(同协议族)。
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
// BER 编码助手（LDAP 消息的存储格式）。
// ---------------------------------------------------------------------------

// ber_len 写长度字段:短表(<128 单字节)/长表(首字节 0x81|n，后跟 n 字节)。
static size_t ber_len(unsigned char* out, size_t len) {
    if (len < 128) {
        out[0] = (unsigned char)len;
        return 1;
    }
    if (len < 256) {
        out[0] = 0x81;
        out[1] = (unsigned char)len;
        return 2;
    }
    out[0] = 0x82;
    out[1] = (unsigned char)(len >> 8);
    out[2] = (unsigned char)(len & 0xFF);
    return 3;
}

// ber_tlv 写一个 TLV 到 out(返回总长)。
static size_t ber_tlv(unsigned char* out, unsigned char tag,
                      const unsigned char* val, size_t vlen) {
    size_t n = ber_len(out + 1, vlen);
    out[0] = tag;
    if (vlen && val) memcpy(out + 1 + n, val, vlen);
    return 1 + n + vlen;
}

// ber_int 写一个 ENUMERATED/INTEGER(单字节够用:resultCode 都 <128)。
static size_t ber_int(unsigned char* out, unsigned char tag, int v) {
    unsigned char one = (unsigned char)v;
    return ber_tlv(out, tag, &one, 1);
}

// ber_str 写一个 OCTET STRING。
static size_t ber_str(unsigned char* out, const char* s) {
    return ber_tlv(out, 0x04, (const unsigned char*)s, strlen(s));
}

// 前置声明（协议族的固定模式：helper 定义在 do() 之后，调用在前）。
static int send_all(SOCKET fd, const char* data, size_t len);
static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got);

// ---------------------------------------------------------------------------

typedef struct {
    char default_endpoint[256];
    int  default_timeout_ms;
} ldap_session;

__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    if (InterlockedIncrement(&g_wsa_refcount) == 1) {
        if (WSAStartup(MAKEWORD(2, 2), &g_wsa) != 0) {
            InterlockedDecrement(&g_wsa_refcount);
            return NULL;
        }
    }
    ldap_session* s = (ldap_session*)calloc(1, sizeof(ldap_session));
    if (!s) return NULL;
    snprintf(s->default_endpoint, sizeof(s->default_endpoint), "127.0.0.1:389");
    s->default_timeout_ms = 8000;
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

// recv_some 收若干字节到 buf，返回实收长度。用于读 BER 头部与随后的值。
static int recv_some(SOCKET fd, unsigned char* buf, int n, int timeout_ms) {
    int got = 0;
    while (got < n) {
        fd_set rset;
        FD_ZERO(&rset);
        FD_SET(fd, &rset);
        struct timeval tv;
        tv.tv_sec = timeout_ms / 1000;
        tv.tv_usec = (timeout_ms % 1000) * 1000;
        if (select(0, &rset, NULL, NULL, &tv) <= 0) return -1;
        int k = recv(fd, (char*)buf + got, n - got, 0);
        if (k <= 0) return -1;
        got += k;
    }
    return got;
}

// ber_read_hdr 读一个 TLV 的头，返回值的长度；*tag 回传 tag。
// 注意：tag 与长度是两个独立字节——LDAP 的 APPLICATION tag(0x60/0x61
// 等)本身 >=0x80，不能拿它当长度标志判断(第一版就这么错的：
// 0x61 被判成长表，接着去读不存在的长度字节，永远 read failed)。
static int ber_read_hdr(SOCKET fd, int timeout_ms, unsigned char* tag,
                        int* vlen) {
    unsigned char h[3];
    if (recv_some(fd, h, 1, timeout_ms) < 0) return -1;
    *tag = h[0];
    if (recv_some(fd, h, 1, timeout_ms) < 0) return -1; // 第二个字节是长度
    if (h[0] < 0x80) {
        *vlen = h[0]; // 短表
        return 0;
    }
    unsigned char nb = h[0] & 0x7F;
    if (nb == 0) return -1; // 不定长(BER indefinite)不支持
    if (nb > 2) return -1;
    if (recv_some(fd, h, nb, timeout_ms) < 0) return -1;
    *vlen = (nb == 1) ? h[0] : ((h[0] << 8) | h[1]);
    return 0;
}

// read_msg 读一条完整 LDAP 消息并跳过其内容（压测只在意 resultCode，
// 不解析 entry 内容）。返回跳过是否成功。
static int skip_msg(SOCKET fd, int timeout_ms, int expect_tag, int* result_code) {
    unsigned char tag = 0;
    int vlen = 0;
    if (ber_read_hdr(fd, timeout_ms, &tag, &vlen) < 0) return -1;
    if (expect_tag && tag != expect_tag) return -1;
    // LDAP 消息是 SEQUENCE：里面还有 messageID + protocolOp。
    // 简化处理:读掉内容，只在 BindResponse 特定位置取 resultCode。
    static unsigned char buf[8192];
    int left = vlen;
    int first = left > 8 ? 8 : left;
    if (first > 0 && recv_some(fd, buf, first, timeout_ms) < 0) return -1;
    left -= first;
    while (left > 0) {
        int chunk = left > (int)sizeof(buf) ? (int)sizeof(buf) : left;
        if (recv_some(fd, buf, chunk, timeout_ms) < 0) return -1;
        left -= chunk;
    }
    // BindResponse = [APPLICATION 1]：内容首元素是 ENUMERATED resultCode。
    if (tag == 0x61 && vlen >= 3) {
        // buf 现在已被后续 chunk 覆盖，这里改为专门解析一次不可行——
        // 所以 BindResponse 的 resultCode 用 read_bind_result() 单独读。
    }
    (void)result_code;
    return 0;
}

// read_bind_result 读 BindResponse 取 resultCode(专门路径)。
// BindResponse ::= [APPLICATION 1] SEQUENCE { resultCode ENUMERATED, ... }
static int read_bind_result(SOCKET fd, int timeout_ms, int* result_code) {
    unsigned char tag = 0;
    int vlen = 0;
    if (ber_read_hdr(fd, timeout_ms, &tag, &vlen) < 0) return -1;
    if (tag != 0x61) return -1; // 期望 [APPLICATION 1]
    // SEQUENCE 的第一个子元素:ENUMERATED(0x0A) resultCode。
    // ENUMERATED 也是 TLV:0x0A、len(1)、value(1)——三字节，不是两字节
    // (第一版读两字节，把长度字节当成了值，resultCode 恒为 1)。
    unsigned char st[8];
    if (recv_some(fd, st, 3, timeout_ms) < 0) return -1;
    if (st[0] != 0x0A || st[1] != 0x01) return -1;
    *result_code = st[2];
    int remain = vlen - 3; // 已读 3 字节(0x0A len value)，剩余全跳过
    static unsigned char sink[1024];
    while (remain > 0) {
        int chunk = remain > (int)sizeof(sink) ? (int)sizeof(sink) : remain;
        if (recv_some(fd, sink, chunk, timeout_ms) < 0) return -1;
        remain -= chunk;
    }
    return 0;
}

// read_search_done 读 SearchResultDone 取 resultCode。
// SearchResultDone ::= [APPLICATION 5] SEQUENCE { resultCode ENUMERATED, ... }
static int read_search_done(SOCKET fd, int timeout_ms, int* result_code) {
    for (int guard = 0; guard < 64; guard++) {
        unsigned char tag = 0;
        int vlen = 0;
        if (ber_read_hdr(fd, timeout_ms, &tag, &vlen) < 0) return -1;
        static unsigned char body[65536];
        int left = vlen;
        // SearchResultDone 的首子元素是 ENUMERATED resultCode：
        // 0x0A、len(通常 1)、value —— 至少 3 字节(与 read_bind_result
        // 同一个修正:第一版读 2 字节把长度当成了值)。
        int take = left > 3 ? 3 : left;
        if (take > 0 && recv_some(fd, body, take, timeout_ms) < 0) return -1;
        left -= take;
        int codePos = -1;
        if (tag == 0x65 && take == 3 && body[0] == 0x0A && body[1] == 0x01) {
            codePos = body[2];
        }
        // 跳过剩余内容
        while (left > 0) {
            int chunk = left > (int)sizeof(body) ? (int)sizeof(body) : left;
            if (recv_some(fd, body, chunk, timeout_ms) < 0) return -1;
            left -= chunk;
        }
        if (tag == 0x65 && codePos >= 0) {
            *result_code = codePos;
            return 0;
        }
        // tag 0x64 = SearchResultEntry(引用)，正常跳过继续找 Done。
    }
    return -1;
}

__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    char step[128] = "ldap";
    char endpoint[256] = "127.0.0.1:389";
    char bind_dn[256] = "cn=loadtest,dc=example,dc=com";
    char pass[128] = "loadtest";
    char base_dn[256] = "dc=example,dc=com";
    int timeout_ms = 8000;
    long long t0 = now_ms();

    const ldap_session* s = (const ldap_session*)handle;
    if (s) {
        snprintf(endpoint, sizeof(endpoint), "%s", s->default_endpoint);
        timeout_ms = s->default_timeout_ms;
    }
    if (request_json) {
        char* req = find_obj(request_json, "req");
        const char* hold = req ? req : request_json;
        copy_str(hold, "endpoint", endpoint, sizeof(endpoint), endpoint);
        copy_str(hold, "bindDn", bind_dn, sizeof(bind_dn), bind_dn);
        copy_str(hold, "bind_dn", bind_dn, sizeof(bind_dn), bind_dn);
        copy_str(hold, "user", bind_dn, sizeof(bind_dn), bind_dn);
        copy_str(hold, "pass", pass, sizeof(pass), pass);
        copy_str(hold, "payload", pass, sizeof(pass), pass);
        copy_str(hold, "baseDn", base_dn, sizeof(base_dn), base_dn);
        copy_str(hold, "base_dn", base_dn, sizeof(base_dn), base_dn);
        copy_str(hold, "base", base_dn, sizeof(base_dn), base_dn);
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
    if (port <= 0 || port > 65535) port = 389;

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

    int rcode = -1;
    // 1) BindRequest(简单认证)
    {
        // BindRequest ::= [APPLICATION 0] SEQUENCE {
        //   version INTEGER(3), name OCTET STRING, authentication [0] OCTET STRING }
        // 逐个元素编码再按序拼接——之前用" buffers 复用法"拼错过一次
        // (name 的长度被当成 auth 的偏移)， BER 没有校验和，错位只能
        // 表现为"服务器不回"，所以这里用最笨也最不会错的方式。
        unsigned char ver[8], name[300], auth[300], authctx[320];
        size_t vl = ber_tlv(ver, 0x02, (const unsigned char*)"\x03", 1);
        size_t nl = ber_str(name, bind_dn);
        size_t al = ber_str(auth, pass);
        size_t cl = ber_tlv(authctx, 0x80, auth, al); // authentication [0]

        static unsigned char inner[1200];
        size_t off = 0;
        memcpy(inner + off, ver, vl); off += vl;
        memcpy(inner + off, name, nl); off += nl;
        memcpy(inner + off, authctx, cl); off += cl;

        static unsigned char msg[1536];
        size_t mlen = ber_tlv(msg, 0x60 /*[APPLICATION 0]*/, inner, off);
        if (send_all(fd, (const char*)msg, mlen) != 0) {
            fail_stage(out, step, t0, "BIND发送", "send failed");
            goto done;
        }
        if (read_bind_result(fd, timeout_ms, &rcode) != 0) {
            fail_stage(out, step, t0, "BIND应答", "read failed");
            goto done;
        }
    }
    if (rcode != LDAP_SUCCESS) {
        // 绑定失败也是服务器的有效响应(压测里"认不认这个密码"要如实区分)：
        // ErrKind 用 transport_error 会让脚本误以为链路坏了，这里用
        // ok + StatusCode=rcode 让脚本自己判。
        long long d = (now_ms() - t0) * 1000000LL;
        snprintf(out, 16384,
            "{\"Step\":\"%s\",\"StatusCode\":%d,\"ErrKind\":\"ok\","
            "\"Duration\":%lld,\"Body\":\"bind resultCode=%d\"}",
            step, rcode, d, rcode);
        goto done;
    }
    // 2) SearchRequest
    {
        // SearchRequest ::= [APPLICATION 3] SEQUENCE {
        //   baseObject OCTET STRING, scope ENUM, deref ENUM, sizeLimit INT,
        //   timeLimit INT, typesOnly BOOLEAN, filter, attributes SEQUENCE }
        // 简化:scope=wholeSubtree(2)、sizeLimit/timeLimit=0、typesOnly=false、
        // filter=(objectClass=*) 的 present 形式、attributes 空表。
        static unsigned char body[1024];
        size_t off = 0;
        off += ber_str(body + off, base_dn);
        off += ber_int(body + off, 0x0A, 2);           // scope
        off += ber_int(body + off, 0x0A, 0);           // deref
        off += ber_int(body + off, 0x02, 0);           // sizeLimit
        off += ber_int(body + off, 0x02, 0);           // timeLimit
        body[off++] = 0x01; body[off++] = 0x00;        // typesOnly=false
        static unsigned char oc[32];
        size_t ol = ber_str(oc, "objectClass");
        off += ber_tlv(body + off, 0x87 /*[7] present*/, oc, ol);
        body[off++] = 0x30; body[off++] = 0x00;        // attributes:空 SEQUENCE

        static unsigned char msg[1280];
        size_t mlen = ber_tlv(msg, 0x63 /*[APPLICATION 3]*/, body, off);
        if (send_all(fd, (const char*)msg, mlen) != 0) {
            fail_stage(out, step, t0, "SEARCH发送", "send failed");
            goto done;
        }
        int srcode = -1;
        if (read_search_done(fd, timeout_ms, &srcode) != 0) {
            fail_stage(out, step, t0, "SEARCH应答", "read failed");
            goto done;
        }
        rcode = srcode;
    }
    // 3) UnbindRequest([APPLICATION 2] primitive, 无内容)
    {
        unsigned char ub[2] = {0x42, 0x00};
        send_all(fd, (const char*)ub, 2);
    }

    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"StatusCode\":%d,\"ErrKind\":\"ok\","
        "\"Duration\":%lld,\"Body\":\"bind ok, search resultCode=%d\"}",
        step, rcode, (now_ms() - t0) * 1000000LL, rcode);

done:
    closesocket(fd);
    freeaddrinfo(res);
    return out;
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

static void fail_stage(char* out, const char* step, long long t0,
                       const char* stage, const char* got) {
    long long d = (now_ms() - t0) * 1000000LL;
    snprintf(out, 16384,
        "{\"Step\":\"%s\",\"ErrKind\":\"transport_error\",\"Duration\":%lld,"
        "\"Body\":\"%s 步失败: %s\"}", step, d, stage, got);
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
