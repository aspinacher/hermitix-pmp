// echo —— hermitix-load 协议插件最小示例。
//
// 它做的事：把收到的请求原样回显。功能上毫无用处，
// 但把"一个协议插件需要实现什么"这件事完整演示一遍，
// 且它是**能跑起来的**——copychange 比读文档快。
//
// 编译成 DLL：
//
//	gcc -shared -o echo.dll echo.c
//
// 然后：
//
//	cp echo.dll <hermitix.exe 同级>/plugins/
//	hermitix-load run examples/plugin/scenario.yaml
//
// 启动日志应出现：
//
//	[信息] 插件: 已加载 1 个协议插件: [echo]
//
// ---------------------------------------------------------------------
// 为什么是 C 而不是 Go
// ---------------------------------------------------------------------
// 宿主通过 LoadLibrary + GetProcAddress 装载插件，所以插件只要导出
// 约定名字的一组 C 函数即可。用 C 写的额外好处：产物不依赖任何运行时
// （Go 的 cgo DLL 会带上 MinGW 运行库），拷过去就能用。
//
// 若你更想用 Go 写插件，见 README.md 的"用 Go 写插件"一节——
// 那需要 cgo，产物会变大且依赖运行库，是明确的取舍。
//
// ---------------------------------------------------------------------
// 三条必须遵守的契约，违反了会静默出错或直接崩
// ---------------------------------------------------------------------
//  1. 函数名必须与宿主的常量逐字一致（拼错一个字母的表现是
//     "插件没被加载"，而没有任何错误提示）。
//  2. 返回给宿主的字符串必须用 malloc 分配，且必须导出
//     hermitix_driver_free。宿主用这个函数归还内存——
//     两边 CRT 不同时用各自的 free 会崩，或更糟：静默堆损坏。
//  3. hermitix_driver_abi_version 必须返回与宿主相同的版本号（现为 1）。
//     不一致时插件会被拒绝加载并在日志里说明原因。

#include <stdlib.h>
#include <string.h>

// ABI 版本。宿主只加载与自已版本一致的插件。
// 升 ABI 时这里要跟着改，否则旧插件会被拒（那是期望行为）。
#define HERMITIX_PLUGIN_ABI 1

__declspec(dllexport) int hermitix_driver_abi_version(void) {
    return HERMITIX_PLUGIN_ABI;
}

// 驱动名，也是场景里 protocol.driver 要填的值。
__declspec(dllexport) const char* hermitix_driver_name(void) {
    return "echo";
}

// 建立会话。cfg 是宿主序列化后的 JSON（endpoint/headers/options...）。
//
// 真实驱动在这里 dial 目标；echo 不需要连接，返回一个非空句柄即可。
// **句柄对宿主是不透明的**：它只会原样传回给 do/close，不要指望
// 它是什么特定值。
__declspec(dllexport) void* hermitix_driver_open(const char* cfg) {
    (void)cfg;
    return (void*)0xEC0;  /* 任意非空值，仅用于证明"开会话成功了" */
}

// 执行一次交互。request_json 是宿主序列化的请求。
// 返回值必须是 malloc 分配的字符串（见文件头契约 2）。
//
// **响应必须是能反序列化成 proto.Result 的 JSON**，字段名（大小写不敏感）：
//
//	{"Step": "...", "StatusCode": 200, "Body": "...",
//	 "ErrKind": "ok", "Duration": 1234567}
//
// Duration 的单位是**纳秒**（Go time.Duration 的 JSON 表示），
// 不给就是 0——上层记 netMs 时会拿到 0。真实驱动要如实填，
// 否则报表上"网络段耗时"恒 0，而那是 docs/03 承诺的核心观测。
//
// ErrKind 的合法值（与 metrics 的六分类一致）：
//	ok / transport_error / protocol_error / check_failed / script_error
//	init_failed 只属于 open 阶段，不要在这里用。
//
// echo 返回一个固定的合法 Result。
//
// **不要把请求原样嵌进 Body**：请求 JSON 里有引号和大括号，
// 拼进去会提前终止 Body 字符串、破坏外层 JSON 结构
// （实测宿主报"插件响应不是合法 JSON"，而报错看不出是拼接的问题）。
// 要转义才行，而示例没必要为演示转付这个代价。
// 真实驱动在这里做真实 IO 并填上真实响应。
__declspec(dllexport) char* hermitix_driver_do(void* handle,
                                                const char* request_json) {
    (void)handle;
    (void)request_json;  /* echo 不需要看请求内容 */

    static const char* resp =
        "{\"Step\":\"echo\",\"StatusCode\":200,\"ErrKind\":\"ok\","
        "\"Duration\":1000000,\"Body\":\"ok\"}";

    size_t n = strlen(resp);
    char* out = (char*)malloc(n + 1);
    if (out == 0) {
        return 0;  /* 分配失败：宿主会把空返回当成错误报出来 */
    }
    memcpy(out, resp, n + 1);
    return out;
}

// 释放本插件分配的内存。**必须导出**，且必须用本 DLL 的 free。
__declspec(dllexport) void hermitix_driver_free(char* p) {
    free(p);
}

// 关闭会话。可重复调用（宿主可能调两次，第二次传空句柄）。
__declspec(dllexport) void hermitix_driver_close(void* handle) {
    (void)handle;
}
