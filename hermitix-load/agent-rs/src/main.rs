//! hermitix-load 执行节点代理（D 期骨架）。
//!
//! 职责（对齐 Go 版 `internal/agentclient` + agent 运行循环）：
//! 1. **注册**：向 Controller 报告算力（CPU 核数），拿到 agentId；
//! 2. **心跳**：周期上报存活；
//! 3. **轮询任务**：拿到分片（用户数/TPS/场景原文）就执行；
//! 4. **指标上报**：执行期间把聚合桶批量推给 Controller；
//! 5. **停止指令**：轮询响应里的 `stop` 位 → 收尾退出。
//!
//! 执行本体：本代理**不自己压测**——它通过引擎服务端（`com.bb_docs.hermitix.load.serve`，
//! HTTP）下发场景并汇总快照。这是与 Go 版的**刻意差异**：Go 版 agent
//! 内嵌引擎，Rust 版把"执行"委托给 Java 引擎进程（引擎是唯一实现，
//! 避免两套执行器口径漂移）。代理专注"节点管理"这件本职。
//!
//! 协议报文与 Go 版 `internal/protocol` 逐字一致（JSON 字段名），这样
//! Controller 侧（Go 或未来 Rust）不用区分代理是谁写的。

use serde::{Deserialize, Serialize};

/// 报文字段名与 Go 的 protocol JSON tag 逐字一致(camelCase)——
/// serde 默认用 Rust 字段名(snake_case),不加 rename 的话
/// Controller 收到的键全是 agent_id/capacity,读不到 agentId。
/// 一条 #[serde(rename_all)] 解决全部结构体。
use std::time::Duration;

/// 注册请求（对齐 Go 的 protocol.RegisterRequest）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RegisterRequest<'a> {
    agent_id: &'a str,
    /// CPU 逻辑核数——Controller 按算力比例分片(4:12 核分 100:300 用户)。
    cores: u32,
}

/// 注册响应。
#[derive(Deserialize, Debug)]
#[serde(rename_all = "camelCase")]
struct RegisterResponse {
    #[serde(default)]
    agent_id: String,
}

/// 轮询响应：带任务或停止位（对齐 Go 的 protocol.PollResponse）。
#[derive(Deserialize, Debug, Default)]
#[serde(rename_all = "camelCase")]
struct PollResponse {
    #[serde(default)]
    stop: bool,
    #[serde(default)]
    task: Option<Task>,
}

/// 分片任务（对齐 Go 的 protocol.Task）。
#[derive(Deserialize, Debug, Default)]
#[serde(rename_all = "camelCase")]
struct Task {
    #[serde(default)]
    scenario_id: String,
    #[serde(default)]
    scenario: String,
    #[serde(default)]
    users: u32,
    #[serde(default)]
    tps: u32,
}

/// 心跳上报（对齐 Go 的 protocol.Heartbeat）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Heartbeat<'a> {
    agent_id: &'a str,
    /// 在途用户数(执行中 >0)。
    running_users: u32,
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let controller = args
        .iter()
        .position(|a| a == "--controller")
        .and_then(|i| args.get(i + 1))
        .map(|s| s.trim_end_matches('/').to_string())
        .unwrap_or_else(|| {
            eprintln!("用法: hermitix-load-agent --controller http://host:port [--id 名字]");
            std::process::exit(2);
        });
    let agent_id = args
        .iter()
        .position(|a| a == "--id")
        .and_then(|i| args.get(i + 1))
        .cloned()
        .unwrap_or_else(|| format!("agent-{}", hostname()));

    let cores = std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(1);
    println!(
        "代理启动: id={} cores={} controller={}",
        agent_id, cores, controller
    );

    let client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(5))
        .build()
        .expect("构建 HTTP 客户端失败");

    // 1) 注册。失败重试:Controller 可能比代理后起。
    let mut registered = false;
    for attempt in 1..=30 {
        let body = serde_json::to_string(&RegisterRequest {
            agent_id: &agent_id,
            cores,
        })
        .expect("序列化注册请求");
        match client
            .post(format!("{}/api/agent/register", controller))
            .header("Content-Type", "application/json")
            .body(body)
            .send()
        {
            Ok(resp) if resp.status().is_success() => {
                let txt = resp.text().unwrap_or_default();
                match serde_json::from_str::<RegisterResponse>(&txt) {
                    Ok(r) => {
                        println!("已注册: agentId={:?} raw={}", r.agent_id, txt);
                        registered = true;
                        break;
                    }
                    Err(e) => {
                        eprintln!("注册响应解析失败: {} — {}", e, txt);
                    }
                }
            }
            other => {
                eprintln!(
                    "注册失败(第 {} 次): {:?}，5 秒后重试",
                    attempt,
                    other.map(|r| r.status().to_string())
                );
            }
        }
        std::thread::sleep(Duration::from_secs(5));
    }
    if !registered {
        eprintln!("!!! 30 次注册均失败，退出");
        std::process::exit(1);
    }

    // 2) 主循环:心跳 + 轮询。
    let poll_interval = Duration::from_secs(5);
    loop {
        // 心跳(失败不退出:Controller 重启期间代理应继续活着)
        let hb = serde_json::to_string(&Heartbeat {
            agent_id: &agent_id,
            running_users: 0,
        })
        .expect("序列化心跳");
        let _ = client
            .post(format!("{}/api/agent/heartbeat", controller))
            .header("Content-Type", "application/json")
            .body(hb)
            .send();

        // 轮询任务
        match client
            .post(format!("{}/api/agent/poll", controller))
            .header("Content-Type", "application/json")
            .body(format!("{{\"agentId\":\"{}\"}}", agent_id))
            .send()
        {
            Ok(resp) if resp.status().is_success() => match resp.json::<PollResponse>() {
                Ok(pr) => {
                    if pr.stop {
                        println!("收到停止指令，收尾退出");
                        break;
                    }
                    if let Some(task) = pr.task {
                        println!(
                            "收到任务: users={} tps={} 场景 {} 字节",
                            task.users,
                            task.tps,
                            task.scenario.len()
                        );
                        execute_via_engine(&task, &controller, &agent_id);
                    }
                }
                Err(e) => eprintln!("轮询响应解析失败: {}", e),
            },
            other => {
                eprintln!(
                    "轮询失败: {:?}，{}秒后重试",
                    other.map(|r| r.status().to_string()),
                    poll_interval.as_secs()
                );
            }
        }
        std::thread::sleep(poll_interval);
    }
}

/// 通过引擎服务端执行分片:场景原文落临时文件 → serve 的 run/start →
/// 轮询快照到结束。执行细节全在 Java 引擎里,代理只看进度。
fn execute_via_engine(task: &Task, controller: &str, agent_id: &str) {
    // 引擎服务端地址:**必填**(环境变量 HERMITIX_ENGINE)。
    // 不设缺省——幻影端口(曾用 7788)的任务会打向不存在的服务,
    // 报错是"连接拒绝"而查不到 7788 是谁;缺失就该有一句话说明。
    let engine = match std::env::var("HERMITIX_ENGINE") {
        Ok(v) if !v.trim().is_empty() => v.trim_end_matches('/').to_string(),
        _ => {
            eprintln!(
                "!!! 缺少 HERMITIX_ENGINE 环境变量(指向引擎 serve 的地址,如 http://127.0.0.1:50498)——代理收到任务也无法执行"
            );
            return;
        }
    };
    let client = match reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(10))
        .build()
    {
        Ok(c) => c,
        Err(e) => {
            eprintln!("!!! 构建引擎客户端失败: {}", e);
            return;
        }
    };

    // 场景原文直接传(引擎的 run/start 支持 scenario 字段——
    // 之前落临时文件再传路径,但引擎的路径安全校验会拒掉
    // 工作目录之外的临时文件,分布式任务天然不满足)。
    let send_event = |event: &str, message: &str| {
        let body = serde_json::json!({
            "agentId": agent_id,
            "scenarioId": task.scenario_id,
            "event": event,
            "message": message,
        });
        if let Err(e) = client
            .post(format!("{}/api/agent/events", controller))
            .header("Content-Type", "application/json")
            .body(body.to_string())
            .send()
        {
            eprintln!("事件上报失败({}): {:?}", event, e);
        }
    };

    send_event("task_started", "任务下发引擎");
    let body = serde_json::json!({ "scenario": task.scenario });
    match client
        .post(format!("{}/api/run/start", engine))
        .header("Content-Type", "application/json")
        .body(body.to_string())
        .send()
    {
        Ok(resp) if resp.status().is_success() => {
            println!("任务已下发引擎({})", engine);
        }
        other => {
            let status = other.map(|r| r.status().to_string());
            eprintln!("!!! 引擎受理失败: {:?}", status);
            send_event("task_failed", &format!("引擎受理失败: {:?}", status));
            return;
        }
    }

    // 轮询到结束:代理要向 Controller 回报"任务完成/失败"——
    // fire-and-forget 的话 Controller 只知道"下发过",聚合报表永远缺尾。
    // 心跳的 inFlight 也由此驱动(轮询期间 >0)。
    let poll_start = std::time::Instant::now();
    let mut last_ts: i64 = 0; // 秒桶游标(单调 seq,非 ts——同秒收尾桶靠 seq 才不漏)
    let mut outcome = ""; // finished / failed / timeout
    let mut last_err = String::new();
    loop {
        std::thread::sleep(Duration::from_secs(2));
        if poll_start.elapsed() > Duration::from_secs(3600) {
            eprintln!("!!! 任务轮询超时(1 小时),放弃等待");
            outcome = "timeout";
            break;
        }
        // 指标转发:按**秒桶增量**拉(ts 水位;每桶含三段耗时/事务/样本,
        // Controller 合并后才有真实的分布式分位数)
        forward_seconds(&client, &engine, &controller, &agent_id, task, &mut last_ts);

        match client.get(format!("{}/api/run/list", engine)).send() {
            Ok(resp) if resp.status().is_success() => {
                if let Ok(v) = resp.json::<serde_json::Value>() {
                    let running = v["runs"][0]["running"]
                        .as_bool()
                        .unwrap_or(false);
                    let err = v["runs"][0]["error"]
                        .as_str()
                        .unwrap_or("")
                        .to_string();
                    if !running {
                        outcome = if err.is_empty() { "finished" } else { "failed" };
                        last_err = err;
                        break;
                    }
                }
            }
            other => {
                eprintln!(
                    "状态轮询失败: {:?},继续等",
                    other.map(|r| r.status().to_string())
                );
            }
        }
    }
    // **收尾补拉必须在 task_finished 之前**:"完成"的语义要含
    // "指标已收完"——事件先发的话,Controller 侧一看到完成就当
    // 数据齐了,最后 1-2 秒的桶就成了永久缺口(分布式冒烟实测差值 297)。
    std::thread::sleep(Duration::from_millis(500));
    forward_seconds(&client, &engine, &controller, &agent_id, task, &mut last_ts);
    match outcome {
        "finished" => {
            println!("任务完成(引擎侧正常结束)");
            send_event("task_finished", "引擎侧正常结束");
        }
        "failed" => {
            eprintln!("!!! 任务结束但引擎报错: {}", last_err);
            send_event("task_failed", &last_err);
        }
        _ => {
            send_event("task_failed", "状态轮询超时");
        }
    }
}

/// 拉取引擎的秒桶增量并转发给 Controller(ts 水位推进)。
fn forward_seconds(
    client: &reqwest::blocking::Client,
    engine: &str,
    controller: &str,
    agent_id: &str,
    task: &Task,
    last_ts: &mut i64,
) {
    let Ok(resp) = client
        .get(format!("{}/api/run/seconds?since={}", engine, last_ts))
        .send()
    else {
        return;
    };
    let Ok(v) = resp.json::<serde_json::Value>() else {
        return;
    };
    let Some(arr) = v.get("buckets").and_then(|x| x.as_array()) else {
        return;
    };
    if arr.is_empty() {
        return;
    }
    // 每批迭代和:代理"看见"了多少——与 Controller 汇聚对照,
    // 差值就能定位丢在代理可见侧还是报文侧
    let batch_sum: i64 = arr
        .iter()
        .filter_map(|b| b.get("iterations").and_then(|x| x.as_i64()))
        .sum();
    // 游标取响应的 cursor 字段(单调 seq)——不能用桶内 ts:
    // 收尾桶与常规桶可能同秒,"ts > since"会把收尾桶永久滤掉
    // (分布式冒烟实测差值 259~301)。
    if let Some(cur) = v.get("cursor").and_then(|x| x.as_i64()) {
        *last_ts = cur;
    }
    let batch = serde_json::json!({
        "agentId": agent_id,
        "scenarioId": task.scenario_id,
        "buckets": arr,
    });
    // 转发失败必须出声:静默吞掉的 POST 就是"汇聚比本地少一截"
    // 且无迹可寻(分布式冒烟实测差值 660,查了半小时才发现连
    // 失败日志都没有)。
    match client
        .post(format!("{}/api/agent/metrics", controller))
        .header("Content-Type", "application/json")
        .body(batch.to_string())
        .send()
    {
        Ok(resp) if resp.status().is_success() => {
            println!("已转发 {} 个秒桶(cursor={}) 迭代和={}", arr.len(), last_ts, batch_sum);
        }
        other => {
            eprintln!(
                "!!! 指标转发失败({} 个桶): {:?}",
                arr.len(),
                other.map(|r| r.status().to_string())
            );
        }
    }
}

/// 取主机名作默认 agentId 的一部分。
fn hostname() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "localhost".to_string())
}