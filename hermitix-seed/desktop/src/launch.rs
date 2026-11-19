//! 引擎代启（docs/33 DKT-02）：桌面端检测不到 `/api/health` 时，由用户点一下
//! 把造数引擎拉起来。
//!
//! 设计约束：
//! - **不偷偷起进程**：引擎是长驻服务，可能跑着别人的任务；代启必须是显式动作。
//! - **命令可预览**：启动前把完整命令显示给用户（`describe()`），
//!   别让一个 GUI 程序在用户背后敲命令行。
//! - **启动后归属说清**：代启的引擎随桌面端退出而停止（子进程生命周期绑定）——
//!   想长期跑请在命令行起（hx-run serve …），桌面端连上去即可。

use std::fs::File;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};

/// 找仓库根（向上找 pom.xml）：hx-run 的 serve 要在仓库根下跑才找得到工具与 JDK。
pub fn repo_root(start: &Path) -> Option<PathBuf> {
    let mut dir = Some(start.to_path_buf());
    for _ in 0..6 {
        let d = dir?;
        if d.join("pom.xml").is_file() {
            return Some(d);
        }
        dir = d.parent().map(|p| p.to_path_buf());
    }
    None
}

/// 代启命令（可预览、可执行）。
///
/// 优先 `hx-run serve`（自动处理 JDK 25 与 UTF-8）；没有 hx-run 时退回
/// `java -jar target/hermitix-seed-*.jar serve`——但要自己设 JAVA_HOME/编码，
/// 所以只在 hx-run 缺失时给，并在命令后附注。
pub fn build_command(root: &Path, data_dir: &Path, port: u16) -> (Vec<String>, String) {
    let hx_run = root.join("tools").join("bin").join("hx-run.exe");
    if hx_run.is_file() {
        let args = vec![
            hx_run.to_string_lossy().to_string(),
            "serve".to_string(),
            "-w".to_string(),
            data_dir.to_string_lossy().to_string(),
            "-p".to_string(),
            port.to_string(),
        ];
        let text = describe(&args);
        return (args, text);
    }
    let jar = root.join("target").join("hermitix-seed-1.0-SNAPSHOT.jar");
    let args = vec![
        "java".to_string(),
        "-Dstdout.encoding=UTF-8".to_string(),
        "-Dstderr.encoding=UTF-8".to_string(),
        "-jar".to_string(),
        jar.to_string_lossy().to_string(),
        "serve".to_string(),
        "-w".to_string(),
        data_dir.to_string_lossy().to_string(),
        "-p".to_string(),
        port.to_string(),
    ];
    let text = describe(&args);
    (args, text + "（未找到 hx-run，退回直跑 jar；需 PATH 里有 JDK 25）")
}

/// 把命令数组拼成一行人类可读文本（路径含空格时加引号，可直接粘回终端跑）。
pub fn describe(args: &[String]) -> String {
    args.iter()
        .map(|a| if a.contains(' ') { format!("\"{a}\"") } else { a.clone() })
        .collect::<Vec<_>>()
        .join(" ")
}

/// 代启结果：子进程句柄 + 人类可读的命令行（供 UI 显示）+ 日志路径。
pub struct Launched {
    pub child: Child,
    pub command: String,
    /// 引擎 stderr 落盘路径：启动失败（端口占用/JDK 找不到…）的原文在这里。
    /// **不能置空 stdio**——引擎起不来时若读不到报错，用户只看到「没就绪」，
    /// 无从知道是端口被占还是 java 不在 PATH（实测踩过：bind 失败秒退，
    /// 桌面端只会在 8 次轮询后说一句「仍未就绪」，白等 10 秒）。
    pub log_file: PathBuf,
}

/// 起引擎：stderr 重定向到 <temp>/hermitix-seed-engine-<port>.log，stdout 丢弃。
///
/// **Windows 上必须 CREATE_NO_WINDOW**：hx-run.exe 是控制台子系统程序，
/// GUI 父进程拉起它时 Windows 会**新建一个控制台窗口**——用户看到
/// 「桌面端 + 控制台」两个窗口（2026-11-15 反馈）。stdio 全部重定向后
/// 那个控制台没有任何用处，压掉它。
pub fn launch(args: &[String]) -> std::io::Result<Launched> {
    let log_file = engine_log_path(args);
    let stderr = File::create(&log_file)?;
    let mut cmd = Command::new(&args[0]);
    cmd.args(&args[1..])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::from(stderr));
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    let child = cmd.spawn()?;
    Ok(Launched {
        child,
        command: describe(args),
        log_file,
    })
}

/// 引擎日志路径：按端口区分（同时代启多个引擎时不互相覆盖）。
fn engine_log_path(args: &[String]) -> PathBuf {
    let port = args.iter()
        .position(|a| a == "-p")
        .and_then(|i| args.get(i + 1))
        .cloned()
        .unwrap_or_else(|| "8080".to_string());
    std::env::temp_dir().join(format!("hermitix-seed-engine-{port}.log"))
}

/// 读引擎日志的末尾若干行（启动失败时给用户看的原文）。
pub fn tail_log(path: &Path, max_lines: usize) -> String {
    let Ok(text) = std::fs::read_to_string(path) else {
        return String::new();
    };
    let lines: Vec<&str> = text.lines().collect();
    let start = lines.len().saturating_sub(max_lines);
    lines[start..].join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn repo_root_found_by_walking_up() {
        let dir = std::env::temp_dir().join(format!("hg-launch-{}", std::process::id()));
        let nested = dir.join("a").join("b").join("c");
        fs::create_dir_all(&nested).unwrap();
        fs::write(dir.join("pom.xml"), "<project/>").unwrap();

        let found = repo_root(&nested).expect("应向上找到 pom.xml");
        assert_eq!(found, dir);

        fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn tail_log_reads_tail_and_tolerates_missing_file() {
        // 不存在的文件必须返回空串，不能 panic——代启失败时日志很可能还没落盘
        let missing = std::env::temp_dir().join("hg-tail-does-not-exist.log");
        assert_eq!(tail_log(&missing, 5), "");

        let dir = std::env::temp_dir().join(format!("hg-tail-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let file = dir.join("engine.log");
        fs::write(&file, "第一行\n第二行\n第三行\n第四行\n第五行\n第六行\n").unwrap();
        // 取尾部 3 行
        assert_eq!(tail_log(&file, 3), "第四行\n第五行\n第六行");
        // 行数少于 max 时全给
        assert_eq!(tail_log(&file, 100).lines().count(), 6);

        fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn command_is_one_line_and_quoting_safe() {
        let dir = std::env::temp_dir().join(format!("hx-cmd-{}", std::process::id()));
        let bin = dir.join("tools").join("bin");
        fs::create_dir_all(&bin).unwrap();
        fs::write(bin.join("hx-run.exe"), b"fake").unwrap();
        let data = dir.join("data with space");

        let (args, shown) = build_command(&dir, &data, 8099);

        assert_eq!(args[1], "serve");
        assert_eq!(args[args.len() - 1], "8099", "端口应在命令末尾");
        assert!(shown.contains("hx-run.exe"), "命令应指向 hx-run：{shown}");
        // 含空格的路径必须加引号（否则粘回终端会断成两段）。
        // 断言拆成两条：先查无引号路径**不在**命令里（防止 describe 漏加引号），
        // 再查带引号的那段在。拆开是因为引号在不同终端编码下显示不稳定，
        // 两条一起才既稳又说得清。
        // 加引号的单位是**整个参数**（`-w "<整条路径>"`），不是参数里的每个词。
        // 两条断言：① 无引号形态不得出现；② 整条路径带引号出现。
        assert!(!shown.contains(&format!(" -w {}", data.to_string_lossy())),
                "-w 后面的路径必须加引号（无引号形态出现了）：{shown}");
        assert!(shown.contains(&format!("{}{}{}", '\"',
                        data.to_string_lossy(), '\"')),
                "整条路径必须带引号：{shown}");
        assert!(!shown.contains('\n'), "命令展示必须单行：{shown}");

        fs::remove_dir_all(&dir).ok();
    }
}
