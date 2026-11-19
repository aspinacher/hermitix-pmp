//! 引擎 REST 接口的数据形状。
//!
//! 只声明桌面端**真正读的字段**——引擎的响应还有别的键，没声明的由
//! `serde(deny_unknown_fields)` 之外的方式忽略（默认行为）。这样引擎加了字段
//! 不会打破桌面端，而字段改名会让这里编译不过，两全。

use serde::Deserialize;

/// `GET /api/projects`
#[derive(Debug, Deserialize)]
pub struct ProjectView {
    /// 是否多项目形态（false = 旧工作区，隐式 default）
    pub multi: bool,
    pub projects: Vec<String>,
    pub current: String,
}

/// `GET /api/iterations[?project=]`
#[derive(Debug, Deserialize)]
pub struct IterationView {
    pub project: String,
    pub multi: bool,
    pub iterations: Vec<String>,
    pub current: String,
    /// 当前迭代对应的工作区目录（切换后要重启 serve 才生效——见桌面端注释）
    pub workspace: String,
}

/// `GET /api/health`
#[derive(Debug, Deserialize)]
pub struct Health {
    pub status: String,
    pub workspace: Option<String>,
}

/// `GET /api/scripts`（不带 name 时）
#[derive(Debug, Deserialize)]
pub struct ScriptList {
    pub scripts: Vec<String>,
}

/// 一个字段（`GET /api/scripts?name=` 的 entities.fields[]）
#[derive(Debug, Clone, Deserialize)]
pub struct Field {
    pub name: String,
    #[serde(rename = "type")]
    pub field_type: String,
    /// 当前参数（`/api/params` 读回来的那一份）；列表接口不返回它
    #[serde(default)]
    pub params: Option<String>,
}

/// 一个实体及其字段与输出端
#[derive(Debug, Clone, Deserialize)]
pub struct Entity {
    pub name: String,
    pub rows: i64,
    #[serde(default)]
    pub fields: Vec<Field>,
    #[serde(default)]
    pub outputs: Vec<Output>,
}

/// 输出端（sink/path）
#[derive(Debug, Clone, Deserialize)]
pub struct Output {
    pub name: String,
    pub sink: String,
    pub path: String,
}

/// `GET /api/scripts?name=<脚本>` 的脚本详情
#[derive(Debug, Deserialize)]
pub struct ScriptDetail {
    pub name: String,
    pub entities: Vec<Entity>,
}

/// `GET /api/generators` 的单个生成器（含参数自描述）
#[derive(Debug, Clone, Deserialize)]
pub struct Generator {
    #[serde(rename = "type")]
    pub gen_type: String,
    pub label: String,
    pub description: String,
    #[serde(default)]
    pub params: Vec<ParamSpec>,
}

/// 一个可配参数的自描述（表单由它生成）
#[derive(Debug, Clone, Deserialize)]
pub struct ParamSpec {
    pub key: String,
    pub label: String,
    pub kind: String,
    /// 默认值可能是字符串/数字/null——保留 JSON 原文，展示时再格式化
    pub default: Option<serde_json::Value>,
}

/// `GET /api/params?script=&entity=&field=`
#[derive(Debug, Deserialize)]
pub struct ParamRead {
    #[serde(default)]
    pub params: std::collections::BTreeMap<String, serde_json::Value>,
}

/// `POST /api/preview` 的预览结果（lines 可能是字符串数组）
#[derive(Debug, Deserialize)]
pub struct Preview {
    pub entity: String,
    #[serde(rename = "totalRows")]
    pub total_rows: i64,
    #[serde(default)]
    pub lines: Vec<String>,
    #[serde(default)]
    pub width: i64,
    #[serde(rename = "columnStarts", default)]
    pub column_starts: Vec<i64>,
}

/// `POST /api/runs` 的运行结果
#[derive(Debug, Deserialize)]
pub struct RunResult {
    #[serde(rename = "batchDir", default)]
    pub batch_dir: String,
    #[serde(default)]
    pub files: Vec<String>,
}

/// 引擎返回的错误体：`{"error": "……"}`
#[derive(Debug, Deserialize)]
pub struct ApiError {
    pub error: String,
}
