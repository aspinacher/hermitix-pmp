//! 界面多语言(docs/20 §10 追加,2026-11-15 用户要求):
//! 简体中文 / 繁體中文 / English 三语,菜单切换,选择持久化。
//!
//! 设计:**以简体中文原文为键**的查表翻译——代码里已写好的中文
//! 字符串就是键,`tr("新建场景")` 按当前语言返回;没有的条目
//! 原样返回(缺翻译不至于显示键名垃圾)。
//!
//! 术语纪律(不中英混用):技术量词(TPS/P95/URL/HTTP/YAML)三语
//! 通用保留;产品概念统一中文(虚拟用户/控制器/执行机)。

use std::sync::atomic::{AtomicU8, Ordering};

/// 当前语言(0=简体 1=繁体 2=English)。默认简体。
static LANG: AtomicU8 = AtomicU8::new(0);

pub fn set_lang(lang: u8) {
    LANG.store(lang.min(2), Ordering::SeqCst);
}

pub fn lang() -> u8 {
    LANG.load(Ordering::SeqCst)
}

/// 配置文件(工作目录 .hermitix-load-ui.json {"lang":0|1|2})——
/// 语言选择跨启动生效(切换后提示下次启动完全生效)。
/// 回落旧名 .hermitron-ui.json(项目改名兼容：用户已选的语言不丢)。
pub fn load_config() {
    let txt = std::fs::read_to_string(".hermitix-load-ui.json")
        .or_else(|_| std::fs::read_to_string(".hermitron-ui.json"));
    if let Ok(txt) = txt {
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(&txt) {
            if let Some(l) = v.get("lang").and_then(|x| x.as_u64()) {
                set_lang(l as u8);
            }
        }
    }
}

pub fn save_config(lang: u8) {
    let _ = std::fs::write(
        ".hermitix-load-ui.json",
        format!("{{\"lang\":{}}}", lang.min(2)),
    );
}

/// 条目:(简体原文, 繁體, English)。
const TABLE: &[(&str, &str, &str)] = &[
    // 菜单
    ("文件", "檔案", "File"),
    ("连接引擎…", "連接引擎…", "Connect to Engine…"),
    ("切换到本机引擎", "切換到本機引擎", "Switch to Local Engine"),
    ("新建场景", "新建場景", "New Scenario"),
    ("打开工作目录", "開啟工作目錄", "Open Working Directory"),
    ("退出", "結束", "Quit"),
    ("运行", "執行", "Run"),
    ("查看", "檢視", "View"),
    ("语言", "語言", "Language"),
    ("简体中文", "簡體中文", "Simplified Chinese"),
    ("繁體中文", "繁體中文", "Traditional Chinese"),
    ("English", "English", "English"),
    // 界面名与 tab
    ("脚本", "腳本", "Scripts"),
    ("场景", "場景", "Scenario"),
    ("结果", "結果", "Results"),
    ("运行监控", "執行監控", "Run Monitor"),
    ("执行机", "負載機", "Load Generators"),
    ("表单", "表單", "Form"),
    ("高级视图(YAML)", "高階檢視(YAML)", "Advanced (YAML)"),
    // 按钮
    ("刷新列表", "重新整理清單", "Refresh List"),
    ("打开选中", "開啟所選", "Open Selected"),
    ("删除选中", "刪除所選", "Delete Selected"),
    ("保存(表单)", "儲存(表單)", "Save (Form)"),
    ("保存脚本", "儲存腳本", "Save Script"),
    ("保存并启动", "儲存並啟動", "Save && Start"),
    ("编译", "編譯", "Compile"),
    ("打包场景", "打包場景", "Package Scenario"),
    ("恢复上一版", "還原上一版", "Restore Previous"),
    ("初始段", "初始段落", "Init"),
    ("动作段", "動作段落", "Action"),
    ("结束段", "結束段落", "End"),
    ("启动压测", "啟動壓測", "Start Test"),
    ("停止压测", "停止壓測", "Stop Test"),
    ("刷新结果", "重新整理結果", "Refresh Results"),
    ("打开产物目录", "開啟產物目錄", "Open Artifacts Folder"),
    ("应用", "套用", "Apply"),
    ("②复制执行机命令", "②複製負載機命令", "② Copy Generator Command"),
    ("④分发当前场景", "④派送目前場景", "④ Dispatch Scenario"),
    ("⑤查看汇聚报表", "⑤檢視彙總報表", "⑤ View Aggregated Report"),
    // 表格列
    ("文件", "檔案", "File"),
    ("标题", "標題", "Title"),
    ("形态", "形態", "Type"),
    ("脚本组", "腳本組", "Script Groups"),
    ("代理 ID", "代理 ID", "Agent ID"),
    ("CPU 核", "CPU 核心數", "CPUs"),
    ("在途用户", "進行中使用者", "In-Flight Users"),
    ("最后心跳", "最後心跳", "Last Heartbeat"),
    // Vuser 面板
    ("虚拟用户状态", "虛擬使用者狀態", "Virtual User Status"),
    ("总数", "總數", "Total"),
    ("运行中", "執行中", "Running"),
    ("已结束", "已結束", "Finished"),
    ("初始化失败", "初始化失敗", "Init Failed"),
    // 表单
    ("场景名称", "場景名稱", "Scenario Name"),
    ("脚本路径", "腳本路徑", "Script Path"),
    ("用户数", "使用者數", "Users"),
    ("组装线程", "組裝執行緒", "Compose Threads"),
    ("发送线程", "傳送執行緒", "Send Threads"),
    ("流控模式", "節流模式", "Throttle Mode"),
    ("目标 TPS(fixed 生效)", "目標 TPS(fixed 模式生效)", "Target TPS (fixed mode)"),
    ("启动曲线", "啟動曲線", "Ramp-Up"),
    ("启动时长(秒,rampup)", "啟動時長(秒,rampup)", "Ramp-Up Seconds"),
    ("每批秒(step)", "每批秒(step)", "Seconds per Step"),
    ("每批用户(step)", "每批使用者(step)", "Users per Step"),
    ("结束条件", "結束條件", "Stop Condition"),
    ("时长(秒)/迭代数", "時長(秒)/迭代數", "Duration (s) / Iterations"),
    ("Controller 地址", "控制器位址", "Controller Address"),
    ("场景内容", "場景內容", "Scenario Content"),
    ("先在左侧点选一行场景", "先在左側點選一行場景", "Select a row on the left first"),
    ("先打开一个场景", "先開啟一個場景", "Open a scenario first"),
    ("先打开一个场景(脚本路径从场景里读)", "先開啟一個場景(腳本路徑從場景裡讀)", "Open a scenario first (script path comes from it)"),
    ("未连接引擎", "未連接引擎", "Engine not connected"),
    ("已经是 zip 包", "已經是 zip 包", "Already a zip package"),
    ("没有可恢复的版本(保存过才有)", "沒有可還原的版本(儲存過才有)", "No version to restore (save first)"),
    ("远程连接:工作目录在引擎机器上(本机无此目录)", "遠端連接:工作目錄在引擎機器上(本機無此目錄)", "Remote: working directory is on the engine host"),
    ("远程连接:产物在引擎机器的 out/ 目录", "遠端連接:產物在引擎機器的 out/ 目錄", "Remote: artifacts are in engine host out/ folder"),
    ("未发现本机引擎(engine.json 不存在或已陈旧)", "未發現本機引擎(engine.json 不存在或已陳舊)", "Local engine not found (engine.json missing or stale)"),
    ("先在脚本页打开一个场景(启动跑的是它)", "先在腳本頁開啟一個場景(啟動跑的是它)", "Open a scenario on Scripts page first"),
    ("运行已结束——切到\"结果\"页看报告", "執行已結束——切到\"結果\"頁看報告", "Run finished — see Results page"),
];

/// 翻译:按当前语言返回;键(简体原文)在表中没有时原样返回。
pub fn tr(zh: &str) -> String {
    let lang = lang();
    if lang == 0 {
        return zh.to_string();
    }
    for (zh_cn, zh_tw, en) in TABLE {
        if *zh_cn == zh {
            return if lang == 1 { zh_tw.to_string() } else { en.to_string() };
        }
    }
    zh.to_string()
}
