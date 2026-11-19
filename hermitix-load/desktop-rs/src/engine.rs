//! 引擎服务端 HTTP 客户端（对齐 C 期 `com.bb_docs.hermitix.load.serve` 的 API 面）。
//!
//! 这里只放"桌面三页真正要用的"接口，逐个对应 serve 的路由；
//! 报文形状与 Java 侧的 JSON 逐字一致（字段名是两边的契约）。
use serde_json::Value;

/// 引擎客户端：base 形如 `http://127.0.0.1:<port>`。
///
/// Clone 是刻意的：reqwest 的 Client 内部就是 Arc（克隆廉价），
/// 而 GTK 每个回调闭包都要拿一份自己的引用——不实现 Clone 的话
/// 每个回调要么共享 Rc 要么重建设置，都更糟。
#[derive(Clone)]
pub struct EngineClient {
    pub base: String,
    /// C/S:本机发现=false(直接用本地路径),远程连接=true(运行前同步上传)
    pub remote: bool,
    /// 鉴权令牌(远程连接必填;空=不发送)
    pub token: String,
    /// 引擎工作目录(发现文件带 dir;远程为 None——本机免上传的判据)。
    /// 预留:远程模式的本地工作区镜像用它判断同机优化。
    #[allow(dead_code)]
    pub engine_dir: Option<String>,
    inner: reqwest::blocking::Client,
}

impl EngineClient {
    /// 从发现文件构造(本机)。找不到/解析不了返回 None。
    pub fn discover() -> Option<EngineClient> {
        let (port, _pid, dir) = discover_port_pid()?;
        Some(EngineClient {
            base: format!("http://127.0.0.1:{port}"),
            remote: false,
            token: String::new(),
            engine_dir: dir,
            inner: reqwest::blocking::Client::builder()
                .timeout(std::time::Duration::from_secs(10))
                .build()
                .ok()?,
        })
    }

    /// 显式连接(远程 C/S):地址 + 令牌。
    pub fn connect(addr: &str, token: &str) -> Option<EngineClient> {
        let addr = addr.trim().trim_end_matches('/').to_string();
        if addr.is_empty() || !addr.starts_with("http") {
            return None;
        }
        Some(EngineClient {
            base: addr,
            remote: true,
            token: token.trim().to_string(),
            engine_dir: None,
            inner: reqwest::blocking::Client::builder()
                .timeout(std::time::Duration::from_secs(10))
                .build()
                .ok()?,
        })
    }

    /**
     * 运行前同步(远程模式):把场景 + 脚本 + .dat 从本地工作区
     * 推到引擎(复用 /api/script/save,引擎侧先快照——版本管理生效)。
     * **本机免上传**:discover 出来的客户端 remote=false,直接返回。
     * 返回上传的相对路径列表(诊断用)。
     */
    /// 预留:本地工作区 → 远程引擎的导入通道(桌面当前编辑全走 API,
    /// 保存即远端落盘,无需此步;本地已有 .dat/场景要导入时启用)。
    #[allow(dead_code)]
    pub fn sync_scenario(&self, rel: &str, ws_root: &std::path::Path)
        -> Result<Vec<String>, String> {
        if !self.remote {
            return Ok(vec![]); // 本机:路径共享,免上传
        }
        let mut uploaded = Vec::new();
        let yaml_path = ws_root.join(rel);
        let yaml = std::fs::read_to_string(&yaml_path)
            .map_err(|e| format!("读本地场景失败: {e}"))?;
        // 1) 场景本身
        self.put_file(rel, &yaml)?;
        uploaded.push(rel.to_string());
        // 2) 脚本(从场景原文抓 script.path)
        for line in yaml.lines() {
            let t = line.trim();
            if t.starts_with("script:") && t.contains("path:") {
                if let Some(sp) = t.split("path:").nth(1) {
                    let sp = sp.trim().trim_end_matches('}').trim().trim_matches('"');
                    if !sp.is_empty() {
                        let p = ws_root.join(sp.trim_start_matches("./"));
                        if let Ok(script) = std::fs::read_to_string(&p) {
                            self.put_file(sp, &script)?;
                            uploaded.push(sp.to_string());
                        }
                    }
                }
            }
        }
        // 3) .dat 数据文件(本地通道)
        for line in yaml.lines() {
            let t = line.trim();
            if t.contains("file:") && t.contains(".dat") {
                if let Some(v) = t.split("file:").nth(1) {
                    let v = v.trim().trim_end_matches(',').trim_end_matches('}')
                        .trim().trim_matches('"');
                    if !v.is_empty() {
                        let p = ws_root.join(v.trim_start_matches("./"));
                        if let Ok(data) = std::fs::read_to_string(&p) {
                            self.put_file(v, &data)?;
                            uploaded.push(v.to_string());
                        }
                    }
                }
            }
        }
        Ok(uploaded)
    }

    /// 推单个文本文件到引擎(script/save;引擎侧先快照)。
    #[allow(dead_code)]
    fn put_file(&self, rel: &str, content: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": rel, "raw": content });
        self.post("/api/script/save", &body.to_string())?;
        Ok(())
    }

    /// GET 一个接口，返回解析后的 JSON。非 2xx 抛出带 error 字段的错误。
    pub fn get(&self, path: &str) -> Result<Value, String> {
        let mut req = self
            .inner
            .get(format!("{}{}", self.base, path));
        if !self.token.is_empty() {
            req = req.header("Authorization", format!("Bearer {}", self.token));
        }
        let resp = req
            .send()
            .map_err(|e| format!("连接引擎失败: {e}"))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| e.to_string())?;
        finish(status, text)
    }

    /// POST 一个接口（body 是 JSON 文本）。
    pub fn post(&self, path: &str, body: &str) -> Result<Value, String> {
        let mut req = self
            .inner
            .post(format!("{}{}", self.base, path))
            .header("Content-Type", "application/json")
            .body(body.to_string());
        if !self.token.is_empty() {
            req = req.header("Authorization", format!("Bearer {}", self.token));
        }
        let resp = req
            .send()
            .map_err(|e| format!("连接引擎失败: {e}"))?;
        let status = resp.status().as_u16();
        let text = resp.text().map_err(|e| e.to_string())?;
        finish(status, text)
    }

    /// 场景列表。返回 (相对路径, 标题) 列表。
    pub fn scenarios(&self) -> Result<Vec<(String, String)>, String> {
        let v = self.get("/api/scenarios")?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("scenarios").and_then(|x| x.as_array()) {
            for it in arr {
                let file = it.get("file").and_then(|x| x.as_str()).unwrap_or("").to_string();
                let title = it.get("title").and_then(|x| x.as_str()).unwrap_or("").to_string();
                out.push((file, title));
            }
        }
        Ok(out)
    }

    /// 场景原文（编辑器要原文，不要重新序列化）。
    pub fn scenario_raw(&self, file: &str) -> Result<String, String> {
        let v = self.get(&format!(
            "/api/scenario/raw?file={}",
            urlencode(file)
        ))?;
        Ok(v.get("raw")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 场景保存。
    pub fn scenario_save(&self, file: &str, raw: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": file, "raw": raw });
        self.post("/api/scenario/save", &body.to_string())?;
        Ok(())
    }

    /// 删除场景(破坏性——UI 侧必须先确认)。
    pub fn scenario_delete(&self, file: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": file });
        self.post("/api/scenario/delete", &body.to_string())?;
        Ok(())
    }

    /// 新建场景（连带同名脚本）。
    pub fn scenario_create(&self, name: &str) -> Result<String, String> {
        let body = serde_json::json!({ "file": name });
        let v = self.post("/api/scenario/create", &body.to_string())?;
        Ok(v.get("file")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 脚本内容。(结果页/脚本编辑窗将用)
    #[allow(dead_code)]
    pub fn script_get(&self, file: &str) -> Result<String, String> {
        let v = self.get(&format!("/api/script/get?file={}", urlencode(file)))?;
        Ok(v.get("raw")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 脚本保存。(脚本编辑窗将用)
    #[allow(dead_code)]
    pub fn script_save(&self, file: &str, raw: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": file, "raw": raw });
        self.post("/api/script/save", &body.to_string())?;
        Ok(())
    }

    /// 编译当前脚本(VuGen"先编译后跑":jar/groovy/lua 各自语义)。
    pub fn script_compile(&self, file: &str) -> Result<(bool, String), String> {
        let body = serde_json::json!({ "file": file });
        let v = self.post("/api/script/compile", &body.to_string())?;
        let ok = v.get("ok").and_then(|x| x.as_bool()).unwrap_or(false);
        let msg = v.get("message").and_then(|x| x.as_str()).unwrap_or("").to_string();
        Ok((ok, msg))
    }

    /// 场景打包成 zip(包根 yaml+脚本+数据;产物在引擎 out/)。
    pub fn script_package(&self, file: &str) -> Result<String, String> {
        let body = serde_json::json!({ "file": file });
        let v = self.post("/api/script/package", &body.to_string())?;
        Ok(v.get("artifact")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 版本列表(新→旧;每次保存前引擎自动快照)。
    pub fn script_versions(&self, file: &str) -> Result<Vec<String>, String> {
        let v = self.get(&format!("/api/script/versions?file={}", urlencode(file)))?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("versions").and_then(|x| x.as_array()) {
            for it in arr {
                if let Some(s) = it.as_str() {
                    out.push(s.to_string());
                }
            }
        }
        Ok(out)
    }

    /// 恢复版本(引擎侧恢复前先快照当前——恢复本身可撤销)。
    pub fn script_restore(&self, file: &str, version: &str) -> Result<String, String> {
        let body = serde_json::json!({ "file": file, "version": version });
        let v = self.post("/api/script/restore", &body.to_string())?;
        Ok(v.get("raw")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 项目列表(多项目定位):name + 是否当前 + 场景数。
    pub fn projects(&self) -> Result<Vec<(String, bool, i64)>, String> {
        let v = self.get("/api/project/list")?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("projects").and_then(|x| x.as_array()) {
            for it in arr {
                out.push((
                    it.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                    it.get("current").and_then(|x| x.as_bool()).unwrap_or(false),
                    it.get("scenarios").and_then(|x| x.as_i64()).unwrap_or(0),
                ));
            }
        }
        Ok(out)
    }

    /// 跨项目总览(所有项目的运行历史 + 按场景聚合)。
    pub fn project_overview(&self) -> Result<(Vec<HistoryRow>, Vec<(String, i64, f64)>), String> {
        let v = self.get("/api/project/overview")?;
        let mut runs = Vec::new();
        if let Some(arr) = v.get("runs").and_then(|x| x.as_array()) {
            for it in arr {
                runs.push(HistoryRow {
                    scenario: it.get("scenario").and_then(|x| x.as_str())
                        .unwrap_or("").to_string(),
                    artifact: it.get("artifact").and_then(|x| x.as_str())
                        .unwrap_or("").to_string(),
                    iterations: it.get("iterations").and_then(|x| x.as_i64()).unwrap_or(0),
                    tps: it.get("tps").and_then(|x| x.as_f64()).unwrap_or(0.0),
                    elapsed_sec: it.get("elapsedSec").and_then(|x| x.as_f64()).unwrap_or(0.0),
                    at_ms: it.get("at").and_then(|x| x.as_i64()).unwrap_or(0),
                });
            }
        }
        let mut scen = Vec::new();
        if let Some(arr) = v.get("scenarios").and_then(|x| x.as_array()) {
            for it in arr {
                scen.push((
                    it.get("scenario").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                    it.get("runs").and_then(|x| x.as_i64()).unwrap_or(0),
                    it.get("lastTps").and_then(|x| x.as_f64()).unwrap_or(0.0),
                ));
            }
        }
        Ok((runs, scen))
    }

    /// 项目对比:a/b 两项目的场景清单与参数段差异。
    pub fn project_diff(&self, a: &str, b: &str) -> Result<String, String> {
        let body = serde_json::json!({ "a": a, "b": b });
        let v = self.post("/api/project/diff", &body.to_string())?;
        // 直接把结构化结果格式化成人读文本(桌面弹窗展示)
        let mut out = String::new();
        if let Some(arr) = v.get("onlyInA").and_then(|x| x.as_array()) {
            if !arr.is_empty() {
                out.push_str(&format!(
                    "仅在 {} 存在:\n", a
                ));
                for it in arr {
                    if let Some(s) = it.as_str() {
                        out.push_str(&format!("  {s}\n"));
                    }
                }
            }
        }
        if let Some(arr) = v.get("onlyInB").and_then(|x| x.as_array()) {
            if !arr.is_empty() {
                out.push_str(&format!("仅在 {} 存在:\n", b));
                for it in arr {
                    if let Some(s) = it.as_str() {
                        out.push_str(&format!("  {s}\n"));
                    }
                }
            }
        }
        if let Some(arr) = v.get("diffs").and_then(|x| x.as_array()) {
            for it in arr {
                let name = it.get("name").and_then(|x| x.as_str()).unwrap_or("");
                out.push_str(&format!("\n{name}:\n"));
                if let Some(segs) = it.get("sections").and_then(|x| x.as_object()) {
                    for (sec, d) in segs {
                        let va = d.get("a").and_then(|x| x.as_str()).unwrap_or("");
                        let vb = d.get("b").and_then(|x| x.as_str()).unwrap_or("");
                        out.push_str(&format!("  [{sec}]\n    {a}: {va}\n    {b}: {vb}\n"));
                    }
                }
            }
        }
        if out.trim().is_empty() {
            out.push_str("两个项目没有差异");
        }
        Ok(out)
    }

    /// 参数模板:读取当前项目的模板(键值对)。
    pub fn template(&self) -> Result<Vec<(String, String)>, String> {
        let v = self.get("/api/project/template")?;
        let mut out = Vec::new();
        if let Some(obj) = v.as_object() {
            for (k, val) in obj {
                let s = match val {
                    serde_json::Value::String(x) => x.clone(),
                    other => other.to_string(),
                };
                out.push((k.clone(), s));
            }
        }
        Ok(out)
    }

    /// 参数模板:从当前项目抽取(存为 .template.json)。
    pub fn template_extract(&self) -> Result<Vec<(String, String)>, String> {
        let v = self.post("/api/project/template/extract", "{}")?;
        let mut out = Vec::new();
        if let Some(obj) = v.as_object() {
            for (k, val) in obj {
                let s = match val {
                    serde_json::Value::String(x) => x.clone(),
                    other => other.to_string(),
                };
                out.push((k.clone(), s));
            }
        }
        Ok(out)
    }

    /// 参数模板:套用到当前项目的所有场景(from 指定源项目)。
    pub fn template_apply(&self, from: &str) -> Result<i64, String> {
        let body = serde_json::json!({ "from": from });
        let v = self.post("/api/project/template/apply", &body.to_string())?;
        Ok(v.get("applied").and_then(|x| x.as_i64()).unwrap_or(0))
    }

    /// 项目重命名。
    pub fn project_rename(&self, from: &str, to: &str) -> Result<(), String> {
        let body = serde_json::json!({ "from": from, "to": to });
        self.post("/api/project/rename", &body.to_string())?;
        Ok(())
    }

    /// 项目删除(默认保留产物,便于回看历史)。
    pub fn project_delete(&self, name: &str) -> Result<(), String> {
        let body = serde_json::json!({ "name": name });
        self.post("/api/project/delete", &body.to_string())?;
        Ok(())
    }

    /// 跨项目复制场景(含脚本与 .dat)。
    pub fn project_copy(&self, from: &str, name: &str) -> Result<Vec<String>, String> {
        let body = serde_json::json!({ "from": from, "name": name });
        let v = self.post("/api/project/copy", &body.to_string())?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("copied").and_then(|x| x.as_array()) {
            for it in arr {
                if let Some(s) = it.as_str() {
                    out.push(s.to_string());
                }
            }
        }
        Ok(out)
    }

    /// 切换项目(场景/脚本/产物随之隔离)。
    pub fn project_select(&self, name: &str) -> Result<(), String> {
        let body = serde_json::json!({ "name": name });
        self.post("/api/project/select", &body.to_string())?;
        Ok(())
    }

    /// 脚本库列表(项目内 scripts/ 目录)。
    pub fn script_library(&self) -> Result<Vec<(String, String)>, String> {
        let v = self.get("/api/script/list")?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("scripts").and_then(|x| x.as_array()) {
            for it in arr {
                out.push((
                    it.get("file").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                    it.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                ));
            }
        }
        Ok(out)
    }

    /// 脚本库:新建脚本(name 带后缀 .lua/.groovy/.java,缺省按 .lua)。
    pub fn script_new(&self, name: &str) -> Result<(), String> {
        let body = serde_json::json!({ "name": name });
        self.post("/api/script/new", &body.to_string())?;
        Ok(())
    }

    /// 脚本库:删除脚本。
    pub fn script_delete(&self, file: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": file });
        self.post("/api/script/delete", &body.to_string())?;
        Ok(())
    }

    /// 历史运行的详情(回看某次迭代的完整报告)。
    pub fn history_detail(&self, artifact: &str) -> Result<String, String> {
        let body = serde_json::json!({ "path": artifact });
        let v = self.post("/api/run/history/detail", &body.to_string())?;
        Ok(v.get("summary")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .to_string())
    }

    /// 指定历史轮次的报告(用户双击设为基线后用)。
    pub fn report_at(&self, artifact: &str) -> Result<Option<Value>, String> {
        let raw = self.history_detail(artifact)?;
        match serde_json::from_str::<Value>(&raw) {
            Ok(v) => Ok(Some(v)),
            Err(_) => Ok(None),
        }
    }

    /// 上一次运行的报告(与本次对比的基准)。
    /// 历史接口新→旧,取第一条(跳过与本次同一产物的项)。
    pub fn previous_report(&self, current_artifact: Option<&str>) -> Result<Option<Value>, String> {
        let rows = self.run_history()?;
        for r in &rows {
            if let Some(cur) = current_artifact {
                if r.artifact == cur {
                    continue;
                }
            }
            let raw = self.history_detail(&r.artifact)?;
            if let Ok(v) = serde_json::from_str::<Value>(&raw) {
                return Ok(Some(v));
            }
        }
        Ok(None)
    }

    /// 运行历史(多次迭代对比的数据源):新→旧。
    pub fn run_history(&self) -> Result<Vec<HistoryRow>, String> {
        self.history_scoped(false)
    }

    /// 运行历史(all=true 时跨全部项目——切了项目也能看别的项目的迭代)。
    pub fn history_scoped(&self, all: bool) -> Result<Vec<HistoryRow>, String> {
        let path = if all { "/api/project/overview" } else { "/api/run/history" };
        let v = self.get(path)?;
        let mut out = Vec::new();
        if let Some(arr) = v.get("runs").and_then(|x| x.as_array()) {
            for it in arr {
                out.push(HistoryRow {
                    scenario: it.get("scenario").and_then(|x| x.as_str())
                        .unwrap_or("").to_string(),
                    artifact: it.get("artifact").and_then(|x| x.as_str())
                        .unwrap_or("").to_string(),
                    iterations: it.get("iterations").and_then(|x| x.as_i64()).unwrap_or(0),
                    tps: it.get("tps").and_then(|x| x.as_f64()).unwrap_or(0.0),
                    elapsed_sec: it.get("elapsedSec").and_then(|x| x.as_f64()).unwrap_or(0.0),
                    at_ms: it.get("at").and_then(|x| x.as_i64()).unwrap_or(0),
                });
            }
        }
        Ok(out)
    }

    /// 运行快照(运行页的实时事务表数据源——SSE 帧不带 tx 明细)。
    pub fn run_snapshot(&self) -> Result<Value, String> {
        self.get("/api/run/snapshot")
    }

    /// 最后一轮的终局摘要(结果页数据源)。None = 还没跑过。
    pub fn run_report(&self) -> Result<Option<Value>, String> {
        let v = self.get("/api/run/report")?;
        // serve 包了一层 {"report": "<json 字符串>"}——内层才是摘要
        match v.get("report") {
            Some(inner) if !inner.is_null() => {
                // 内层可能是字符串(要再解一次)或已展开的对象
                if let Some(s) = inner.as_str() {
                    Ok(Some(serde_json::from_str(s).map_err(|e| e.to_string())?))
                } else {
                    Ok(Some(inner.clone()))
                }
            }
            _ => Ok(None),
        }
    }

    /// 启动一轮压测。
    pub fn run_start(&self, file: &str) -> Result<(), String> {
        let body = serde_json::json!({ "file": file });
        self.post("/api/run/start", &body.to_string())?;
        Ok(())
    }

    /// 停止当前压测。
    pub fn run_stop(&self) -> Result<(), String> {
        self.post("/api/run/stop", "{}")?;
        Ok(())
    }
}

/// Controller 客户端(分布式汇聚报表)。
///
/// 地址取环境变量 HERMITIX_CONTROLLER(与代理的 HERMITIX_ENGINE
/// 同命名风格;约定端口 8080 时部署脚本写一个环境变量即可)。
/// **尽力而为**:没设/连不上都返回 None——桌面单机使用完全不受影响。
pub fn controller_report() -> Option<Result<String, String>> {
    let base = std::env::var("HERMITIX_CONTROLLER").ok()?;
    let base = base.trim_end_matches('/').to_string();
    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(5))
        .build()
        .ok()?;
    // 场景 id 未知——取 Controller 的第一个有数据场景
    let resp = client.get(format!("{base}/api/controller/metrics")).send().ok()?;
    if !resp.status().is_success() {
        return Some(Err(format!("Controller 返回 {}", resp.status())));
    }
    let v: Value = resp.json().ok()?;
    let sid = v.as_object()?.keys().next()?.clone();
    let resp = client
        .get(format!("{base}/api/controller/report?{sid}"))
        .send()
        .ok()?;
    let v: Value = resp.json().ok()?;
    let inner = v.get("report")?.as_str()?.to_string();
    Some(Ok(inner))
}

/// 一条运行历史(多次迭代对比的行)。
#[derive(Debug, Clone)]
pub struct HistoryRow {
    pub scenario: String,
    pub artifact: String,
    pub iterations: i64,
    pub tps: f64,
    pub elapsed_sec: f64,
    pub at_ms: i64,
}

/// 执行机(Controller 视角的代理)列表行。
pub struct AgentRow {
    pub id: String,
    pub cpus: i64,
    pub in_flight: i64,
    pub last_seen_ms: i64,
}

/// 拉执行机列表。Controller 地址运行时可设(执行机页的输入框);
/// 未设返回 Err 提示。
pub fn controller_agents(base: &str) -> Result<Vec<AgentRow>, String> {
    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(5))
        .build()
        .map_err(|e| e.to_string())?;
    let resp = client
        .get(format!("{}/api/controller/agents", base.trim_end_matches('/')))
        .send()
        .map_err(|e| format!("连接 Controller 失败: {e}"))?;
    let status = resp.status().as_u16();
    let text = resp.text().map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&text)
        .map_err(|e| format!("响应不是合法 JSON({status}): {e}"))?;
    if status >= 400 {
        let msg = v.get("error").and_then(|x| x.as_str()).unwrap_or("未知错误");
        return Err(format!("Controller 返回 {status}: {msg}"));
    }
    let mut out = Vec::new();
    if let Some(arr) = v.get("agents").and_then(|x| x.as_array()) {
        for it in arr {
            out.push(AgentRow {
                id: it.get("id").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                cpus: it.get("cpus").and_then(|x| x.as_i64()).unwrap_or(0),
                in_flight: it.get("inFlight").and_then(|x| x.as_i64()).unwrap_or(0),
                last_seen_ms: it.get("lastSeenMs").and_then(|x| x.as_i64()).unwrap_or(0),
            });
        }
    }
    Ok(out)
}

/// 分发场景到执行机(Controller 按算力分片)。
pub fn controller_start(
    base: &str,
    scenario: &str,
    users: i64,
) -> Result<String, String> {
    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(10))
        .build()
        .map_err(|e| e.to_string())?;
    let body = serde_json::json!({ "scenario": scenario, "users": users,
                                   "tps": 0, "durationSec": 0 });
    let resp = client
        .post(format!("{}/api/controller/start", base.trim_end_matches('/')))
        .header("Content-Type", "application/json")
        .body(body.to_string())
        .send()
        .map_err(|e| format!("连接 Controller 失败: {e}"))?;
    let status = resp.status().as_u16();
    let text = resp.text().map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&text)
        .map_err(|e| format!("响应不是合法 JSON: {e}"))?;
    if status >= 400 {
        let msg = v.get("error").and_then(|x| x.as_str()).unwrap_or("未知错误");
        return Err(format!("Controller 拒绝({status}): {msg}"));
    }
    Ok(text)
}

/// 拉取分布式汇聚报表文本(第一个有数据的场景)。
pub fn controller_report_at(base: &str) -> Result<String, String> {
    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(5))
        .build()
        .map_err(|e| e.to_string())?;
    let b = base.trim_end_matches('/');
    let m: Value = serde_json::from_str(
        &client
            .get(format!("{b}/api/controller/metrics"))
            .send()
            .map_err(|e| e.to_string())?
            .text()
            .map_err(|e| e.to_string())?,
    )
    .map_err(|e| e.to_string())?;
    let sid = m
        .as_object()
        .and_then(|o| o.keys().next().cloned())
        .ok_or("Controller 还没有汇聚数据")?;
    let r: Value = serde_json::from_str(
        &client
            .get(format!("{b}/api/controller/report?{sid}"))
            .send()
            .map_err(|e| e.to_string())?
            .text()
            .map_err(|e| e.to_string())?,
    )
    .map_err(|e| e.to_string())?;
    Ok(r.get("report")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .to_string())
}

/// 非 2xx 时把 {"error":...} 的内容变成 Err；2xx 原样解析。
fn finish(status: u16, text: String) -> Result<Value, String> {
    let v: Value = serde_json::from_str(&text)
        .map_err(|e| format!("响应不是合法 JSON({status}): {e} — {text}"))?;
    if status >= 400 {
        let msg = v
            .get("error")
            .and_then(|x| x.as_str())
            .unwrap_or("未知错误")
            .to_string();
        return Err(format!("引擎返回 {status}: {msg}"));
    }
    Ok(v)
}

/// 查询串转义(场景文件名可能含中文/空格)。
fn urlencode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' | b'/' => {
                out.push(b as char)
            }
            other => out.push_str(&format!("%{other:02X}")),
        }
    }
    out
}

/// 从发现文件读 (port, pid)。查找顺序:当前目录 → ./bin → exe 同级。
///
/// <b>陈旧检测</b>：引擎被强杀时(kill -9) shutdown hook 不会执行,
/// 发现文件会留下来——桌面照着连就是一个死端口,"连不上"且无线索。
/// 所以读到的 pid 必须先确认<b>进程还活着</b>:pid 不在了 = 陈旧文件,
/// 当作没发现(实测:引擎被强杀后残留 engine.json,桌面第一次连就撞上)。
fn discover_port_pid() -> Option<(u16, u32, Option<String>)> {
    let mut bases = vec![std::path::PathBuf::from("."), std::path::PathBuf::from("./bin")];
    if let Ok(exe) = std::env::current_exe() {
        if let Some(parent) = exe.parent() {
            bases.push(parent.to_path_buf());
        }
    }
    for base in bases {
        let p = base.join("engine.json");
        if let Ok(txt) = std::fs::read_to_string(&p) {
            if let Ok(v) = serde_json::from_str::<Value>(&txt) {
                if let (Some(port), Some(pid)) = (
                    v.get("port").and_then(|x| x.as_u64()),
                    v.get("pid").and_then(|x| x.as_u64()),
                ) {
                    let (port, pid) = (port as u16, pid as u32);
                    if !pid_alive(pid) {
                        // 陈旧发现文件:进程已死。不删它(可能没权限),
                        // 只当没看见——用户重新起引擎会覆盖它。
                        continue;
                    }
                    let dir = v.get("dir")
                        .and_then(|x| x.as_str())
                        .map(|s| s.to_string());
                    return Some((port, pid, dir));
                }
            }
        }
    }
    None
}

/// 进程是否存活(跨平台:Windows 用 tasklist,Unix 用 /proc)。
fn pid_alive(pid: u32) -> bool {
    #[cfg(target_os = "windows")]
    {
        // tasklist 过滤 PID:存在则输出里有该行。启动子进程有开销(~50ms),
        // 但只在桌面启动时跑一次,可接受。
        std::process::Command::new("tasklist")
            .args(["/FI", &format!("PID eq {pid}"), "/NH"])
            .output()
            .map(|o| {
                let s = String::from_utf8_lossy(&o.stdout);
                s.contains(&pid.to_string())
            })
            .unwrap_or(false)
    }
    #[cfg(not(target_os = "windows"))]
    {
        std::path::Path::new(&format!("/proc/{pid}")).exists()
    }
}
