//! SSE 实时流的 Rust 客户端（桌面运行页的实时曲线数据源）。
//!
//! <b>刻意不引 eventsource 库</b>：引擎的 SSE 是"每秒一行 data: {...}"的
//! 最小子集（无重连语义要求——断线就重调 discover+重订阅），引一个库
//! 只为解析 `data: ` 前缀不值得。协议参考 C 期 serve 的 sse()：
//! 每帧两行——`data: {json}` + 空行。
use serde_json::Value;
use std::io::{BufRead, BufReader};

/// 一帧实时数据（累计快照）。字段与 serve 的 sse() 输出一致。
#[derive(Debug, Clone, Default)]
pub struct LiveFrame {
    pub iterations: i64,
    pub error_rate: f64,
    pub vusers: i64,
    /// 该秒观测 TPS(增量;closed 模式没有目标 TPS,只画观测)
    pub tps: i64,
    pub avg_ms: f64,
    pub p95_ms: f64,
}

/// 订阅实时流（阻塞式——调用方放到独立线程）。
///
/// * `base`——引擎地址（http://127.0.0.1:port）
/// * `on_frame`——每帧回调；返回 false 表示要停止订阅
/// * `on_error`——连接/读失败（断线）；返回 true 表示要重连
///
/// <b>为什么自己读流而不是 resp.json()</b>：SSE 是无限流，
/// "读一行、解析一帧、回调"的循环要自己写——库只是包了这个循环。
pub fn subscribe(
    base: &str,
    mut on_frame: impl FnMut(LiveFrame),
    mut on_error: impl FnMut(String) -> bool,
) {
    loop {
        match subscribe_once(base, &mut on_frame) {
            Ok(()) => return, // 正常结束（服务端关流）
            Err(e) => {
                if !on_error(e) {
                    return;
                }
                // 断线重连:退避 1 秒,引擎重启后能自动接上
                std::thread::sleep(std::time::Duration::from_secs(1));
            }
        }
    }
}

fn subscribe_once(
    base: &str,
    on_frame: &mut dyn FnMut(LiveFrame),
) -> Result<(), String> {
    let resp = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(30))
        .build()
        .map_err(|e| e.to_string())?
        .get(format!("{base}/api/run/stream"))
        .header("Accept", "text/event-stream")
        .send()
        .map_err(|e| format!("连接失败: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("引擎返回 {}", resp.status()));
    }
    // 按行读:data: 前缀的行是帧,空行是帧边界(SSE 规范)。
    // 引擎侧每帧以 \n\n 结尾,BufReader 的 lines() 恰好一行一行给。
    let reader = BufReader::new(resp);
    for line in reader.lines() {
        let line = line.map_err(|e| format!("读流失败: {e}"))?;
        if let Some(payload) = line.strip_prefix("data: ") {
            let v: Value = serde_json::from_str(payload)
                .map_err(|e| format!("帧不是合法 JSON: {e}"))?;
            on_frame(LiveFrame {
                iterations: v.get("iterations").and_then(|x| x.as_i64()).unwrap_or(0),
                error_rate: v.get("errorRate").and_then(|x| x.as_f64()).unwrap_or(0.0),
                vusers: v.get("vusers").and_then(|x| x.as_i64()).unwrap_or(0),
                tps: v.get("tps").and_then(|x| x.as_i64()).unwrap_or(0),
                avg_ms: v.get("avgMs").and_then(|x| x.as_f64()).unwrap_or(0.0),
                p95_ms: v.get("p95Ms").and_then(|x| x.as_f64()).unwrap_or(0.0),
            });
        }
        // 非 data: 行(空行/注释)跳过
    }
    Ok(())
}