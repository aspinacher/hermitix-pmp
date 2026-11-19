//! 引擎 HTTP 客户端：桌面端与造数引擎之间的**唯一通道**。
//!
//! C/S 架构的 C 侧（docs/26 §40）：这里只发 HTTP、解析 JSON，不做任何造数逻辑——
//! 那是 Java 引擎（`hx-run serve`）的事。接口清单见 docs/18 §6。

use anyhow::{anyhow, bail, Context, Result};
use serde::de::DeserializeOwned;
use std::time::Duration;

pub const DEFAULT_BASE: &str = "http://127.0.0.1:8080";

/// 引擎客户端。`blocking` 版 reqwest：桌面端的所有请求都发生在按钮回调里，
/// 由 GTK 的主循环驱动；回调里阻塞是可以接受的（engine 全部是本地请求）。
pub struct Engine {
    base: String,
    client: reqwest::blocking::Client,
}

impl Engine {
    pub fn new(base: &str) -> Self {
        Engine {
            base: base.trim_end_matches('/').to_string(),
            client: reqwest::blocking::Client::builder()
                .timeout(Duration::from_secs(120))
                .build()
                .expect("reqwest 客户端构造失败"),
        }
    }

    /// `GET /api/health`：连通性检查，也顺带拿到引擎的工作区路径。
    pub fn health(&self) -> Result<crate::model::Health> {
        self.get("/api/health")
    }

    /// `GET /api/scripts`：工作区脚本清单。
    pub fn scripts(&self) -> Result<crate::model::ScriptList> {
        self.get("/api/scripts")
    }

    /// `GET /api/projects`：项目清单 + 当前 + 是否多项目形态。
    pub fn projects(&self) -> Result<crate::model::ProjectView> {
        self.get("/api/projects")
    }

    /// `POST /api/projects?name=`：创建项目（并切入）。
    pub fn create_project(&self, name: &str) -> Result<()> {
        let resp = self.client.post(self.url(&format!("/api/projects?name={}", urlencode(name))))
            .send().with_context(|| "POST /api/projects 请求失败")?;
        Self::check(resp, "/api/projects")
    }

    /// `POST /api/projects/current?name=`：切换当前项目。
    pub fn switch_project(&self, name: &str) -> Result<()> {
        let resp = self.client.post(self.url(&format!(
                "/api/projects/current?name={}", urlencode(name))))
            .send().with_context(|| "POST /api/projects/current 请求失败")?;
        Self::check(resp, "/api/projects/current")
    }

    /// `GET /api/iterations[?project=]`：迭代清单 + 当前 + 工作区路径。
    pub fn iterations(&self, project: &str) -> Result<crate::model::IterationView> {
        let url = format!("/api/iterations?project={}", urlencode(project));
        self.get(&url)
    }

    /// `POST /api/iterations?project=&name=`：创建迭代（并切入）。
    pub fn create_iteration(&self, project: &str, name: &str) -> Result<()> {
        let url = format!("/api/iterations?project={}&name={}",
            urlencode(project), urlencode(name));
        let resp = self.client.post(self.url(&url)).send()
            .with_context(|| "POST /api/iterations 请求失败")?;
        Self::check(resp, "/api/iterations")
    }

    /// `GET /api/scripts?name=`：脚本详情（实体/字段/输出端）。
    pub fn script_detail(&self, name: &str) -> Result<crate::model::ScriptDetail> {
        let url = format!("/api/scripts?name={}", urlencode(name));
        self.get(&url)
    }

    /// `GET /api/generators`：全部生成器及其参数自描述。
    pub fn generators(&self) -> Result<Vec<crate::model::Generator>> {
        let body: serde_json::Value = self.get("/api/generators")?;
        let mut out = Vec::new();
        if let Some(list) = body.get("generators").and_then(|v| v.as_array()) {
            for g in list {
                out.push(serde_json::from_value(g.clone())
                    .context("解析 generators 项失败")?);
            }
        }
        Ok(out)
    }

    /// `GET /api/params`：读某字段的当前参数。
    pub fn params(&self, script: &str, entity: &str, field: &str)
        -> Result<crate::model::ParamRead>
    {
        let url = format!("/api/params?script={}&entity={}&field={}",
            urlencode(script), urlencode(entity), urlencode(field));
        self.get(&url)
    }

    /// `POST /api/params`：写一个参数键（保存即写回脚本）。
    pub fn set_param(&self, script: &str, entity: &str, field: &str,
                     key: &str, value: &str) -> Result<()> {
        let url = format!("/api/params?script={}&entity={}&field={}&key={}&value={}",
            urlencode(script), urlencode(entity), urlencode(field),
            urlencode(key), urlencode(value));
        let resp = self.client.post(self.url(&url)).send()
            .context("POST /api/params 请求失败")?;
        Self::check(resp, &url)
    }

    /// `POST /api/preview`：干跑前 N 行。
    pub fn preview(&self, script: &str, entity: &str, rows: i64, seed: i64)
        -> Result<crate::model::Preview>
    {
        let url = format!("/api/preview?script={}&entity={}&rows={}&seed={}",
            urlencode(script), urlencode(entity), rows, seed);
        self.post(&url)
    }

    /// `POST /api/runs`：全量运行。
    pub fn run(&self, script: &str, seed: i64) -> Result<crate::model::RunResult> {
        let url = format!("/api/runs?script={}&seed={}", urlencode(script), seed);
        self.post(&url)
    }

    // ---- 底层 ----

    fn url(&self, path: &str) -> String {
        format!("{}{}", self.base, path)
    }

    fn get<T: DeserializeOwned>(&self, path: &str) -> Result<T> {
        let resp = self.client.get(self.url(path)).send()
            .with_context(|| format!("GET {path} 请求失败"))?;
        Self::parse(resp, path)
    }

    fn post<T: DeserializeOwned>(&self, path: &str) -> Result<T> {
        let resp = self.client.post(self.url(path)).send()
            .with_context(|| format!("POST {path} 请求失败"))?;
        Self::parse(resp, path)
    }

    /// 非 2xx 时把引擎的错误体翻成中文消息（`{"error": "……"}`）。
    fn check(resp: reqwest::blocking::Response, _path: &str) -> Result<()> {
        let status = resp.status();
        if status.is_success() {
            Ok(())
        } else {
            let text = resp.text().unwrap_or_default();
            let msg = serde_json::from_str::<crate::model::ApiError>(&text)
                .map(|e| e.error)
                .unwrap_or_else(|_| format!("HTTP {status}（无错误详情）"));
            Err(anyhow!("{msg}"))
        }
    }

    fn parse<T: DeserializeOwned>(resp: reqwest::blocking::Response, path: &str) -> Result<T> {
        let status = resp.status();
        let text = resp.text().with_context(|| format!("读取 {path} 响应体失败"))?;
        if !status.is_success() {
            let msg = serde_json::from_str::<crate::model::ApiError>(&text)
                .map(|e| e.error)
                .unwrap_or_else(|_| format!("HTTP {status}：{}", first_line(&text)));
            bail!("{msg}");
        }
        serde_json::from_str(&text).with_context(|| {
            format!("解析 {path} 响应失败：{}", first_line(&text))
        })
    }
}

fn first_line(s: &str) -> String {
    s.lines().next().unwrap_or("").chars().take(120).collect()
}

/// 查询串编码（引擎按 UTF-8 解码；只需处理保留字符）。
fn urlencode(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~'
                => out.push(b as char),
            other => out.push_str(&format!("%{other:02X}")),
        }
    }
    out
}
