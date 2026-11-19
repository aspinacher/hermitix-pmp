//! 场景表单的解析与生成（docs/20 §9.2 表单化设计——LoadRunner 思想：
//! 设计 = 表单调参，YAML 只是存储格式，不该让用户写文本）。
//!
//! <b>解析范围刻意收窄</b>：只支持本工程模板/示例产出的形状
//! （flow 风格的 pool/throttle/rampup/run 段 + script 的 type/path）。
//! 表单不是 YAML 编辑器——高级视图（只读）兜住表单覆盖不到的写法，
//! 用户要写复杂场景时看得到原文，但改动仍以表单为准。

/// 表单能表达的全部字段（与场景 YAML 的一一对应）。
#[derive(Debug, Clone, Default)]
pub struct ScenarioForm {
    pub name: String,
    pub script_type: String, // jar/groovy/lua/go
    pub script_path: String,
    pub users: i64,
    pub compose: i64,
    pub send: i64,
    pub throttle_mode: String, // closed/fixed/open
    pub tps: i64,
    pub rampup_mode: String, // all/rampup/step
    /// rampup 模式:启动时长(秒)——每用户间隔 = rampupSec/users
    pub rampup_sec: i64,
    /// step 模式:每批秒数与每批用户数
    pub every_sec: i64,
    pub add_users: i64,
    pub run_mode: String,    // duration/iterations
    pub run_value: i64,      // durationSec 或 iterations
}

/// 从场景原文填充表单。解析不了的字段用缺省值兜底（表单可见即可改）。
pub fn parse(raw: &str) -> ScenarioForm {
    let mut f = ScenarioForm {
        name: str_field(raw, "name").unwrap_or_default(),
        script_type: "lua".to_string(),
        script_path: String::new(),
        users: 4,
        compose: 2,
        send: 2,
        throttle_mode: "closed".to_string(),
        tps: 100,
        rampup_mode: "all".to_string(),
        rampup_sec: 10,
        every_sec: 10,
        add_users: 2,
        run_mode: "duration".to_string(),
        run_value: 30,
    };
    if let Some(sp) = script_field(raw, "path") {
        f.script_path = sp;
    }
    if let Some(st) = script_field(raw, "type") {
        f.script_type = st;
    }
    if let Some(v) = section_int(raw, "pool", "users").or_else(|| int_field(raw, "users")) {
        f.users = v;
    }
    if let Some(v) = section_int(raw, "pool", "compose") {
        f.compose = v;
    }
    if let Some(v) = section_int(raw, "pool", "send") {
        f.send = v;
    }
    if let Some(v) = section_value(raw, "throttle", "mode") {
        f.throttle_mode = v;
    }
    if let Some(v) = section_int(raw, "throttle", "tps").or_else(|| int_field(raw, "tps")) {
        f.tps = v;
    }
    if let Some(v) = section_value(raw, "rampup", "mode") {
        f.rampup_mode = v;
    }
    if let Some(v) = section_int(raw, "rampup", "rampupSec") {
        f.rampup_sec = v;
    }
    if let Some(v) = section_int(raw, "rampup", "everySec") {
        f.every_sec = v;
    }
    if let Some(v) = section_int(raw, "rampup", "addUsers") {
        f.add_users = v;
    }
    if let Some(v) = section_value(raw, "run", "mode") {
        f.run_mode = v;
    }
    if let Some(v) = section_int(raw, "run", "durationSec") {
        f.run_value = v;
    }
    if let Some(v) = section_int(raw, "run", "iterations") {
        // run 段同时有 durationSec 与 iterations 时以 run.mode 为准;
        // 这里只在 mode 是 iterations 时才采
        if f.run_mode == "iterations" {
            f.run_value = v;
        }
    }
    f
}

/// 从原文里摘出**表单不覆盖的顶层段**(params/sinks/sla/……)。
///
/// 为什么必须保留:表单只管六个基础段,原文里的参数化/回流/SLA
/// 是用户劳动——保存即静默丢弃等于数据丢失(实测:预置演示场景带
/// sla,用户在表单里改个用户数保存,SLA 就没了)。这就是 Go 版
/// GUI 的"手术式双向同步"思想:表单动它管的,其余原样保留。
pub fn extra_sections(raw: &str) -> String {
    const COVERED: [&str; 6] = ["name:", "script:", "pool:", "throttle:", "rampup:", "run:"];
    let mut out = String::new();
    let mut keep = false;
    for line in raw.lines() {
        let top = !line.starts_with(' ') && !line.starts_with('\t') && !line.is_empty();
        if top {
            keep = !COVERED.iter().any(|c| line.starts_with(c));
        }
        if keep {
            out.push_str(line);
            out.push('\n');
        }
    }
    out
}

/// 表单 → 场景 YAML（与引擎模板/示例同一形状,flow 风格段）。
pub fn to_yaml(f: &ScenarioForm) -> String {
    let mut s = String::new();
    s.push_str(&format!("name: {}\n", f.name));
    s.push_str(&format!(
        "script: {{type: {}, path: {}}}\n",
        f.script_type, f.script_path
    ));
    s.push_str(&format!(
        "pool: {{users: {}, workers: {{compose: {}, send: {}}}}}\n",
        f.users, f.compose, f.send
    ));
    if f.throttle_mode == "fixed" {
        s.push_str(&format!(
            "throttle: {{mode: fixed, tps: {}}}\n",
            f.tps.max(1)
        ));
    } else {
        s.push_str(&format!("throttle: {{mode: {}}}\n", f.throttle_mode));
    }
    match f.rampup_mode.as_str() {
        "rampup" => s.push_str(&format!(
            "rampup: {{mode: rampup, rampupSec: {}}}\n",
            f.rampup_sec.max(1)
        )),
        "step" => s.push_str(&format!(
            "rampup: {{mode: step, everySec: {}, addUsers: {}}}\n",
            f.every_sec.max(1),
            f.add_users.max(1)
        )),
        _ => s.push_str(&format!("rampup: {{mode: {}}}\n", f.rampup_mode)),
    }
    if f.run_mode == "iterations" {
        s.push_str(&format!("run: {{mode: iterations, iterations: {}}}\n", f.run_value));
    } else {
        s.push_str(&format!(
            "run: {{mode: duration, durationSec: {}}}\n",
            f.run_value
        ));
    }
    s
}

/// 顶层标量字段（首次出现为准）："name: xxx"。
fn str_field(raw: &str, key: &str) -> Option<String> {
    for line in raw.lines() {
        let t = line.trim();
        if let Some(rest) = t.strip_prefix(key) {
            let rest = rest.trim_start();
            if let Some(v) = rest.strip_prefix(':') {
                let v = v.trim().trim_matches('"').trim_matches('\'');
                if !v.is_empty() && !v.contains('{') {
                    return Some(v.to_string());
                }
            }
        }
    }
    None
}

/// 顶层整数（如 users/tps——flow 段里的同名键也能被行扫描命中）。
fn int_field(raw: &str, key: &str) -> Option<i64> {
    for line in raw.lines() {
        let t = line.trim();
        if let Some(rest) = t.strip_prefix(key) {
            let rest = rest.trim_start();
            if let Some(v) = rest.strip_prefix(':') {
                let v = v.trim().trim_end_matches(',').trim_end_matches('}');
                if let Ok(n) = v.parse::<i64>() {
                    return Some(n);
                }
            }
        }
    }
    None
}

/// script: 段里的键（flow 风格 `{type: go, path: x}` 优先,块风格退化为行扫描）。
fn script_field(raw: &str, key: &str) -> Option<String> {
    for line in raw.lines() {
        let t = line.trim();
        if t.starts_with("script:") {
            if t.contains('{') {
                // flow:在大括号内找 key:
                let inner = t.split('{').nth(1)?;
                for part in inner.split(',') {
                    let part = part.trim();
                    if let Some(v) = part.strip_prefix(key) {
                        let v = v.trim_start();
                        if let Some(v) = v.strip_prefix(':') {
                            let v = v.trim().trim_end_matches('}').trim().trim_matches('"');
                            if !v.is_empty() {
                                return Some(v.to_string());
                            }
                        }
                    }
                }
            } else {
                // 块风格:后续缩进行里找
                let mut in_script = false;
                for l2 in raw.lines() {
                    let t2 = l2.trim();
                    if l2.starts_with("script:") {
                        in_script = true;
                        continue;
                    }
                    if in_script {
                        if !l2.starts_with(' ') && !l2.starts_with('\t') {
                            break; // 顶层键,script 段结束
                        }
                        if let Some(v) = t2.strip_prefix(key) {
                            let v = v.trim_start();
                            if let Some(v) = v.strip_prefix(':') {
                                let v = v.trim().trim_matches('"');
                                if !v.is_empty() {
                                    return Some(v.to_string());
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    None
}

/// section 段里的整数键（flow 段大括号内/块风格缩进行都认）。
fn section_int(raw: &str, section: &str, key: &str) -> Option<i64> {
    section_value(raw, section, key)?.parse::<i64>().ok()
}

/// section 段（throttle/rampup/run）里的键：flow 风格段优先,块风格退化。
fn section_value(raw: &str, section: &str, key: &str) -> Option<String> {
    let mut lines = raw.lines().peekable();
    while let Some(line) = lines.next() {
        let t = line.trim();
        if t.starts_with(section) && t.ends_with(':') || t.starts_with(&format!("{section}:")) {
            if t.contains('{') {
                let inner = t.split('{').nth(1)?;
                for part in inner.split(',') {
                    let part = part.trim();
                    if let Some(v) = part.strip_prefix(key) {
                        let v = v.trim_start();
                        if let Some(v) = v.strip_prefix(':') {
                            let v = v.trim().trim_end_matches('}').trim().trim_matches('"');
                            if !v.is_empty() {
                                return Some(v.to_string());
                            }
                        }
                    }
                }
            } else {
                // 块风格:扫后续缩进行
                for l2 in lines.by_ref() {
                    let t2 = l2.trim();
                    if !l2.starts_with(' ') && !l2.starts_with('\t') {
                        break;
                    }
                    if let Some(v) = t2.strip_prefix(key) {
                        let v = v.trim_start();
                        if let Some(v) = v.strip_prefix(':') {
                            let v = v.trim().trim_end_matches('}').trim().trim_matches('"');
                            if !v.is_empty() {
                                return Some(v.to_string());
                            }
                        }
                    }
                }
            }
        }
    }
    None
}

/// 计划预览(LR Schedule 视图的最小诚实版):用户放行节奏 + 结束条件。
    /// 全部由表单字段推导,不发明引擎没有的行为。
    pub fn schedule_preview(f: &ScenarioForm) -> String {
        let mut s = String::new();
        match f.rampup_mode.as_str() {
            "all" => s.push_str(&format!("0s ── 全部 {} 用户同时进入\n", f.users)),
            "rampup" => {
                let interval = f.rampup_sec.max(1) as f64 / f.users.max(1) as f64;
                s.push_str(&format!(
                    "0s..{}s ── 每隔 {:.2}s 放 1 人(共 {} 人)\n",
                    f.rampup_sec, interval, f.users
                ));
            }
            "step" => {
                let batches = (f.users + f.add_users.max(1) - 1) / f.add_users.max(1);
                s.push_str(&format!(
                    "0s..{}s ── 每隔 {}s 放 {} 人(共 {} 批 {} 人)\n",
                    (batches - 1) * f.every_sec.max(1),
                    f.every_sec,
                    f.add_users,
                    batches,
                    f.users
                ));
            }
            _ => { }
        }
        match f.run_mode.as_str() {
            "iterations" => s.push_str(&format!(
                "结束: 完成 {} 次迭代(时刻取决于实际 TPS)\n",
                f.run_value
            )),
            _ => s.push_str(&format!("结束: {}s 后\n", f.run_value)),
        }
        s
    }

#[cfg(test)]
mod tests {
    use super::*;

    const FLOW: &str = "name: 冒烟验收\nscript: {type: go, path: demo.jar, name: X}\npool: {users: 5, workers: {compose: 2, send: 2}}\nthrottle: {mode: fixed, tps: 50}\nrampup: {mode: all}\nrun: {mode: duration, durationSec: 6}\n";

    #[test]
    fn parses_flow_style() {
        let f = parse(FLOW);
        assert_eq!(f.name, "冒烟验收");
        assert_eq!(f.script_type, "go");
        assert_eq!(f.script_path, "demo.jar");
        assert_eq!(f.users, 5);
        assert_eq!(f.compose, 2);
        assert_eq!(f.send, 2);
        assert_eq!(f.throttle_mode, "fixed");
        assert_eq!(f.tps, 50);
        assert_eq!(f.rampup_mode, "all");
        assert_eq!(f.run_mode, "duration");
        assert_eq!(f.run_value, 6);
    }

    #[test]
    fn to_yaml_round_trip() {
        let f = parse(FLOW);
        let yaml = to_yaml(&f);
        let f2 = parse(&yaml);
        assert_eq!(f.name, f2.name);
        assert_eq!(f.script_path, f2.script_path);
        assert_eq!(f.users, f2.users);
        assert_eq!(f.throttle_mode, f2.throttle_mode);
        assert_eq!(f.tps, f2.tps);
        assert_eq!(f.run_value, f2.run_value);
    }

    #[test]
    fn parses_block_style_sections() {
        let raw = "name: 块风格\nscript:\n  type: lua\n  path: s.lua\nthrottle:\n  mode: fixed\n  tps: 30\nrun:\n  mode: iterations\n  iterations: 40\n";
        let f = parse(raw);
        assert_eq!(f.script_type, "lua");
        assert_eq!(f.script_path, "s.lua");
        assert_eq!(f.throttle_mode, "fixed");
        assert_eq!(f.tps, 30);
        assert_eq!(f.run_mode, "iterations");
        assert_eq!(f.run_value, 40);
    }

    #[test]
    fn extra_sections_preserved() {
        // 表单不覆盖的段(params/sinks/sla)保存时必须原样保留——
        // 静默丢弃等于数据丢失
        let raw = "name: x\nscript: {type: lua, path: s.lua}\npool: {users: 4}\nthrottle: {mode: closed}\nrampup: {mode: all}\nrun: {mode: iterations, iterations: 40}\nparams:\n  - {name: baseUrl, source: local}\nsinks:\n  - term\nsla:\n  - {name: 错误率, metric: errorRate}\n";
        let extra = extra_sections(raw);
        assert!(extra.contains("params:"), "{extra}");
        assert!(extra.contains("sinks:"), "{extra}");
        assert!(extra.contains("sla:"), "{extra}");
        assert!(!extra.contains("name: x"), "表单覆盖的段不该出现在 extra 里");
        // 合成:表单生成 + extra → 再解析,基础字段与 extra 都在
        let f = parse(raw);
        let merged = to_yaml(&f) + "\n" + &extra;
        let f2 = parse(&merged);
        assert_eq!(f2.users, 4);
        assert!(merged.contains("params:"));
        assert!(merged.contains("sla:"));
    }

    #[test]
    fn rampup_params_round_trip() {
        // mode: rampup/step 的启动参数经表单保存不得丢失(与 script_type
        // 同类回归——丢了就是静默改语义)
        let raw = "name: x\nscript: {type: lua, path: s.lua}\nrampup: {mode: rampup, rampupSec: 30}\nrun: {mode: duration, durationSec: 6}\n";
        let f = parse(raw);
        assert_eq!(f.rampup_mode, "rampup");
        assert_eq!(f.rampup_sec, 30);
        let yaml = to_yaml(&f);
        assert!(yaml.contains("rampupSec: 30"), "{yaml}");
        let raw2 = "rampup: {mode: step, everySec: 10, addUsers: 5}\n";
        let f2 = parse(raw2);
        assert_eq!(f2.every_sec, 10);
        assert_eq!(f2.add_users, 5);
        let yaml2 = to_yaml(&f2);
        assert!(yaml2.contains("everySec: 10") && yaml2.contains("addUsers: 5"), "{yaml2}");
    }

        #[test]
    fn iterations_beats_durationsec_when_mode_is_iterations() {
        // run 段同时出现两个数值键时,以 run.mode 决定取哪个
        let raw = "run: {mode: iterations, durationSec: 30, iterations: 40}\n";
        let f = parse(raw);
        assert_eq!(f.run_mode, "iterations");
        assert_eq!(f.run_value, 40);
    }
}
