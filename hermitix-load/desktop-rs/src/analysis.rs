//! 结果分析表格：把终局摘要拆成可读表格。
//!
//! 文字摘要能看出"有没有错"，看不出"错多少、快多少、够不够"——
//! 结果分析要的是量级对比，所以事务/错误/SLA 各出一张表。

use serde_json::Value;

/// 一张表：表头 + 行。
#[derive(Debug, Clone)]
pub struct AnalysisTable {
    pub title: String,
    pub headers: Vec<String>,
    pub rows: Vec<Vec<String>>,
}

/// 从终局摘要(report)解析出分析表格。
///
/// report 形状(JsonSink.Summary):
/// `scenario/total{iterations, errors{...}, tx{name: {latencyStat{count,
/// avgMs, p95Ms,...}}}}/tps/elapsedSec/sla`
pub fn tables(report: &Value) -> Vec<AnalysisTable> {
    let mut out = Vec::new();

    // ---- 概览 ----
    let mut head = vec!["指标".to_string(), "值".to_string()];
    let mut rows = Vec::new();
    let scen = report.get("scenario").and_then(|x| x.as_str()).unwrap_or("");
    rows.push(vec!["场景".into(), scen.to_string()]);
    if let Some(v) = report.get("tps").and_then(|x| x.as_f64()) {
        rows.push(vec!["平均 TPS".into(), format!("{v:.1}")]);
    }
    if let Some(v) = report.get("elapsedSec").and_then(|x| x.as_f64()) {
        rows.push(vec!["时长(秒)".into(), format!("{v:.1}")]);
    }
    let total = report.get("total");
    if let Some(it) = total
        .and_then(|t| t.get("iterations"))
        .and_then(|x| x.as_i64())
    {
        rows.push(vec!["总迭代".into(), it.to_string()]);
    }
    // 错误率:非 ok 的错误数 / 总迭代
    if let (Some(t), Some(it)) = (total, total.and_then(|t| t.get("iterations")).and_then(|x| x.as_i64())) {
        if let Some(errs) = t.get("errors").and_then(|x| x.as_object()) {
            let err_sum: i64 = errs
                .iter()
                .filter(|(k, _)| k.as_str() != "ok")
                .filter_map(|(_, v)| v.as_i64())
                .sum();
            if it > 0 {
                rows.push(vec![
                    "错误率".into(),
                    format!("{:.3}%", err_sum as f64 / it as f64 * 100.0),
                ]);
            }
        }
    }
    out.push(AnalysisTable {
        title: "概览".into(),
        headers: std::mem::take(&mut head),
        rows,
    });

    // ---- 事务 ----
    if let Some(tx) = total.and_then(|t| t.get("tx")).and_then(|x| x.as_object()) {
        let mut rows = Vec::new();
        for (name, st) in tx {
            let ls = st.get("latencyStat");
            let count = ls.and_then(|l| l.get("count")).and_then(|x| x.as_i64()).unwrap_or(0);
            let avg = ls.and_then(|l| l.get("avgMs")).and_then(|x| x.as_f64());
            let p50 = ls.and_then(|l| l.get("p50Ms")).and_then(|x| x.as_f64());
            let p95 = ls.and_then(|l| l.get("p95Ms")).and_then(|x| x.as_f64());
            let p99 = ls.and_then(|l| l.get("p99Ms")).and_then(|x| x.as_f64());
            let max = ls.and_then(|l| l.get("maxMs")).and_then(|x| x.as_f64());
            // sumMs/count 兜底(有的版本只有这两个)
            let avg = avg.or_else(|| {
                let sum = ls.and_then(|l| l.get("sumMs")).and_then(|x| x.as_f64())?;
                if count > 0 { Some(sum / count as f64) } else { None }
            });
            let f = |v: Option<f64>| match v {
                Some(x) => format!("{x:.1}"),
                None => "-".to_string(),
            };
            rows.push(vec![
                name.clone(),
                count.to_string(),
                f(avg),
                f(p50),
                f(p95),
                f(p99),
                f(max),
            ]);
        }
        // 按 P95 降序(最慢的排前面——先看瓶颈)
        rows.sort_by(|a, b| {
            let pa: f64 = a.get(4).and_then(|s| s.parse().ok()).unwrap_or(0.0);
            let pb: f64 = b.get(4).and_then(|s| s.parse().ok()).unwrap_or(0.0);
            pb.partial_cmp(&pa).unwrap_or(std::cmp::Ordering::Equal)
        });
        if !rows.is_empty() {
            out.push(AnalysisTable {
                title: "事务耗时(按 P95 降序)".into(),
                headers: vec![
                    "事务".into(),
                    "次数".into(),
                    "平均ms".into(),
                    "P50".into(),
                    "P95".into(),
                    "P99".into(),
                    "最大".into(),
                ],
                rows,
            });
        }
    }

    // ---- 错误分类 ----
    if let Some(errs) = total.and_then(|t| t.get("errors")).and_then(|x| x.as_object()) {
        let mut rows: Vec<Vec<String>> = Vec::new();
        for (k, v) in errs {
            if k.as_str() == "ok" {
                continue;
            }
            let n = v.as_i64().unwrap_or(0);
            if n == 0 {
                continue;
            }
            rows.push(vec![k.clone(), n.to_string()]);
        }
        rows.sort_by(|a, b| {
            let na: i64 = a.get(1).and_then(|s| s.parse().ok()).unwrap_or(0);
            let nb: i64 = b.get(1).and_then(|s| s.parse().ok()).unwrap_or(0);
            nb.cmp(&na)
        });
        if !rows.is_empty() {
            out.push(AnalysisTable {
                title: "错误分类(按次数降序)".into(),
                headers: vec!["错误类型".into(), "次数".into()],
                rows,
            });
        }
    }

    // ---- SLA 判定 ----
    let sla_val: Option<Value> = match report.get("sla") {
        Some(Value::String(s)) => serde_json::from_str(s).ok(),
        Some(other) => Some(other.clone()),
        None => None,
    };
    if let Some(list) = sla_val.and_then(|x| x.as_array().cloned()) {
        let mut rows = Vec::new();
        for r in list {
            let name = r.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let expected = r.get("expected").and_then(|x| x.as_str()).unwrap_or("");
            let actual = r.get("actual").and_then(|x| x.as_str()).unwrap_or("");
            let passed = r.get("passed").and_then(|x| x.as_bool()).unwrap_or(false);
            let insuff = r.get("insufficient").and_then(|x| x.as_bool()).unwrap_or(false);
            let verdict = if insuff {
                "数据不足"
            } else if passed {
                "达成"
            } else {
                "未达成"
            };
            rows.push(vec![
                name.to_string(),
                verdict.to_string(),
                expected.to_string(),
                actual.to_string(),
            ]);
        }
        if !rows.is_empty() {
            out.push(AnalysisTable {
                title: "SLA 判定".into(),
                headers: vec![
                    "规则".into(),
                    "结论".into(),
                    "期望".into(),
                    "实际".into(),
                ],
                rows,
            });
        }
    }

    out
}

/// 表格 → 文本(供无 GTK 的场景或导出用)。
pub fn tables_to_text(tables: &[AnalysisTable]) -> String {
    let mut out = String::new();
    for t in tables {
        out.push_str(&format!("【{}】\n", t.title));
        out.push_str(&format!("  {}\n", t.headers.join(" | ")));
        for r in &t.rows {
            out.push_str(&format!("  {}\n", r.join(" | ")));
        }
        out.push('\n');
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 真实终局摘要形状(JsonSink.Summary)。
    fn sample() -> Value {
        serde_json::json!({
            "scenario": "订单压测",
            "tps": 120.5,
            "elapsedSec": 30.0,
            "total": {
                "iterations": 1000,
                "errors": {"ok": 980, "timeout": 15, "conn_refused": 5},
                "tx": {
                    "查询订单": {"latencyStat": {"count": 500, "avgMs": 40.0,
                        "p50Ms": 35.0, "p95Ms": 90.0, "p99Ms": 120.0, "maxMs": 300.0}},
                    "提交": {"latencyStat": {"count": 500, "sumMs": 15000.0,
                        "p50Ms": 25.0, "p95Ms": 60.0}}
                }
            },
            "sla": "[{\"name\":\"错误率\",\"expected\":\"全部 < 1.00%\",\"actual\":\"2.00%\",\"passed\":false,\"insufficient\":false}]"
        })
    }

    #[test]
    fn 概览含错误率() {
        let t = tables(&sample());
        let ov = &t[0];
        assert_eq!(ov.title, "概览");
        // 错误率 = (15+5)/1000 = 2%
        let row = ov.rows.iter().find(|r| r[0] == "错误率").unwrap();
        assert_eq!(row[1], "2.000%");
    }

    #[test]
    fn 事务按P95降序且补齐均值() {
        let t = tables(&sample());
        let tx = t.iter().find(|x| x.title.contains("事务")).unwrap();
        // 查询订单 P95=90 > 提交 P95=60 → 查询订单在前
        assert_eq!(tx.rows[0][0], "查询订单");
        // 提交只有 sumMs/count → 平均 = 15000/500 = 30
        let sub = tx.rows.iter().find(|r| r[0] == "提交").unwrap();
        assert_eq!(sub[2], "30.0");
    }

    #[test]
    fn 错误分类按次数降序() {
        let t = tables(&sample());
        let err = t.iter().find(|x| x.title.contains("错误")).unwrap();
        assert_eq!(err.rows[0][0], "timeout");
        assert_eq!(err.rows[1][0], "conn_refused");
    }

    #[test]
    fn sla结论可读() {
        let t = tables(&sample());
        let sla = t.iter().find(|x| x.title.contains("SLA")).unwrap();
        assert_eq!(sla.rows[0][1], "未达成");
        assert_eq!(sla.rows[0][0], "错误率");
    }

    #[test]
    fn 文本导出非空() {
        let txt = tables_to_text(&tables(&sample()));
        assert!(txt.contains("订单压测"));
        assert!(txt.contains("查询订单"));
    }
}
