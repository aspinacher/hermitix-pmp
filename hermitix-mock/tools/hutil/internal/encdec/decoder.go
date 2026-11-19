package encdec

// GBK/cp936 解码**故意不用 golang.org/x/text**：
// 本机离线模块缓存里没有它，而「无公网环境必须离线可跑」是硬约束
// （离线物料只在 offline/ + settings-offline.xml.template）。
//
// 那这两个编码怎么办？**不实现**。理由（与 Python 侧的教训一致）：
//   - 本仓所有日志/Output 都由 logback 显式配成 UTF-8（实测 logs/service.log
//     536 行中文 utf8_strict=OK、FFFD=0）；
//   - Python 侧那三级回落其实**从未生效过**——`bytes.decode(enc, errors='replace')`
//     不抛异常，"UTF-8 失败就回落 GBK"的判断从来没成立，总是直接 replace；
//   - 真遇到非 UTF-8 输出，静默换成 GBK 反而会把乱码洗成"看得见的乱字"，
//     比明确报错更难排查。
//
// 故 Go 侧只做 UTF-8 严格判定，失败则**显式标注 [解码:replace]** 让调用方看见。
// 这是与 Python 的*意图*一致、并修正其*行为*的一处。

// decodeGBK 不存在：见上。保留此签名仅为让调用点集中在一处、将来若离线物料
// 补齐了 x/text 可直接实现。
func decodeGBK(_ []byte) (string, bool) {
	return "", false
}
