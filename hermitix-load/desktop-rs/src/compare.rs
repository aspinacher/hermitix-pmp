//! 迭代对比（本次 vs 上一次）。
//!
//! **为什么需要**：多项目多次迭代的最终问题是"这次比上次好还是坏"。
//! 单看一次报告只能知道"现在多少"，对比才能知道"改了以后有没有变好"。
//! 对比口径与趋势曲线一致：TPS、迭代数、错误率、事务 P95。

use serde_json::Value;

use crate::analysis::AnalysisTable;

/// 一对报告的对比结果。
#[derive(Debug, Clone)]
pub struct CompareResult {
    pub tables: Vec<AnalysisTable>,
    /// 一句话结论(改善/持平/恶化)
    pub verdict: String,
}

/// 对比两次运行(older = 上一次, newer = 本次)。
pub fn compare(older: &Value, newer: &Value) -> CompareResult {
    let mut tables = Vec::new();

    let o_tps = num(older, "tps");
    let n_tps = num(newer, "tps");
    let o_err = error_rate(older);
    let n_err = error_rate(newer);
    let o_it = iterations(older);
    let n_it = iterations(newer);

    // ---- 关键指标对比 ----
    let mut head = vec!["指标".to_string(), "上次".to_string(), "本次".to_string(), "变化".to_string()];
    let mut rows = Vec::new();
    rows.push(delta_row("平均 TPS", o_tps, n_tps, 1.0, true));
    rows.push(delta_row("错误率(%)", o_err, n_err, 1.0, false));
    rows.push(delta_row("总迭代", o_it, n_it, 0.0, true));
    tables.push(AnalysisTable {
        title: "关键指标对比(本次 vs 上一次)".into(),
        headers: std::mem::take(&mut head),
        rows,
    });

    // ---- 事务 P95 对比(只看两次都有的事务) ----
    let o_tx = tx_map(older);
    let n_tx = tx_map(newer);
    let mut tx_rows = Vec::new();
    for (name, o) in &o_tx {
        if let Some(n) = n_tx.get(name) {
            tx_rows.push(delta_row(
                &format!("{name} P95"),
                *o,
                *n,
                0.0,
                false,
            ));
        }
    }
    if !tx_rows.is_empty() {
        // 降幅大的排前面(先看改善最明显的)
        tx_rows.sort_by(|a, b| {
            let da: f64 = a.get(3).and_then(|s| s.parse().ok()).unwrap_or(0.0);
            let db: f64 = b.get(3).and_then(|s| s.parse().ok()).unwrap_or(0.0);
            da.partial_cmp(&db).unwrap_or(std::cmp::Ordering::Equal)
        });
        tables.push(AnalysisTable {
            title: "事务 P95 对比".into(),
            headers: vec![
                "事务".into(),
                "上次".into(),
                "本次".into(),
                "变化".into(),
            ],
            rows: tx_rows,
        });
    }

    // ---- 结论 ----
    let verdict = if o_tps > 0.0 && n_tps > 0.0 {
        let tps_up = n_tps >= o_tps;
        let err_down = n_err <= o_err;
        match (tps_up, err_down) {
            (true, true) => "改善: TPS 未降且错误率未升".to_string(),
            (true, false) => "部分改善: TPS 提升但错误率上升".to_string(),
            (false, true) => "部分改善: 错误率下降但 TPS 下降".to_string(),
            (false, false) => "恶化: TPS 下降且错误率上升".to_string(),
        }
    } else {
        "数据不足,无法给出结论".to_string()
    };

    CompareResult { tables, verdict }
}

/// 造一行对比(值 + 变化率文本)。
fn delta_row(name: &str, old: f64, new: f64, _scale: f64, up_is_good: bool) -> Vec<String> {
    let change = if old > 0.0 {
        let pct = (new - old) / old * 100.0;
        let arrow = if pct >= 0.0 { "+" } else { "" };
        let mark = if pct.abs() < 0.5 {
            "持平"
        } else if (pct > 0.0) == up_is_good {
            "改善"
        } else {
            "恶化"
        };
        format!("{arrow}{pct:.1}% ({mark})")
    } else if new > 0.0 {
        "新增".to_string()
    } else {
        "-".to_string()
    };
    vec![
        name.to_string(),
        fmt(old),
        fmt(new),
        change,
    ]
}

fn fmt(v: f64) -> String {
    if v.fract() == 0.0 && v.abs() < 1e9 {
        format!("{}", v as i64)
    } else {
        format!("{v:.2}")
    }
}

fn num(v: &Value, key: &str) -> f64 {
    v.get(key).and_then(|x| x.as_f64()).unwrap_or(0.0)
}

fn iterations(v: &Value) -> f64 {
    v.get("total")
        .and_then(|t| t.get("iterations"))
        .and_then(|x| x.as_i64())
        .unwrap_or(0) as f64
}

/// 错误率(百分数)。
fn error_rate(v: &Value) -> f64 {
    let total = v.get("total");
    let it = total
        .and_then(|t| t.get("iterations"))
        .and_then(|x| x.as_i64())
        .unwrap_or(0);
    if it <= 0 {
        return 0.0;
    }
    let errs = total.and_then(|t| t.get("errors")).and_then(|x| x.as_object());
    let sum: i64 = errs
        .map(|m| {
            m.iter()
                .filter(|(k, _)| k.as_str() != "ok")
                .filter_map(|(_, v)| v.as_i64())
                .sum()
        })
        .unwrap_or(0);
    sum as f64 / it as f64 * 100.0
}

/// 事务名 → P95。
fn tx_map(v: &Value) -> std::collections::HashMap<String, f64> {
    let mut out = std::collections::HashMap::new();
    if let Some(tx) = v
        .get("total")
        .and_then(|t| t.get("tx"))
        .and_then(|x| x.as_object())
    {
        for (name, st) in tx {
            let p95 = st
                .get("latencyStat")
                .and_then(|l| l.get("p95Ms"))
                .and_then(|x| x.as_f64())
                .unwrap_or(0.0);
            out.insert(name.clone(), p95);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rep(tps: f64, it: i64, errs: i64, p95: f64) -> Value {
        serde_json::json!({
            "scenario": "S",
            "tps": tps,
            "total": {
                "iterations": it,
                "errors": {"ok": it - errs, "timeout": errs},
                "tx": {"查询": {"latencyStat": {"count": it, "p95Ms": p95}}}
            }
        })
    }

    #[test]
    fn 改善被识别() {
        let r = compare(&rep(100.0, 1000, 20, 100.0), &rep(120.0, 1000, 10, 80.0));
        assert!(r.verdict.starts_with("改善"));
    }

    #[test]
    fn 恶化被识别() {
        let r = compare(&rep(120.0, 1000, 10, 80.0), &rep(100.0, 1000, 20, 100.0));
        assert!(r.verdict.starts_with("恶化"));
    }

    #[test]
    fn 关键指标含变化列() {
        let r = compare(&rep(100.0, 1000, 20, 100.0), &rep(120.0, 1000, 10, 80.0));
        let t = &r.tables[0];
        assert_eq!(t.headers[3], "变化");
        // TPS 100 → 120 = +20.0%(改善)
        let tps = t.rows.iter().find(|x| x[0] == "平均 TPS").unwrap();
        assert!(tps[3].contains("+20.0%"));
        assert!(tps[3].contains("改善"));
    }

    #[test]
    fn 事务P95对比存在() {
        let r = compare(&rep(100.0, 1000, 20, 100.0), &rep(120.0, 1000, 10, 80.0));
        let tx = r.tables.iter().find(|x| x.title.contains("P95")).unwrap();
        assert_eq!(tx.rows[0][0], "查询 P95");
        assert!(tx.rows[0][3].contains("-20.0%"));
    }

    #[test]
    fn 数据不足不给结论() {
        let r = compare(&serde_json::json!({}), &serde_json::json!({}));
        assert!(r.verdict.contains("数据不足"));
    }
}
