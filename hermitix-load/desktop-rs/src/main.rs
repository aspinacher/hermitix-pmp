//! hermitix-load 桌面端（Rust + GTK4，E 期）。
//!
//! 三页式（对齐 Go 版 docs/20-原生桌面应用设计）：
//!   **设计**（场景列表+脚本编辑）/ **运行**（控制+实时）/ **结果**。
//!
//! E 期本版落地：设计页(列表/打开/编辑/保存/新建/启动) +
//! 运行页(停止/快照刷新)。所有交互走 C 期已验证的 HTTP API。
//!
//! <b>Rust+GTK 的所有权约定</b>：GTK 控件是引用计数的，闭包里用
//! {@code clone()} 后 move 进去（每个闭包拿自己的克隆）；共享可变状态
//! 走 Rc<RefCell<>>。这与 Java 的"对象天生共享"不同，是这个 crate 里
//! 所有回调的固定形状。

mod analysis;
mod chart;
mod compare;
mod engine;
mod i18n;
mod live;
mod scenform;

use serde_json::Value;

use engine::EngineClient;
use gtk4::prelude::*;
use gtk4::{
    self, Application, ApplicationWindow, Box, Button, Label, Notebook, Orientation,
    ScrolledWindow, Stack, TextView,
};
use std::cell::RefCell;
use std::rc::Rc;

const APP_ID: &str = "com.hermitix.desktop";

/// 应用级共享状态。
struct AppState {
    /// 运行时可换:本机发现 / 菜单"连接引擎"的远程 C/S(地址+令牌)
    client: RefCell<Option<EngineClient>>,
    /// 状态栏引用(连接成功后更新文本)
    status: RefCell<Option<gtk4::Label>>,
    /// 标题栏连接切换器(本机/远程 host,点击弹连接对话框)
    conn_label: RefCell<Option<gtk4::Button>>,
    /// 主 Stack(启动成功后自动切到场景页——用户主线不留断点)
    stack: RefCell<Option<Stack>>,
    /// 当前工作台打开的脚本路径(设计页打开/向导设置;脚本页载入读取)
    script_path: RefCell<Option<String>>,
    /// 对比基线(用户指定的历史轮次;None = 默认用上一次)。
    /// Rc 包装:结果页的多个闭包要共享同一份。
    baseline: Rc<RefCell<Option<String>>>,
    /// 当前编辑的场景(相对路径)。
    scenario: RefCell<Option<String>>,
    /// 场景的脚本形态(jar/groovy/lua/go)——打开/新建时填充,
    /// 表单保存时**原样写回**。表单没有形态控件(形态由引擎按
    /// 后缀/包检测推断),硬编码会把 jar 场景存成 lua(实测回归:
    /// 引擎拿 LuaLoader 加载 jar 必挂)。
    script_type: RefCell<String>,
    /// 打开/新建时的场景原文:表单保存时摘出 extra 段原样保留
    /// (params/sinks/sla 是用户劳动,静默丢弃等于数据丢失)。
    original_raw: RefCell<String>,
}

fn main() {
    i18n::load_config();
    install_panic_guard();
    let app = Application::builder().application_id(APP_ID).build();
    app.connect_activate(build_ui);
    app.run();
}

/// GTK 回调兜底：单次回调 panic 不再杀掉整个应用。
///
/// **为什么需要**：GTK4 的信号回调在 C 边界上被调用，Rust panic
/// 无法穿越 FFI 边界展开——直接 abort（实测"点一下脚本库整个桌面
/// 退出"就是中文切字节 panic 触发的）。GTK 自身的 panic 兜底会写
/// stderr 并保持进程存活，应用内表现为"那次点击没反应"而不是闪退。
fn install_panic_guard() {
    // 注意两点:
    // 1) 文件顶部 use 了 gtk4::Box,裸写 Box::new 会解析到 GTK 的构造器
    //    (报"expected Orientation")——必须 std::boxed::Box 全限定。
    // 2) PanicHook 在本版仍是 1 参(info)——早前加 location 参数报
    //    "closure is expected to take 1 argument"。
    std::panic::set_hook(std::boxed::Box::new(|info| {
        eprintln!("[hermitix-load] 回调异常(已捕获,应用继续运行): {info}");
    }));
}

/// 轻量主题(docs/20 §9"CSS 主题"项):统一强调色/按钮内边距/
/// 工具栏与状态栏质感。刻意保持小——美感靠一致性,不靠花哨。
fn apply_css() {
    let css = gtk4::CssProvider::new();
    // gtk4 0.9 的 load_from_data 吃 &[u8] 且返回 Result——直接省略
    let css_text = concat!(
        "button { padding: 4px 12px; }\n",
        "button.suggested-action { background: #0969da; color: white; }\n",
        "label.dim { color: #57606a; font-size: 12px; }\n",
        "textview { font-size: 13px; }\n",
        "notebook tab { padding: 6px 14px; }\n",
        "headerbar { min-height: 34px; }\n",
        "headerbar .title { font-weight: 600; font-size: 13px; }\n",
        "headerbar button { padding: 2px 10px; }\n",
        "label.vuser-num { font-size: 30px; font-weight: 700; }\n",
        "label.vuser-cap { font-size: 12px; color: #57606a; }\n",
        "label.vuser-run { color: #1a7f37; }\n",
        "label.vuser-done { color: #57606a; }\n",
        "label.vuser-fail { color: #cf222e; }\n",
        "label.vuser-title { font-weight: 600; font-size: 13px; }\n",
        "label.table-header { font-weight: 600; border-bottom: 1px solid #d0d7de; }\n",
        "label.table-cell { font-size: 12px; }\n",
    );
    let _ = css.load_from_data(css_text);
    gtk4::style_context_add_provider_for_display(
        &gtk4::gdk::Display::default().expect("无 Display"),
        &css,
        gtk4::STYLE_PROVIDER_PRIORITY_APPLICATION,
    );
}

fn build_ui(app: &Application) {
    // **单实例防重**:同 app_id 的再次启动会再次触发 activate——
    // 不设防就会在同进程里建出第二个窗口(实测"弹出两个窗口")。
    if let Some(w) = app.windows().first() {
        w.present();
        return;
    }
    apply_css();
    let client = EngineClient::discover();
    let status_text = match &client {
        Some(c) => format!("已连接引擎 {}", c.base),
        None => "未连接引擎（先启动引擎服务: com.bb_docs.hermitix.load.serve.Main）。\
                 界面仍可浏览，操作会提示连接失败。"
            .to_string(),
    };
    let state = Rc::new(AppState {
        client: RefCell::new(client),
        status: RefCell::new(None),
        conn_label: RefCell::new(None),
        stack: RefCell::new(None),
        script_path: RefCell::new(None),
        baseline: Rc::new(RefCell::new(None)),
        scenario: RefCell::new(None),
        script_type: RefCell::new("lua".to_string()),
        original_raw: RefCell::new(String::new()),
    });

    let window = ApplicationWindow::builder()
        .application(app)
        .title("hermitix-load")
        .default_width(1150)
        .default_height(740)
        .build();

    // **页面职责分离**(用户拍板):脚本页=脚本开发与调试(工作台);
    // 场景页=场景设计/运行监控/执行机(三个元素 tab);结果页=结果分析。
    let script_page = build_script_page(&state, &window);
    let design = build_design_page(&state, &window);
    // 结果页先建:把它的刷新按钮交给运行页(运行结束时自动刷结果)
    let (results, results_refresh) = build_results_page(&state);
    let run = build_run_page_with_refresh(&state, results_refresh);
    let agents = build_agents_page(&state);

    // **三大界面**(用户拍板):脚本 / 场景 / 结果——其他功能点是这三页
    // 的元素。场景页内含两个元素 tab(运行监控/执行机);脚本页=
    // 编写与调试(脚本组表格/表单/编辑器/工作台)。
    let scene_tabs = Notebook::new();
    scene_tabs.append_page(&design, Some(&Label::new(Some(&i18n::tr("场景设计")))));
    scene_tabs.append_page(&run, Some(&Label::new(Some(&i18n::tr("运行监控")))));
    scene_tabs.append_page(&agents, Some(&Label::new(Some(&i18n::tr("执行机")))));

    let stack = Stack::new();
    stack.set_vexpand(true);
    *state.stack.borrow_mut() = Some(stack.clone());
    stack.add_titled(&script_page, Some("script"), &i18n::tr("脚本"));
    stack.add_titled(&scene_tabs, Some("scene"), &i18n::tr("场景"));
    stack.add_titled(&results, Some("results"), &i18n::tr("结果"));

    // ---- 导航栏(docs/20 §9.1 用户指定):StackSidebar 绑定 stack,
    // 替代标题栏页签——经典框架的"导航栏"位。
    let sidebar = gtk4::StackSidebar::new();
    sidebar.set_stack(&stack);
    sidebar.set_width_request(140);
    let body = Box::new(Orientation::Horizontal, 0);
    body.append(&sidebar);
    body.append(&stack);

    // ---- 菜单栏 + 标题栏融合(docs/20 §9.1 用户反馈:大标题栏浪费空间,
    // 与菜单栏合并为一条):GtkHeaderBar 左侧装 PopoverMenuBar,右侧装
    // 连接切换器;窗口控制按钮(min/max/close)自动在右端。
    let menubar = build_menubar(&window, &state, &stack);
    let header = gtk4::HeaderBar::new();
    header.pack_start(&menubar);

    // 连接切换器:显示当前模式(本机/远程 host),点击弹连接对话框
    let conn_btn = gtk4::Button::new();
    {
        let c = state.client.borrow().clone();
        let l = conn_text(&c);
        conn_btn.set_label(&l);
    }
    *state.conn_label.borrow_mut() = Some(conn_btn.clone());
    let st_conn = state.clone();
    let win_for_dialog = window.clone();
    conn_btn.connect_clicked(move |_| {
        show_connect_dialog(&win_for_dialog, &st_conn);
    });
    header.pack_end(&conn_btn);
    let title = gtk4::Label::new(Some("hermitix-load"));
    title.add_css_class("title");
    header.set_title_widget(Some(&title));
    window.set_titlebar(Some(&header));

    // ---- 状态栏:补地址段(docs/20 §9.1)——引擎地址 + 工作目录。
    let workdir = std::env::current_dir()
        .map(|d| d.to_string_lossy().to_string())
        .unwrap_or_else(|_| ".".to_string());
    let full_status = format!("{status_text}  ·  工作目录 {workdir}");
    let status = Label::new(Some(&full_status));
    *state.status.borrow_mut() = Some(status.clone());
    status.set_halign(gtk4::Align::Start);
    status.set_margin_start(8);
    status.set_margin_top(4);
    status.set_margin_bottom(4);
    status.set_ellipsize(gtk4::pango::EllipsizeMode::Start);

    let root = Box::new(Orientation::Vertical, 0);
    root.append(&body);
    root.append(&status);
    window.set_child(Some(&root));
    window.present();
}

fn mk_label(s: &str) -> Label {
    Label::new(Some(s))
}

/// 连接切换器的文本:本机引擎 / 远程 <地址>。
fn conn_text(c: &Option<EngineClient>) -> String {
    match c {
        Some(c) if c.remote => format!("● 远程 {}", c.base),
        Some(_) => "● 本机引擎".to_string(),
        None => "● 未连接".to_string(),
    }
}

/// 菜单栏:文件(新建场景/新建脚本/打开工作目录/退出)·
/// 运行(运行/停止/延长 60 秒)· 查看(设计/运行/结果)。
/// 动作挂窗口 "app" 组(gio.SimpleActionGroup)。
fn build_menubar(
    window: &ApplicationWindow,
    state: &Rc<AppState>,
    stack: &Stack,
) -> gtk4::PopoverMenuBar {
    let actions = gtk4::gio::SimpleActionGroup::new();

    // 文件
    let new_scenario = gtk4::gio::SimpleAction::new("new-scenario", None);
    {
        let st = state.clone();
        new_scenario.connect_activate(move |_, _| {
            if let Some(c) = &*st.client.borrow() {
                let name = format!("scene-{}.yaml", stamp());
                match c.scenario_create(&name) {
                    Ok(created) => {
                        *st.scenario.borrow_mut() = Some(created.clone());
                        // serve 的场景模板是 groovy——形态跟着模板走,
                        // 否则表单一保存就把新场景存成 lua(与模板冲突)
                        *st.script_type.borrow_mut() = "groovy".to_string();
                        *st.original_raw.borrow_mut() = String::new();
                    }
                    Err(e) => eprintln!("新建场景失败: {e}"),
                }
            }
        });
    }
    actions.add_action(&new_scenario);

    let open_workdir = gtk4::gio::SimpleAction::new("open-workdir", None);
    {
        let dir = std::env::current_dir().unwrap_or_else(|_| ".".into());
        let st = state.clone();
        open_workdir.connect_activate(move |_, _| {
            // 远程连接时工作目录在引擎机器上——开本地 explorer 是误导
            if let Some(c) = &*st.client.borrow() {
                if c.remote {
                    if let Some(l) = st.status.borrow().as_ref() {
                        l.set_text(&i18n::tr("远程连接:工作目录在引擎机器上(本机无此目录)"));
                    }
                    return;
                }
            }
            // Windows 资源管理器打开工作目录(桌面工具的常规动作)
            let _ = std::process::Command::new("explorer")
                .arg(dir.to_string_lossy().to_string())
                .spawn();
        });
    }
    actions.add_action(&open_workdir);

    let quit = gtk4::gio::SimpleAction::new("quit", None);
    {
        let win = window.clone();
        quit.connect_activate(move |_, _| {
            win.close();
        });
    }
    actions.add_action(&quit);

    // 运行
    let run_start = gtk4::gio::SimpleAction::new("run-start", None);
    {
        let st = state.clone();
        run_start.connect_activate(move |_, _| {
            let Some(file) = st.scenario.borrow().clone() else {
                eprintln!("先在设计页打开一个场景");
                return;
            };
            if let Some(c) = &*st.client.borrow() {
                if let Err(e) = c.run_start(&file) {
                    eprintln!("启动失败: {e}");
                }
            }
        });
    }
    actions.add_action(&run_start);

    let run_stop = gtk4::gio::SimpleAction::new("run-stop", None);
    {
        let st = state.clone();
        run_stop.connect_activate(move |_, _| {
            if let Some(c) = &*st.client.borrow() {
                if let Err(e) = c.run_stop() {
                    eprintln!("停止失败: {e}");
                }
            }
        });
    }
    actions.add_action(&run_stop);

    let run_extend = gtk4::gio::SimpleAction::new("run-extend", None);
    {
        let st = state.clone();
        run_extend.connect_activate(move |_, _| {
            // 延长 60 秒:走运行中控制面(与 CLI 的 control.yaml 同一路径)
            if let Some(c) = &*st.client.borrow() {
                let body = serde_json::json!({
                    "action": "extendSeconds", "seconds": 60
                });
                if let Err(e) = c.post("/api/run/control", &body.to_string()) {
                    eprintln!("延长失败: {e}");
                }
            }
        });
    }
    actions.add_action(&run_extend);

    // 查看
    for (name, child) in [("view-design", "design"), ("view-scene", "scene"), ("view-results", "results")] {
        let a = gtk4::gio::SimpleAction::new(name, None);
        let st = stack.clone();
        a.connect_activate(move |_, _| {
            st.set_visible_child_name(child);
        });
        actions.add_action(&a);
    }

    window.insert_action_group("app", Some(&actions));

    // 连接引擎(C/S):地址+令牌 → 运行时可换的客户端
    let connect = gtk4::gio::SimpleAction::new("connect", None);
    {
        let st = state.clone();
        let win = window.clone();
        connect.connect_activate(move |_, _| {
            show_connect_dialog(&win, &st);
        });
    }
    actions.add_action(&connect);

    // 切换回本机:重新走发现文件(与启动时同一路径)
    let use_local = gtk4::gio::SimpleAction::new("use-local", None);
    {
        let st = state.clone();
        use_local.connect_activate(move |_, _| {
            match EngineClient::discover() {
                Some(c) => {
                    *st.client.borrow_mut() = Some(c.clone());
                    if let Some(l) = st.status.borrow().as_ref() {
                        l.set_text(&format!("已连接引擎 {} (本机)", c.base));
                    }
                    if let Some(cl) = st.conn_label.borrow().as_ref() {
                        cl.set_label(&conn_text(&Some(c)));
                    }
                }
                None => {
                    if let Some(l) = st.status.borrow().as_ref() {
                        l.set_text(&i18n::tr("未发现本机引擎(engine.json 不存在或已陈旧)"));
                    }
                }
            }
        });
    }
    actions.add_action(&use_local);

    // 语言切换(简/繁/EN):写配置,提示重启后完全生效
    let mk_lang = |name: &str, code: u8| {
        let st = state.clone();
        let a = gtk4::gio::SimpleAction::new(name, None);
        a.connect_activate(move |_, _| {
            i18n::set_lang(code);
            i18n::save_config(code);
            // 菜单即时生效(下次构建走 tr);已渲染的控件重启后完全生效
            if let Some(l) = st.status.borrow().as_ref() {
                l.set_text(&i18n::tr("语言已切换——菜单立即生效,已打开的界面重启后完全应用"));
            }
        });
        a
    };
    actions.add_action(&mk_lang("lang-zh", 0));
    actions.add_action(&mk_lang("lang-zht", 1));
    actions.add_action(&mk_lang("lang-en", 2));

    let menubar = gtk4::gio::Menu::new();
    let file = gtk4::gio::Menu::new();
    file.append(Some(i18n::tr("连接引擎…").as_str()), Some("app.connect"));
    file.append(Some(i18n::tr("切换到本机引擎").as_str()), Some("app.use-local"));
    file.append(Some(i18n::tr("新建场景").as_str()), Some("app.new-scenario"));
    file.append(Some(i18n::tr("打开工作目录").as_str()), Some("app.open-workdir"));
    file.append(Some(i18n::tr("退出").as_str()), Some("app.quit"));
    menubar.append_submenu(Some(&i18n::tr("文件")), &file);

    let run_menu = gtk4::gio::Menu::new();
    run_menu.append(Some(i18n::tr("运行").as_str()), Some("app.run-start"));
    run_menu.append(Some(i18n::tr("停止").as_str()), Some("app.run-stop"));
    run_menu.append(Some(i18n::tr("延长 60 秒").as_str()), Some("app.run-extend"));
    menubar.append_submenu(Some(&i18n::tr("运行")), &run_menu);

    let view = gtk4::gio::Menu::new();
    view.append(Some(i18n::tr("脚本").as_str()), Some("app.view-design"));
    view.append(Some(i18n::tr("场景").as_str()), Some("app.view-scene"));
    view.append(Some(i18n::tr("结果").as_str()), Some("app.view-results"));
    menubar.append_submenu(Some(&i18n::tr("查看")), &view);

    let lang_menu = gtk4::gio::Menu::new();
    lang_menu.append(Some("简体中文"), Some("app.lang-zh"));
    lang_menu.append(Some("繁體中文"), Some("app.lang-zht"));
    lang_menu.append(Some("English"), Some("app.lang-en"));
    menubar.append_submenu(Some(&i18n::tr("语言")), &lang_menu);

    gtk4::PopoverMenuBar::from_model(Some(&menubar))
}

// ---- 设计页 ----

// 三段跳转(VuGen 的步骤树最小版):滚动到 function/void xxx 段
fn scroll_to_section(editor: &TextView, patterns: &[&str]) -> bool {
    let buf = editor.buffer();
    let text = buf
        .text(&buf.start_iter(), &buf.end_iter(), false)
        .to_string();
    for pat in patterns {
        if let Some(pos) = text.find(pat) {
            let iter = buf.iter_at_offset(pos as i32);
            let mark = buf.create_mark(Some("section"), &iter, true);
            editor.scroll_to_mark(&mark, 0.0, true, 0.0, 0.25);
            buf.delete_mark(&mark);
            return true;
        }
    }
    false
}

// ---- 脚本页(脚本开发与调试:工作台全量在此) ----

fn build_script_page(state: &Rc<AppState>, win: &ApplicationWindow) -> gtk4::Box {
    // 左右布局:左=脚本库(项目内 scripts/),右=编辑器+输出窗格
    let root = Box::new(Orientation::Horizontal, 8);
    root.set_margin_top(8);
    root.set_margin_start(8);
    root.set_margin_end(8);
    root.set_margin_bottom(8);

    // ---- 左:脚本库 ----
    let left = Box::new(Orientation::Vertical, 6);
    left.set_width_request(240);
    let lib_label = Label::new(Some("脚本库"));
    lib_label.set_halign(gtk4::Align::Start);
    left.append(&lib_label);
    let lib_view = TextView::new();
    lib_view.set_monospace(true);
    lib_view.set_editable(false);
    let lib_scroll = ScrolledWindow::builder()
        .vexpand(true)
        .width_request(240)
        .child(&lib_view)
        .build();
    left.append(&lib_scroll);
    let lib_btn_row = Box::new(Orientation::Horizontal, 6);
    let lib_refresh = Button::with_label("刷新");
    let lib_new = Button::with_label("新建");
    let lib_delete = Button::with_label("删除");
    lib_btn_row.append(&lib_refresh);
    lib_btn_row.append(&lib_new);
    lib_btn_row.append(&lib_delete);
    left.append(&lib_btn_row);
    let lib_status = Label::new(Some(""));
    lib_status.set_halign(gtk4::Align::Start);
    left.append(&lib_status);

    // ---- 右:载入行 + 编辑器 + 输出窗格 ----
    let right = Box::new(Orientation::Vertical, 4);
    right.set_vexpand(true);

    // 载入行:脚本路径来自"场景"页打开场景时登记的 script.path。
    // (脚本状态标签只有工具栏那一份——**同名再建一个会遮蔽**,导致
    // 载入行的标签永远是"未打开")
    let load_row = Box::new(Orientation::Horizontal, 6);
    let load_btn = Button::with_label(&i18n::tr("载入当前场景的脚本"));
    load_row.append(&load_btn);
    right.append(&load_row);

    // 脚本编辑器:打开场景时按 script.path 载入
    let script_editor = TextView::new();
    script_editor.set_monospace(true);
    let script_label = Label::new(Some("脚本 — 未打开"));
    script_label.set_halign(gtk4::Align::Start);
    let script_scroll = ScrolledWindow::builder()
        .vexpand(true)
        .hexpand(true)
        .child(&script_editor)
        .build();

    // 脚本工具栏(VuGen 对齐:编译/打包/版本恢复/三段跳转——全走引擎 API)
    let wb_row = Box::new(Orientation::Horizontal, 6);
    let compile_btn = Button::with_label(&i18n::tr("编译"));
    let package_btn = Button::with_label(&i18n::tr("打包场景"));
    let restore_btn = Button::with_label(&i18n::tr("恢复上一版"));
    let sec_init = Button::with_label(&i18n::tr("初始段"));
    let sec_action = Button::with_label(&i18n::tr("动作段"));
    let sec_end = Button::with_label(&i18n::tr("结束段"));
    wb_row.append(&compile_btn);
    wb_row.append(&package_btn);
    wb_row.append(&restore_btn);
    wb_row.append(&sec_init);
    wb_row.append(&sec_action);
    wb_row.append(&sec_end);
    wb_row.append(&script_label);

    // **编译输出窗格**(VuGen 的输出窗):完整错误/结果,不截断
    let output_view = TextView::new();
    output_view.set_monospace(true);
    output_view.set_editable(false);
    let output_scroll = ScrolledWindow::builder()
        .height_request(120)
        .vexpand(false)
        .child(&output_view)
        .build();

    // 脚本库:列表/新建/删除
    {
        let client = state.client.borrow().clone();
        let lib_view = lib_view.clone();
        let lib_status = lib_status.clone();
        let script_editor = script_editor.clone();
        let script_label = script_label.clone();
        let script_path = state.script_path.clone();
        // 刷新列表
        let refresh = {
            let client = client.clone();
            let lib_view = lib_view.clone();
            move || {
                let mut txt = String::new();
                if let Some(c) = &client {
                    if let Ok(list) = c.script_library() {
                        for (file, name) in list {
                            txt.push_str(&format!("{name}\n"));
                        }
                    }
                }
                if txt.is_empty() {
                    txt.push_str("(脚本库为空——点\"新建\")");
                }
                lib_view.buffer().set_text(&txt);
            }
        };
        // 点列表行 → 载入编辑器(按行号匹配文件名)
        {
            let client = client.clone();
            let lib_view_c = lib_view.clone();     // 控制器挂在这一份上
            let lib_view = lib_view.clone();       // 闭包里用这一份
            let script_editor = script_editor.clone();
            let script_label = script_label.clone();
            let script_path = script_path.clone();
            let gesture = gtk4::GestureClick::new();
            gesture.connect_pressed(move |_, _, _, _| {
                // 取光标行 → 找同名文件(行首由 GTK 定位,见 line_at_cursor)
                let buf = lib_view.buffer();
                let line = line_at_cursor(&buf).trim().to_string();
                if line.is_empty() {
                    return;
                }
                let rel = format!("scripts/{line}");
                if let Some(c) = &client {
                    match c.script_get(&rel) {
                        Ok(raw) => {
                            script_editor.buffer().set_text(&raw);
                            script_label.set_text(&format!("脚本 — {rel}"));
                            *script_path.borrow_mut() = Some(rel);
                        }
                        Err(e) => script_label.set_text(&format!("载入失败: {e}")),
                    }
                }
            });
            lib_view_c.add_controller(gesture);
        }
        {
            let client = client.clone();
            let refresh = refresh.clone();
            lib_refresh.connect_clicked(move |_| refresh());
        }
        // 新建脚本:**命名对话框**(名称 + 形态)——项目名要长期用,脚本名也是
        {
            let client = client.clone();
            let lib_status = lib_status.clone();
            let refresh = refresh.clone();
            let win = win.clone();
            lib_new.connect_clicked(move |_| {
                let dlg = gtk4::Dialog::builder()
                    .title(&i18n::tr("新建脚本"))
                    .transient_for(&win)
                    .modal(true)
                    .default_width(420)
                    .build();
                dlg.add_button(&i18n::tr("退出"), gtk4::ResponseType::Cancel);
                dlg.add_button(&i18n::tr("创建"), gtk4::ResponseType::Ok);
                let grid = gtk4::Grid::new();
                grid.set_row_spacing(8);
                grid.set_column_spacing(8);
                grid.set_margin_top(12);
                grid.set_margin_start(12);
                grid.set_margin_end(12);
                grid.set_margin_bottom(8);
                let l1 = Label::new(Some(&i18n::tr("脚本名称")));
                l1.set_halign(gtk4::Align::Start);
                let entry = gtk4::Entry::new();
                entry.set_text("script");
                let l2 = Label::new(Some(&i18n::tr("脚本形态")));
                l2.set_halign(gtk4::Align::Start);
                let kind = gtk4::ComboBoxText::new();
                kind.append(Some("lua"), "Lua 脚本 (.lua)");
                kind.append(Some("groovy"), "Groovy 脚本 (.groovy)");
                kind.append(Some("java"), "Java 脚本 (.java)");
                kind.set_active_id(Some("lua"));
                grid.attach(&l1, 0, 0, 1, 1);
                grid.attach(&entry, 1, 0, 1, 1);
                grid.attach(&l2, 0, 1, 1, 1);
                grid.attach(&kind, 1, 1, 1, 1);
                dlg.content_area().append(&grid);

                let client = client.clone();
                let lib_status = lib_status.clone();
                let refresh = refresh.clone();
                dlg.connect_response(move |d, resp| {
                    if resp != gtk4::ResponseType::Ok {
                        d.close();
                        return;
                    }
                    let base = entry.text().trim().to_string();
                    if base.is_empty() {
                        d.close();
                        return;
                    }
                    let ext = kind
                        .active_id()
                        .map(|s| s.to_string())
                        .unwrap_or_else(|| "lua".to_string());
                    // 已有后缀不重复拼
                    let name = if base.ends_with(&format!(".{ext}")) {
                        base
                    } else {
                        format!("{base}.{ext}")
                    };
                    if let Some(c) = &client {
                        match c.script_new(&name) {
                            Ok(()) => {
                                lib_status.set_text(&format!("已新建 {name}"));
                                refresh();
                            }
                            Err(e) => lib_status.set_text(&format!("新建失败: {e}")),
                        }
                    }
                    d.close();
                });
                dlg.present();
            });
        }
        // 删除:删选中行对应文件
        {
            let client = client.clone();
            let lib_status = lib_status.clone();
            let refresh = refresh.clone();
            let lib_view = lib_view.clone();
            lib_delete.connect_clicked(move |_| {
                let buf = lib_view.buffer();
                let line = line_at_cursor(&buf).trim().to_string();
                if line.is_empty() {
                    return;
                }
                let rel = format!("scripts/{line}");
                if let Some(c) = &client {
                    match c.script_delete(&rel) {
                        Ok(()) => {
                            lib_status.set_text(&format!("已删除 {line}"));
                            refresh();
                        }
                        Err(e) => lib_status.set_text(&format!("删除失败: {e}")),
                    }
                }
            });
        }
        refresh();
    }

    // 载入:按 state.script_path 从引擎拉取
    {
        let client = state.client.borrow().clone();
        let script_path = state.script_path.clone();
        let script_editor = script_editor.clone();
        let script_label = script_label.clone();
        load_btn.connect_clicked(move |_| {
            let Some(sp) = script_path.borrow().clone() else {
                script_label.set_text(&i18n::tr("先打开一个场景(脚本路径从场景里读)"));
                return;
            };
            if let Some(c) = &client {
                match c.script_get(&sp) {
                    Ok(raw) => {
                        script_editor.buffer().set_text(&raw);
                        script_label.set_text(&format!("脚本 — {sp}"));
                    }
                    Err(e) => script_label.set_text(&format!("脚本读取失败: {e}")),
                }
            }
        });
    }

    {
        let editor = script_editor.clone();
        let script_label = script_label.clone();
        sec_init.connect_clicked(move |_| {
            let ok = scroll_to_section(&editor, &["function init", "void init", "init("]);
            script_label.set_text(if ok { "跳到初始段" } else { "没找到初始段" });
        });
    }
    {
        let editor = script_editor.clone();
        let script_label = script_label.clone();
        sec_action.connect_clicked(move |_| {
            let ok = scroll_to_section(
                &editor,
                &["function action", "void action", "def action", "action("],
            );
            script_label.set_text(if ok { "跳到动作段" } else { "没找到动作段" });
        });
    }
    {
        let editor = script_editor.clone();
        let script_label = script_label.clone();
        sec_end.connect_clicked(move |_| {
            let ok = scroll_to_section(
                &editor,
                &["function end_", "function end", "void end", "end("],
            );
            script_label.set_text(if ok { "跳到结束段" } else { "没找到结束段" });
        });
    }

    // 编译(当前脚本的形态各自语义;结果写进脚本标签)
    {
        let client = state.client.borrow().clone();
        let script_path = state.script_path.clone();
        let script_label = script_label.clone();
        compile_btn.connect_clicked(move |_| {
            let Some(sp) = script_path.borrow().clone() else {
                script_label.set_text(&i18n::tr("先打开一个场景"));
                return;
            };
            if let Some(c) = &client {
                match c.script_compile(&sp) {
                    Ok((true, msg)) => {
                        script_label.set_text("✓ 编译通过");
                        output_view.buffer().set_text(&format!(
                            "=== 编译通过 ===\n{msg}\n"
                        ));
                    }
                    Ok((false, msg)) => {
                        // VuGen 的输出窗:完整错误列表,不截断
                        script_label.set_text("✗ 编译失败(见输出窗)");
                        output_view.buffer().set_text(&format!(
                            "=== 编译失败 ===\n{msg}\n"
                        ));
                    }
                    Err(e) => {
                        script_label.set_text(&format!("编译请求失败: {e}"));
                        output_view.buffer().set_text(&format!(
                            "=== 请求失败 ===\n{e}\n"
                        ));
                    }
                }
            }
        });
    }
    // 打包场景(产物在引擎 out/,路径写进脚本标签)
    {
        let client = state.client.borrow().clone();
        let scenario = state.scenario.clone();
        let script_label = script_label.clone();
        package_btn.connect_clicked(move |_| {
            let Some(file) = scenario.borrow().clone() else {
                script_label.set_text(&i18n::tr("先打开一个场景"));
                return;
            };
            if file.ends_with(".zip") {
                script_label.set_text(&i18n::tr("已经是 zip 包"));
                return;
            }
            if let Some(c) = &client {
                match c.script_package(&file) {
                    Ok(artifact) => script_label.set_text(&format!("已打包 → {artifact}")),
                    Err(e) => script_label.set_text(&format!("打包失败: {e}")),
                }
            }
        });
    }
    // 恢复上一版(引擎侧恢复前先快照当前——可撤销)
    {
        let client = state.client.borrow().clone();
        let script_path = state.script_path.clone();
        let script_editor = script_editor.clone();
        let script_label = script_label.clone();
        restore_btn.connect_clicked(move |_| {
            let Some(sp) = script_path.borrow().clone() else {
                script_label.set_text(&i18n::tr("先打开一个场景"));
                return;
            };
            if let Some(c) = &client {
                match c.script_versions(&sp) {
                    Ok(v) if !v.is_empty() => {
                        let latest = v[0].clone();
                        match c.script_restore(&sp, &latest) {
                            Ok(raw) => {
                                script_editor.buffer().set_text(&raw);
                                script_label.set_text(&format!("已恢复 {latest}"));
                            }
                            Err(e) => script_label.set_text(&format!("恢复失败: {e}")),
                        }
                    }
                    Ok(_) => script_label.set_text(&i18n::tr("没有可恢复的版本(保存过才有)")),
                    Err(e) => script_label.set_text(&format!("版本查询失败: {e}")),
                }
            }
        });
    }


    // 工具栏(VuGen 对齐:编译/打包/恢复/三段跳转/保存脚本)。
    // **之前只构造没挂载**——拆分时漏了这句,整行按钮成了孤儿(用户看到
    // "没有新建脚本的按钮"就是这类症状:控件都在,只是不在窗口树里)。
    right.append(&wb_row);

    // 编辑器 + 输出窗格(右栏)
    right.append(&script_scroll);
    right.append(&output_scroll);

    root.append(&left);
    root.append(&right);
    root
}

// ---- 场景页·设计 tab ----
fn build_design_page(state: &Rc<AppState>, win: &ApplicationWindow) -> gtk4::Box {
    let root = Box::new(Orientation::Horizontal, 6);
    root.set_margin_top(8);
    root.set_margin_start(8);
    root.set_margin_end(8);
    root.set_margin_bottom(8);

    // ---- 项目切换(多项目定位):下拉选项目 + 新建项目 ----
    let proj_row = Box::new(Orientation::Horizontal, 6);
    let proj_label = Label::new(Some("项目"));
    proj_label.set_halign(gtk4::Align::Start);
    let proj_combo = gtk4::ComboBoxText::new();
    let proj_new_btn = Button::with_label("新建项目");
    let proj_copy_btn = Button::with_label("复制选中到当前项目");
    let proj_overview_btn = Button::with_label("跨项目总览");
    let proj_tpl_btn = Button::with_label("参数模板");
    let proj_diff_btn = Button::with_label("对比项目");
    let proj_rename_btn = Button::with_label("重命名");
    let proj_del_btn = Button::with_label("删除项目");
    let proj_status = Label::new(Some(""));
    proj_status.set_halign(gtk4::Align::Start);

    // **项目操作收进弹出菜单**:8 个按钮挤一行没法用(项目行曾横向铺满)
    // 按钮本体不变(闭包照旧),只是换个容器。
    let proj_menu_btn = gtk4::MenuButton::new();
    proj_menu_btn.set_label("项目操作");
    let proj_popover = gtk4::Popover::new();
    // **不要再 set_parent**:set_popover 会把 popover 挂到按钮上,
    // 手动 set_parent 等于挂两次——GTK 报
    // "gtk_widget_set_parent: assertion '_gtk_widget_get_parent
    // (widget) == NULL' failed"(实测 stderr 里每次启动都有)。
    let proj_menu_box = Box::new(Orientation::Vertical, 4);
    proj_menu_box.set_margin_top(8);
    proj_menu_box.set_margin_bottom(8);
    proj_menu_box.set_margin_start(8);
    proj_menu_box.set_margin_end(8);
    proj_menu_box.append(&proj_new_btn);
    proj_menu_box.append(&proj_copy_btn);
    proj_menu_box.append(&proj_rename_btn);
    proj_menu_box.append(&proj_del_btn);
    proj_menu_box.append(&proj_overview_btn);
    proj_menu_box.append(&proj_tpl_btn);
    proj_menu_box.append(&proj_diff_btn);
    proj_popover.set_child(Some(&proj_menu_box));
    proj_menu_btn.set_popover(Some(&proj_popover));
    // 每个菜单项点完就收起弹层(否则菜单一直挡着界面)
    for b in [
        &proj_new_btn, &proj_copy_btn, &proj_rename_btn, &proj_del_btn,
        &proj_overview_btn, &proj_tpl_btn, &proj_diff_btn,
    ] {
        let pop = proj_popover.clone();
        b.connect_clicked(move |_| pop.popdown());
    }

    proj_row.append(&proj_label);
    proj_row.append(&proj_combo);
    proj_row.append(&proj_menu_btn);
    proj_row.append(&proj_status);

    // 左列:脚本组表格(LoadRunner Controller 的 Scenario Groups——
    // 列:文件/标题/形态;行点击选中,不再是纯文本堆)
    let left = Box::new(Orientation::Vertical, 6);
    left.set_width_request(340);
    let ll = Label::new(Some("脚本组"));
    ll.set_halign(gtk4::Align::Start);
    left.append(&ll);

    let table = gtk4::Grid::new();
    table.set_row_spacing(2);
    table.set_column_spacing(10);
    let table_scroll = ScrolledWindow::builder()
        .vexpand(true)
        .width_request(340)
        .child(&table)
        .build();
    left.append(&table_scroll);

    // 表格状态:场景清单 + 当前选中行
    let rows: Rc<RefCell<Vec<(String, String)>>> =
        Rc::new(RefCell::new(Vec::new()));
    let selected: Rc<RefCell<Option<String>>> = Rc::new(RefCell::new(None));

    // 表头(样式类 table-header)
    let head = |s: &str, col: i32| {
        let l = Label::new(Some(s));
        l.set_halign(gtk4::Align::Start);
        l.add_css_class("table-header");
        l.set_margin_start(6);
        table.attach(&l, col, 0, 1, 1);
    };
    head(&i18n::tr("文件"), 0);
    head(&i18n::tr("标题"), 1);
    head(&i18n::tr("形态"), 2);

    let refresh_btn = Button::with_label(&i18n::tr("刷新列表"));
    let new_btn = Button::with_label(&i18n::tr("新建场景"));
    let open_btn = Button::with_label(&i18n::tr("打开选中"));
    let delete_btn = Button::with_label(&i18n::tr("删除选中"));
    left.append(&refresh_btn);
    left.append(&new_btn);
    left.append(&open_btn);
    left.append(&delete_btn);

    // 右列:场景编辑器
    let right = Box::new(Orientation::Vertical, 6);
    let editor_label = Label::new(Some("场景内容"));
    editor_label.set_halign(gtk4::Align::Start);
    right.append(&editor_label);

    // YAML 编辑器**降级为只读高级视图**(docs/20 §9.2:设计=表单调参,
    // 不让用户写文本;YAML 只是存储格式)
    let editor = TextView::new();
    editor.set_monospace(true);
    editor.set_editable(false);
    let editor_scroll = ScrolledWindow::builder()
        .vexpand(true)
        .hexpand(true)
        .child(&editor)
        .build();

    // ---- 表单控件(LoadRunner 设计思想:名称/脚本/用户/线程/流控/曲线/时长)
    use gtk4::{ComboBoxText as Combo, Entry, SpinButton};
    let f_name = Entry::new();
    let f_script = Entry::new();
    let f_users = SpinButton::with_range(1.0, 10000.0, 1.0);
    let f_compose = SpinButton::with_range(1.0, 256.0, 1.0);
    let f_send = SpinButton::with_range(1.0, 256.0, 1.0);
    let f_mode = Combo::new();
    f_mode.append_text("closed");
    f_mode.append_text("fixed");
    f_mode.append_text("open");
    f_mode.set_active(Some(0));
    let f_tps = SpinButton::with_range(1.0, 100000.0, 1.0);
    let f_rampup = Combo::new();
    f_rampup.append_text("all");
    f_rampup.append_text("rampup");
    f_rampup.append_text("step");
    f_rampup.set_active(Some(0));
    let f_runmode = Combo::new();
    f_runmode.append_text("duration");
    f_runmode.append_text("iterations");
    f_runmode.set_active(Some(0));
    let f_runval = SpinButton::with_range(1.0, 100000.0, 1.0);
    let f_rampup_sec = SpinButton::with_range(1.0, 3600.0, 1.0);
    let f_every_sec = SpinButton::with_range(1.0, 3600.0, 1.0);
    let f_add_users = SpinButton::with_range(1.0, 1000.0, 1.0);

    // 收进 Rc:多个 move 闭包(打开/保存/启动)都要碰这组控件——
    // 直接 move 会互相抢(E0382);Rc 克隆廉价,是 GTK 回调的标准形状
    struct FormWidgets {
        name: Entry,
        script: Entry,
        users: SpinButton,
        compose: SpinButton,
        send: SpinButton,
        mode: Combo,
        tps: SpinButton,
        rampup: Combo,
        rampup_sec: SpinButton,
        every_sec: SpinButton,
        add_users: SpinButton,
        runmode: Combo,
        runval: SpinButton,
    }
    let fw = Rc::new(FormWidgets {
        name: f_name,
        script: f_script,
        users: f_users,
        compose: f_compose,
        send: f_send,
        mode: f_mode,
        tps: f_tps,
        rampup: f_rampup,
        rampup_sec: f_rampup_sec,
        every_sec: f_every_sec,
        add_users: f_add_users,
        runmode: f_runmode,
        runval: f_runval,
    });

    // 计划预览(LR Schedule 最小诚实版:由表单字段实时推导)
    let preview_view = TextView::new();
    preview_view.set_monospace(true);
    preview_view.set_editable(false);
    let preview_scroll = ScrolledWindow::builder()
        .height_request(84)
        .child(&preview_view)
        .build();
    let preview_label = Label::new(Some("计划预览"));
    preview_label.set_halign(gtk4::Align::Start);
    preview_label.set_margin_start(8);

    // 高级配置:params/sinks/sla 可编辑(表单只管基础六段,
    // 这三段是场景设计的另一半——保存时原样合入)
    let extra_view = TextView::new();
    extra_view.set_monospace(true);
    let extra_scroll = ScrolledWindow::builder()
        .height_request(130)
        .child(&extra_view)
        .build();
    let extra_label = Label::new(Some("高级配置(params/sinks/sla,可编辑)"));
    extra_label.set_halign(gtk4::Align::Start);
    extra_label.set_margin_start(8);

    // 表单网格(两列:标签 | 控件)
    let grid = gtk4::Grid::new();
    grid.set_row_spacing(6);
    grid.set_column_spacing(8);
    grid.set_margin_top(8);
    grid.set_margin_start(8);
    grid.set_margin_end(8);
    fn put<W: IsA<gtk4::Widget>>(g: &gtk4::Grid, r: i32, label: &str, w: &W) {
        let l = Label::new(Some(label));
        l.set_halign(gtk4::Align::Start);
        g.attach(&l, 0, r, 1, 1);
        g.attach(w, 1, r, 1, 1);
    }
    put(&grid, 0, &i18n::tr("场景名称"), &fw.name);
    put(&grid, 1, &i18n::tr("脚本路径"), &fw.script);
    put(&grid, 2, &i18n::tr("用户数"), &fw.users);
    put(&grid, 3, &i18n::tr("组装线程"), &fw.compose);
    put(&grid, 4, &i18n::tr("发送线程"), &fw.send);
    put(&grid, 5, &i18n::tr("流控模式"), &fw.mode);
    put(&grid, 6, &i18n::tr("目标 TPS(fixed 生效)"), &fw.tps);
    put(&grid, 7, &i18n::tr("启动曲线"), &fw.rampup);
    put(&grid, 8, &i18n::tr("结束条件"), &fw.runmode);
    put(&grid, 9, &i18n::tr("时长(秒)/迭代数"), &fw.runval);
    // 表单页:网格 + 计划预览 + 高级配置(竖排)——**这两块在页面拆分时
    // 被漏挂(孤儿控件):控件建了、闭包也接了,但不在窗口树里,用户
    // 看不到"计划预览"与"高级配置"(正是"场景设计不完整"的体感来源)。
    let form_page = Box::new(Orientation::Vertical, 6);
    form_page.append(&grid);
    form_page.append(&preview_label);
    form_page.append(&preview_scroll);
    form_page.append(&extra_label);
    form_page.append(&extra_scroll);
    let form_scroll = ScrolledWindow::builder()
        .vexpand(true)
        .hexpand(true)
        .child(&form_page)
        .build();




    // 项目切换行(多项目定位):放在设计区顶部
    right.append(&proj_row);

    // Notebook:表单/高级视图(脚本工作台已迁至"脚本"页)
    let tabs = Notebook::new();
    tabs.append_page(&form_scroll, Some(&Label::new(Some(&i18n::tr("表单")))));
    tabs.append_page(&editor_scroll, Some(&Label::new(Some(&i18n::tr("高级视图(YAML)")))));
    tabs.set_vexpand(true);
    right.append(&tabs);

    let btn_row = Box::new(Orientation::Horizontal, 6);
    let save_btn = Button::with_label(&i18n::tr("保存(表单)"));
    let start_btn = Button::with_label(&i18n::tr("保存并启动"));
    start_btn.add_css_class("suggested-action");
    btn_row.append(&save_btn);
    btn_row.append(&start_btn);
    right.append(&btn_row);

    root.append(&left);
    root.append(&right);

    // 计划预览:从表单控件实时推导(场景页设计看得到节奏与结束)
    fn update_preview(fw: &Rc<FormWidgets>, view: &TextView) {
        let f = scenform::ScenarioForm {
            name: fw.name.text().to_string(),
            script_type: "lua".to_string(),
            script_path: fw.script.text().to_string(),
            users: fw.users.value() as i64,
            compose: fw.compose.value() as i64,
            send: fw.send.value() as i64,
            throttle_mode: fw.mode.active_text().unwrap_or_default().to_string(),
            tps: fw.tps.value() as i64,
            rampup_mode: fw.rampup.active_text().unwrap_or_default().to_string(),
            rampup_sec: fw.rampup_sec.value() as i64,
            every_sec: fw.every_sec.value() as i64,
            add_users: fw.add_users.value() as i64,
            run_mode: fw.runmode.active_text().unwrap_or_default().to_string(),
            run_value: fw.runval.value() as i64,
        };
        view.buffer().set_text(&scenform::schedule_preview(&f));
    }
    // 控件联动:任一影响计划的字段变化即刷预览
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_users = fw.users.clone();
        w_users.connect_value_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_rampup = fw.rampup.clone();
        w_rampup.connect_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_rampup_sec = fw.rampup_sec.clone();
        w_rampup_sec.connect_value_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_every_sec = fw.every_sec.clone();
        w_every_sec.connect_value_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_add_users = fw.add_users.clone();
        w_add_users.connect_value_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_runmode = fw.runmode.clone();
        w_runmode.connect_changed(move |_| update_preview(&fw, &preview_view));
    }
    {
        let fw = fw.clone();
        let preview_view = preview_view.clone();
        let w_runval = fw.runval.clone();
        w_runval.connect_value_changed(move |_| update_preview(&fw, &preview_view));
    }

    // 刷新列表(独立函数:新建后也要调)
    fn refresh_list(client: &Option<EngineClient>, table: &gtk4::Grid,
                    rows: &Rc<RefCell<Vec<(String, String)>>>,
                    selected: &Rc<RefCell<Option<String>>>) {
        // 行构造器(表头/数据行/空态共用)
        fn mk(s: &str, cls: &str) -> Label {
            let l = Label::new(Some(s));
            l.set_halign(gtk4::Align::Start);
            l.add_css_class(cls);
            l.set_margin_start(6);
            l.set_margin_top(3);
            l.set_margin_bottom(3);
            l
        }
        // 清旧行:observe_children 的 ListModel 按 n_items/item 遍历
        let children = table.observe_children();
        let n = children.n_items();
        for i in 0..n {
            if let Some(ch) = children.item(i) {
                // unparent 使其脱离 Grid(Grid 没有 remove_child API);
                // ListModel 给的是 Object——下转到 Widget 才有 unparent
                if let Some(w) = ch.downcast::<gtk4::Widget>().ok() {
                    w.unparent();
                }
            }
        }
        let items = match client {
            Some(c) => c.scenarios().unwrap_or_default(),
            None => Vec::new(),
        };
        *rows.borrow_mut() = items.clone();
        *selected.borrow_mut() = None;
        for (r, (file, title)) in items.iter().enumerate() {
            let row = r as i32 + 1;
            let kind = if file.to_lowercase().ends_with(".zip") { "zip 包" } else { "场景" };
            let c0 = mk(file, "table-cell");
            let c1 = mk(title, "table-cell");
            let c2 = mk(kind, "table-cell");
            // 整行可点:任一单元格点击都算选中该行
            let file_c = file.clone();
            let selected_c = selected.clone();
            let cells = [c0, c1, c2];
            for (ci, cell) in cells.into_iter().enumerate() {
                let fc = file_c.clone();
                let sel = selected_c.clone();
                let gesture = gtk4::GestureClick::new();
                gesture.connect_pressed(move |_, _, _, _| {
                    *sel.borrow_mut() = Some(fc.clone());
                });
                cell.add_controller(gesture);
                table.attach(&cell, ci as i32, row, 1, 1);
            }
        }
        if items.is_empty() {
            let empty = mk("(没有场景——菜单 文件→新建场景)", "table-cell");
            table.attach(&empty, 0, 1, 3, 1);
        }
    }

    // 项目下拉:填项目列表 + 选中即切换(切完刷新场景表)
    {
        let client = state.client.borrow().clone();
        let proj_combo = proj_combo.clone();
        let proj_status = proj_status.clone();
        let table = table.clone();
        let rows = rows.clone();
        let selected = selected.clone();
        let fill = {
            let client = client.clone();
            let proj_combo = proj_combo.clone();
            move || {
                proj_combo.remove_all();
                if let Some(cl) = client.as_ref() {
                    if let Ok(list) = cl.projects() {
                    let mut idx = 0u32;
                    for (name, current, n) in list {
                        proj_combo.append_text(&format!("{name}({n})"));
                        if current {
                            proj_combo.set_active(Some(idx));
                        }
                        idx += 1;
                    }
                    }
                }
            }
        };
        // 下拉选中变化 → 切项目
        proj_combo.connect_changed(move |combo| {
            let Some(name) = combo.active_text() else { return };
            let name = name.split('(').next().unwrap_or("").to_string();
            if let Some(c) = &client {
                match c.project_select(&name) {
                    Ok(()) => {
                        proj_status.set_text(&format!("当前项目: {name}"));
                        refresh_list(&client, &table, &rows, &selected);
                    }
                    Err(e) => proj_status.set_text(&format!("切换失败: {e}")),
                }
            }
        });
        let fill2 = fill.clone();
        refresh_btn.connect_clicked(move |_| fill2());
        fill();
    }
    // 项目对比:与另一项目的场景清单 + 参数差异
    {
        let client = state.client.borrow().clone();
        let proj_diff_btn = proj_diff_btn.clone();
        let proj_combo = proj_combo.clone();
        let proj_status = proj_status.clone();
        let win = win.clone();
        proj_diff_btn.connect_clicked(move |_| {
            // 当前项目 = 下拉选中;对比对象 = 输入框
            let cur = proj_combo
                .active_text()
                .map(|t| t.split('(').next().unwrap_or("").trim().to_string())
                .unwrap_or_default();
            let dlg = gtk4::Dialog::builder()
                .title(&i18n::tr("对比项目"))
                .transient_for(&win)
                .modal(true)
                .default_width(620)
                .build();
            dlg.add_button(&i18n::tr("关闭"), gtk4::ResponseType::Close);
            dlg.add_button(&i18n::tr("对比"), gtk4::ResponseType::Ok);
            let grid = gtk4::Grid::new();
            grid.set_row_spacing(8);
            grid.set_column_spacing(8);
            grid.set_margin_top(12);
            grid.set_margin_start(12);
            grid.set_margin_end(12);
            let l1 = Label::new(Some(&i18n::tr("项目甲")));
            l1.set_halign(gtk4::Align::Start);
            let e1 = gtk4::Entry::new();
            e1.set_text("default");
            let l2 = Label::new(Some(&i18n::tr("项目乙")));
            l2.set_halign(gtk4::Align::Start);
            let e2 = gtk4::Entry::new();
            e2.set_text(&cur);
            grid.attach(&l1, 0, 0, 1, 1);
            grid.attach(&e1, 1, 0, 1, 1);
            grid.attach(&l2, 0, 1, 1, 1);
            grid.attach(&e2, 1, 1, 1, 1);
            dlg.content_area().append(&grid);
            let view = TextView::new();
            view.set_monospace(true);
            view.set_editable(false);
            let scroll = ScrolledWindow::builder()
                .height_request(320)
                .child(&view)
                .build();
            dlg.content_area().append(&scroll);

            let client = client.clone();
            let proj_status = proj_status.clone();
            dlg.connect_response(move |d, resp| {
                if resp == gtk4::ResponseType::Ok {
                    let a = e1.text().trim().to_string();
                    let b = e2.text().trim().to_string();
                    if let Some(c) = &client {
                        match c.project_diff(&a, &b) {
                            Ok(txt) => view.buffer().set_text(&txt),
                            Err(e) => {
                                view.buffer()
                                    .set_text(&format!("对比失败: {e}"));
                                proj_status.set_text("对比失败");
                            }
                        }
                    }
                } else {
                    d.close();
                }
            });
            dlg.present();
        });
    }
    // 参数模板:抽取当前项目的骨架 / 套用模板到当前项目
    {
        let client = state.client.borrow().clone();
        let proj_tpl_btn = proj_tpl_btn.clone();
        let proj_status = proj_status.clone();
        let table = table.clone();
        let rows = rows.clone();
        let selected = selected.clone();
        let win = win.clone();
        proj_tpl_btn.connect_clicked(move |_| {
            let dlg = gtk4::Dialog::builder()
                .title(&i18n::tr("参数模板"))
                .transient_for(&win)
                .modal(true)
                .default_width(560)
                .build();
            dlg.add_button(&i18n::tr("关闭"), gtk4::ResponseType::Close);
            let view = TextView::new();
            view.set_monospace(true);
            view.set_editable(false);
            // 初始显示当前模板
            let mut text = String::new();
            if let Some(c) = &client {
                match c.template() {
                    Ok(list) if !list.is_empty() => {
                        text.push_str("当前模板:\n");
                        for (k, v) in list {
                            if !v.trim().is_empty() {
                                text.push_str(&format!("  {k}: {v}\n"));
                            }
                        }
                    }
                    Ok(_) => text.push_str("当前项目还没有模板——点\"抽取\"。\n"),
                    Err(e) => text.push_str(&format!("读取失败: {e}\n")),
                }
            }
            view.buffer().set_text(&text);
            let scroll = ScrolledWindow::builder()
                .height_request(240)
                .child(&view)
                .build();
            dlg.content_area().append(&scroll);

            // 抽取按钮:从当前项目场景抽骨架
            let btn_row = Box::new(Orientation::Horizontal, 6);
            let extract_btn = Button::with_label("抽取当前项目");
            let apply_btn = Button::with_label("套用 default 的模板");
            btn_row.append(&extract_btn);
            btn_row.append(&apply_btn);
            dlg.content_area().append(&btn_row);

            {
                let client = client.clone();
                let view = view.clone();
                let proj_status = proj_status.clone();
                extract_btn.connect_clicked(move |_| {
                    if let Some(c) = &client {
                        match c.template_extract() {
                            Ok(list) => {
                                let mut s = String::from("已抽取:\n");
                                for (k, v) in list {
                                    if !v.trim().is_empty() {
                                        s.push_str(&format!("  {k}: {v}\n"));
                                    }
                                }
                                view.buffer().set_text(&s);
                                proj_status.set_text("已抽取参数模板");
                            }
                            Err(e) => proj_status.set_text(&format!("抽取失败: {e}")),
                        }
                    }
                });
            }
            {
                let client = client.clone();
                let proj_status = proj_status.clone();
                let table = table.clone();
                let rows = rows.clone();
                let selected = selected.clone();
                apply_btn.connect_clicked(move |_| {
                    if let Some(c) = &client {
                        match c.template_apply("default") {
                            Ok(n) => {
                                proj_status.set_text(&format!(
                                    "已套用到 {n} 个场景"
                                ));
                                refresh_list(&client, &table, &rows, &selected);
                            }
                            Err(e) => proj_status.set_text(&format!("套用失败: {e}")),
                        }
                    }
                });
            }
            dlg.present();
        });
    }
    // 跨项目总览:所有项目的运行历史汇总
    {
        let client = state.client.borrow().clone();
        let proj_overview_btn = proj_overview_btn.clone();
        let win = win.clone();
        proj_overview_btn.connect_clicked(move |_| {
            let dlg = gtk4::Dialog::builder()
                .title(&i18n::tr("跨项目总览"))
                .transient_for(&win)
                .modal(true)
                .default_width(560)
                .build();
            dlg.add_button(&i18n::tr("关闭"), gtk4::ResponseType::Close);
            let view = TextView::new();
            view.set_monospace(true);
            view.set_editable(false);
            let mut text = String::new();
            if let Some(c) = &client {
                match c.project_overview() {
                    Ok((runs, scen)) => {
                        text.push_str("按场景(迭代次数 / 最近 TPS):\n");
                        for (name, n, tps) in scen {
                            text.push_str(&format!(
                                "  {name}: {n} 次  最近 TPS {tps:.1}\n"
                            ));
                        }
                        text.push_str(&format!(
                            "\n全部运行记录({} 条):\n", runs.len()
                        ));
                        for r in runs.iter().take(50) {
                            text.push_str(&format!(
                                "  {}  迭代 {}  TPS {:.1}  {}\n",
                                r.scenario, r.iterations, r.tps,
                                time_label(r.at_ms)
                            ));
                        }
                    }
                    Err(e) => text.push_str(&format!("读取失败: {e}")),
                }
            }
            view.buffer().set_text(&text);
            let scroll = ScrolledWindow::builder()
                .height_request(340)
                .child(&view)
                .build();
            dlg.content_area().append(&scroll);
            dlg.present();
        });
    }
    // 重命名当前项目 / 删除当前项目(共享状态结构体:两个闭包各克隆一次)
    {
        /// 项目行相关的共享状态(两个按钮的闭包各克隆一份 Rc)
        struct ProjOps {
            client: Option<EngineClient>,
            combo: gtk4::ComboBoxText,
            status: Label,
            table: gtk4::Grid,
            rows: Rc<RefCell<Vec<(String, String)>>>,
            selected: Rc<RefCell<Option<String>>>,
            win: ApplicationWindow,
        }
        let ops = Rc::new(ProjOps {
            client: state.client.borrow().clone(),
            combo: proj_combo.clone(),
            status: proj_status.clone(),
            table: table.clone(),
            rows: rows.clone(),
            selected: selected.clone(),
            win: win.clone(),
        });

        /// 项目下拉当前项的名字(去掉括号里的场景数)
        fn current_project(combo: &gtk4::ComboBoxText) -> String {
            combo.active_text()
                .map(|t| t.split('(').next().unwrap_or("").trim().to_string())
                .unwrap_or_default()
        }

        /// 重建项目下拉(操作后刷新)
        fn refill_projects(combo: &gtk4::ComboBoxText, client: &Option<EngineClient>) {
            combo.remove_all();
            if let Some(c) = client {
                if let Ok(list) = c.projects() {
                    let mut idx = 0u32;
                    for (n, cur, cnt) in list {
                        combo.append_text(&format!("{n}({cnt})"));
                        if cur {
                            combo.set_active(Some(idx));
                        }
                        idx += 1;
                    }
                }
            }
        }

        // ---- 重命名 ----
        {
            let ops = ops.clone();
            proj_rename_btn.connect_clicked(move |_| {
                let old_name = current_project(&ops.combo);
                if old_name.is_empty() || old_name == "default" {
                    ops.status.set_text("default 项目不可重命名");
                    return;
                }
                let dlg = gtk4::Dialog::builder()
                    .title(&i18n::tr("重命名项目"))
                    .transient_for(&ops.win)
                    .modal(true)
                    .default_width(360)
                    .build();
                dlg.add_button(&i18n::tr("退出"), gtk4::ResponseType::Cancel);
                dlg.add_button(&i18n::tr("确定"), gtk4::ResponseType::Ok);
                let entry = gtk4::Entry::new();
                entry.set_text(&old_name);
                dlg.content_area().append(&entry);
                let ops = ops.clone();
                dlg.connect_response(move |d, resp| {
                    if resp == gtk4::ResponseType::Ok {
                        let new_name = entry.text().trim().to_string();
                        if !new_name.is_empty() {
                            if let Some(c) = &ops.client {
                                match c.project_rename(&old_name, &new_name) {
                                    Ok(()) => {
                                        ops.status.set_text(&format!(
                                            "已重命名为 {new_name}"
                                        ));
                                        refill_projects(&ops.combo, &ops.client);
                                        refresh_list(
                                            &ops.client, &ops.table, &ops.rows,
                                            &ops.selected,
                                        );
                                    }
                                    Err(e) => ops.status.set_text(&format!(
                                        "重命名失败: {e}"
                                    )),
                                }
                            }
                        }
                    }
                    d.close();
                });
                dlg.present();
            });
        }

        // ---- 删除 ----
        {
            let ops = ops.clone();
            proj_del_btn.connect_clicked(move |_| {
                let name = current_project(&ops.combo);
                if name.is_empty() || name == "default" {
                    ops.status.set_text("default 项目不可删除");
                    return;
                }
                let dlg = gtk4::Dialog::builder()
                    .title(&i18n::tr("删除项目"))
                    .transient_for(&ops.win)
                    .modal(true)
                    .default_width(360)
                    .build();
                dlg.add_button(&i18n::tr("退出"), gtk4::ResponseType::Cancel);
                dlg.add_button(&i18n::tr("删除"), gtk4::ResponseType::Ok);
                let msg = Label::new(Some(&format!(
                    "确认删除项目 {name}?\n场景与脚本会被删除,历史结果保留。"
                )));
                msg.set_margin_top(12);
                msg.set_margin_bottom(12);
                msg.set_margin_start(12);
                msg.set_margin_end(12);
                dlg.content_area().append(&msg);
                let ops = ops.clone();
                dlg.connect_response(move |d, resp| {
                    if resp == gtk4::ResponseType::Ok {
                        if let Some(c) = &ops.client {
                            match c.project_delete(&name) {
                                Ok(()) => {
                                    ops.status.set_text(&format!("已删除 {name}"));
                                    refill_projects(&ops.combo, &ops.client);
                                    refresh_list(
                                        &ops.client, &ops.table, &ops.rows,
                                        &ops.selected,
                                    );
                                }
                                Err(e) => ops.status.set_text(&format!(
                                    "删除失败: {e}"
                                )),
                            }
                        }
                    }
                    d.close();
                });
                dlg.present();
            });
        }
    }
    // 复制选中场景到当前项目(从 default 项目复制——跨项目改参数
    // 是常见用法:复制一份改参数,而不是从零写)
    {
        let client = state.client.borrow().clone();
        let selected = selected.clone();
        let proj_status = proj_status.clone();
        let table = table.clone();
        let rows = rows.clone();
        proj_copy_btn.connect_clicked(move |_| {
            let Some(file) = selected.borrow().clone() else {
                proj_status.set_text("先在下方选中一个场景");
                return;
            };
            let Some(c) = client.clone() else {
                proj_status.set_text("未连接引擎");
                return;
            };
            // 源项目 = 场景所在项目(列表项带来源信息时更准;这里用 default)
            match c.project_copy("default", &file) {
                Ok(list) => {
                    proj_status.set_text(&format!(
                        "已复制 {} 个文件到当前项目", list.len()
                    ));
                    refresh_list(&client, &table, &rows, &selected);
                }
                Err(e) => proj_status.set_text(&format!("复制失败: {e}")),
            }
        });
    }
    // 新建项目:输入名字 → 切过去
    {
        let client = state.client.borrow().clone();
        let proj_status = proj_status.clone();
        let proj_combo = proj_combo.clone();
        let table = table.clone();
        let rows = rows.clone();
        let selected = selected.clone();
        let win = win.clone();
        proj_new_btn.connect_clicked(move |_| {
            // 带名字的新建对话框——项目名是要长期用的标识
            // (时间戳名 proj-1737… 没法用)
            let dlg = gtk4::Dialog::builder()
                .title(&i18n::tr("新建项目"))
                .transient_for(&win)
                .modal(true)
                .default_width(380)
                .build();
            dlg.add_button(&i18n::tr("退出"), gtk4::ResponseType::Cancel);
            dlg.add_button(&i18n::tr("创建"), gtk4::ResponseType::Ok);
            let grid = gtk4::Grid::new();
            grid.set_row_spacing(8);
            grid.set_column_spacing(8);
            grid.set_margin_top(12);
            grid.set_margin_start(12);
            grid.set_margin_end(12);
            grid.set_margin_bottom(8);
            let l = Label::new(Some(&i18n::tr("项目名称")));
            l.set_halign(gtk4::Align::Start);
            let entry = gtk4::Entry::new();
            entry.set_text("project-");
            grid.attach(&l, 0, 0, 1, 1);
            grid.attach(&entry, 1, 0, 1, 1);
            dlg.content_area().append(&grid);

            let client = client.clone();
            let proj_status = proj_status.clone();
            let proj_combo = proj_combo.clone();
            let table = table.clone();
            let rows = rows.clone();
            let selected = selected.clone();
            dlg.connect_response(move |d, resp| {
                if resp != gtk4::ResponseType::Ok {
                    d.close();
                    return;
                }
                let name = entry.text().trim().to_string();
                if name.is_empty() {
                    d.close();
                    return;
                }
                if let Some(c) = &client {
                    match c.project_select(&name) {
                        Ok(()) => {
                            proj_status.set_text(&format!("已新建并切到: {name}"));
                            proj_combo.remove_all();
                            if let Ok(list) = c.projects() {
                                let mut idx = 0u32;
                                for (n, cur, cnt) in list {
                                    proj_combo.append_text(&format!("{n}({cnt})"));
                                    if cur {
                                        proj_combo.set_active(Some(idx));
                                    }
                                    idx += 1;
                                }
                            }
                            refresh_list(&client, &table, &rows, &selected);
                        }
                        Err(e) => proj_status.set_text(&format!("新建失败: {e}")),
                    }
                }
                d.close();
            });
            dlg.present();
        });
    }

    // 刷新按钮
    {
        let client = state.client.borrow().clone();
        let table = table.clone();
        let rows = rows.clone();
        let selected = selected.clone();
        refresh_btn.connect_clicked(move |_| {
            refresh_list(&client, &table, &rows, &selected);
        });
    }
    // 新建按钮 → 向导(用户主线第一公里:名称/目标URL/用户/时长一屏
    // 填完,生成场景+脚本并自动填充表单——不再让用户去改脚本代码)
    {
        let client = state.client.borrow().clone();
        let editor_label = editor_label.clone();
        let table = table.clone();
        let rows = rows.clone();
        let selected = selected.clone();
        let scenario = state.scenario.clone();
        let script_type = state.script_type.clone();
        let original_raw = state.original_raw.clone();
        let fw = fw.clone();
        let editor = editor.clone();
        let state_sp = state.script_path.clone();
        let state_sp2 = state_sp.clone();
        let win = win.clone();
        new_btn.connect_clicked(move |_| {
            let Some(c) = &client else {
                editor_label.set_text(&i18n::tr("未连接引擎"));
                return;
            };
            let dlg = gtk4::Dialog::builder()
                .title(&i18n::tr("新建场景"))
                .transient_for(&win)
                .modal(true)
                .default_width(460)
                .build();
            dlg.add_button(&i18n::tr("退出"), gtk4::ResponseType::Cancel);
            dlg.add_button(&i18n::tr("保存并启动"), gtk4::ResponseType::Ok);
            let grid = gtk4::Grid::new();
            grid.set_row_spacing(8);
            grid.set_column_spacing(8);
            grid.set_margin_top(12);
            grid.set_margin_start(12);
            grid.set_margin_end(12);
            grid.set_margin_bottom(8);
            let mk_l = |s: &str| {
                let l = Label::new(Some(s));
                l.set_halign(gtk4::Align::Start);
                l
            };
            let w_name = gtk4::Entry::new();
            w_name.set_text(&format!("scene-{}", stamp()));
            let w_url = gtk4::Entry::new();
            w_url.set_text("http://127.0.0.1:18080");
            let w_users = SpinButton::with_range(1.0, 10000.0, 1.0);
            w_users.set_value(10.0);
            let w_secs = SpinButton::with_range(1.0, 86400.0, 1.0);
            w_secs.set_value(30.0);
            // 裸 attach 走 Widget 泛型约束(Entry/SpinButton 均满足)
            macro_rules! put_w {
                ($r:expr, $label:expr, $w:expr) => {{
                    let l = mk_l($label);
                    grid.attach(&l, 0, $r, 1, 1);
                    grid.attach(&$w, 1, $r, 1, 1);
                }};
            }
            put_w!(0, &i18n::tr("场景名称"), w_name);
            put_w!(1, "目标 URL", w_url);
            put_w!(2, &i18n::tr("用户数"), w_users);
            put_w!(3, &i18n::tr("时长(秒)/迭代数"), w_secs);
            dlg.content_area().append(&grid);

            let client = client.clone();
            let editor_label = editor_label.clone();
            let table = table.clone();
            let rows = rows.clone();
            let selected = selected.clone();
            let scenario = scenario.clone();
            let script_type = script_type.clone();
            let original_raw = original_raw.clone();
            let fw = fw.clone();
            let editor = editor.clone();
            let script_path = state_sp2.clone();
            // 控件本体也要 move 进闭包(借用不满足 'static)
            let w_name = w_name.clone();
            let w_url = w_url.clone();
            let w_users = w_users.clone();
            let w_secs = w_secs.clone();
            let state_sp = state_sp2.clone();
            dlg.connect_response(move |d, resp| {
                if resp != gtk4::ResponseType::Ok {
                    d.close();
                    return;
                }
                let raw_name = w_name.text().trim().to_string();
                let target = w_url.text().trim().to_string();
                let users = w_users.value() as i64;
                let secs = w_secs.value() as i64;
                if raw_name.is_empty() || target.is_empty() {
                    editor_label.set_text("名称与目标 URL 都必填");
                    return;
                }
                let name = raw_name.trim_end_matches(".yaml").to_string();
                // **规范路径**:场景在 scenarios/、脚本在 scripts/(引擎
                // 侧列表/解析/脚本库都按这个口径;写裸名虽然也能跑,但
                // 脚本库列不到它,保存也依赖兜底解析)。
                let yaml_file = format!("scenarios/{name}.yaml");
                let lua_file = format!("scripts/{name}.lua");
                // 1) lua 脚本:目标 URL 来自用户输入(主线第一公里)
                let lua = format!(
                    "-- 由新建向导生成\nfunction init(api, ctx) end\n\nfunction action(api, ctx, iteration)\n    local res = api.http(\"检查\", {{ method = \"GET\", url = \"{target}/health\" }})\n    api.check(\"状态码200\", res.status == 200)\nend\n\nfunction end_(api, ctx) end\n");
                // 2) 场景 yaml
                let yaml = format!(
                    "name: {name}\nscript: {{type: lua, path: {lua_file}}}\npool: {{users: {users}, workers: {{compose: 2, send: 2}}}}\nthrottle: {{mode: closed}}\nrampup: {{mode: all}}\nrun: {{mode: duration, durationSec: {secs}}}\n");
                // 3) 落引擎:create 建文件 → save 覆盖为向导内容
                // (owned 克隆:闭包内借用 client 不满足 'static——实测)
                let cc = client.clone();
                if let Some(cc) = cc {
                    // 三步都要看结果——此前 let _ = 全吞,保存失败时
                    // 引擎里留的是模板而不是用户填的内容(实测静默失败)。
                    if let Err(e) = cc.scenario_create(&yaml_file) {
                        editor_label.set_text(&format!("创建场景失败: {e}"));
                    }
                    if let Err(e) = cc.scenario_save(&yaml_file, &yaml) {
                        editor_label.set_text(&format!("保存场景失败: {e}"));
                    }
                    if let Err(e) = cc.script_save(&lua_file, &lua) {
                        editor_label.set_text(&format!("保存脚本失败: {e}"));
                    }
                }
                d.close();
                // 4) 填充工作区状态与表单(与"打开"同效)
                *scenario.borrow_mut() = Some(yaml_file.clone());
                *script_type.borrow_mut() = "lua".to_string();
                *original_raw.borrow_mut() = yaml.clone();
                *state_sp.borrow_mut() = Some(lua_file.clone());
                refresh_list(&client, &table, &rows, &selected);
                *selected.borrow_mut() = Some(yaml_file.clone());
                editor.buffer().set_text(&yaml);
                fw.name.set_text(&name);
                fw.script.set_text(&lua_file);
                fw.users.set_value(users as f64);
                fw.runval.set_value(secs as f64);
                editor_label.set_text("已就绪——点保存并启动,或到场景页运行监控");
                d.close();
            });
            dlg.present();
        });
    }
    // 打开按钮:取表格选中行
    {
        let client = state.client.borrow().clone();
        let editor = editor.clone();
        let editor_label = editor_label.clone();
        let scenario = state.scenario.clone();
        let state_script_type = state.script_type.clone();
        let state_raw = state.original_raw.clone();
        let state_sp = state.script_path.clone();
        let selected = selected.clone();
        let fw = fw.clone();
        let extra_view = extra_view.clone();
        let preview_view = preview_view.clone();
        open_btn.connect_clicked(move |_| {
            let Some(file) = selected.borrow().clone() else {
                editor_label.set_text(&i18n::tr("先在左侧点选一行场景"));
                return;
            };
            if file.ends_with(".zip") {
                // zip 包:没有"原文"可编辑(读二进制会炸)——直接可启动
                editor.buffer().set_text("(zip 包——不需要编辑，直接点\"保存并启动\")");
                *scenario.borrow_mut() = Some(file.clone());
                editor_label.set_text(&format!("脚本包 — {file}"));
                return;
            }
            if let Some(c) = &client {
                match c.scenario_raw(&file) {
                    Ok(raw) => {
                        editor.buffer().set_text(&raw);
                        *scenario.borrow_mut() = Some(file.clone());
                        editor_label.set_text(&format!("场景内容 — {file}"));
                        // 表单填充(解析不了的用缺省兜底,高级视图看原文)
                        *state_raw.borrow_mut() = raw.clone();
                        let f = scenform::parse(&raw);
                        fw.name.set_text(&f.name);
                        fw.script.set_text(&f.script_path);
                        *state_script_type.borrow_mut() = f.script_type.clone();
                        fw.users.set_value(f.users as f64);
                        fw.compose.set_value(f.compose as f64);
                        fw.send.set_value(f.send as f64);
                        fw.mode.set_active(Some(
                            match f.throttle_mode.as_str() {
                                "fixed" => 1,
                                "open" => 2,
                                _ => 0,
                            },
                        ));
                        fw.tps.set_value(f.tps as f64);
                        fw.rampup.set_active(Some(
                            match f.rampup_mode.as_str() {
                                "rampup" => 1,
                                "step" => 2,
                                _ => 0,
                            },
                        ));
                        fw.runmode.set_active(Some(
                            if f.run_mode == "iterations" { 1 } else { 0 },
                        ));
                        fw.runval.set_value(f.run_value as f64);
                        // **高级配置回填**(params/sinks/sla):不回填的话
                        // 打开后该区是空的,用户一按"保存(表单)"就把这三段
                        // 清空了——保存闭包读的就是 extra_view。
                        extra_view.buffer()
                            .set_text(&scenform::extra_sections(&raw));
                        // 表单回填后立刻出一次计划预览
                        update_preview(&fw, &preview_view);
                        // 脚本编辑已迁至"脚本"页:这里只登记 script.path,
                        // 脚本页的"载入"按钮按它从引擎拉取
                        if let Some(sp) = find_script_path(&raw) {
                            *state_sp.borrow_mut() = Some(sp.clone());
                        }
                    }
                    Err(e) => editor_label.set_text(&format!("读取失败: {e}")),
                }
            }
        });
    }
    // 删除按钮:确认对话框(破坏性)→ 删除 → 刷新表格
    {
        let client = state.client.borrow().clone();
        let selected = selected.clone();
        let table = table.clone();
        let rows = rows.clone();
        let scenario = state.scenario.clone();
        let editor_label = editor_label.clone();
        let win = win.clone();
        delete_btn.connect_clicked(move |_| {
            let Some(file) = selected.borrow().clone() else {
                editor_label.set_text(&i18n::tr("先在左侧点选一行场景"));
                return;
            };
            // 确认对话框:删除不可逆(引擎侧直接删文件)
            let dlg = gtk4::Dialog::builder()
                .title("确认删除")
                .transient_for(&win)
                .modal(true)
                .build();
            dlg.add_button("取消", gtk4::ResponseType::Cancel);
            dlg.add_button("删除", gtk4::ResponseType::Ok);
            let msg = Label::new(Some(&format!("确认删除 {file}?此操作不可撤销。")));
            msg.set_margin_top(12);
            msg.set_margin_bottom(12);
            msg.set_margin_start(16);
            msg.set_margin_end(16);
            dlg.content_area().append(&msg);

            let client = client.clone();
            let selected = selected.clone();
            let table = table.clone();
            let rows = rows.clone();
            let scenario = scenario.clone();
            let editor_label = editor_label.clone();
            dlg.connect_response(move |d, resp| {
                if resp == gtk4::ResponseType::Ok {
                    if let Some(c) = &client {
                        match c.scenario_delete(&file) {
                            Ok(()) => {
                                // 若删的是当前打开的场景,清掉编辑状态
                                if scenario.borrow().as_deref() == Some(file.as_str()) {
                                    *scenario.borrow_mut() = None;
                                }
                                *selected.borrow_mut() = None;
                                refresh_list(&client, &table, &rows, &selected);
                                editor_label.set_text(&format!("已删除 {file}"));
                            }
                            Err(e) => editor_label.set_text(&format!("删除失败: {e}")),
                        }
                    }
                }
                d.close();
            });
            dlg.present();
        });
    }

    // 保存按钮
    {
        let client = state.client.borrow().clone();
        let editor = editor.clone();
        let editor_label = editor_label.clone();
        let scenario = state.scenario.clone();
        let state_script_type = state.script_type.clone();
        let state_raw = state.original_raw.clone();
        let fw = fw.clone();
        let extra_view = extra_view.clone();
        save_btn.connect_clicked(move |_| {
            let Some(file) = scenario.borrow().clone() else {
                editor_label.set_text(&i18n::tr("先打开一个场景"));
                return;
            };
            // 表单 → YAML(表单化设计的保存路径;YAML 视图只读)
            let f = scenform::ScenarioForm {
                name: fw.name.text().to_string(),
                script_type: state_script_type.borrow().clone(),
                script_path: fw.script.text().to_string(),
                users: fw.users.value() as i64,
                compose: fw.compose.value() as i64,
                send: fw.send.value() as i64,
                throttle_mode: fw.mode.active_text().unwrap_or_default().to_string(),
                tps: fw.tps.value() as i64,
                rampup_mode: fw.rampup.active_text().unwrap_or_default().to_string(),
                rampup_sec: fw.rampup_sec.value() as i64,
                every_sec: fw.every_sec.value() as i64,
                add_users: fw.add_users.value() as i64,
                run_mode: fw.runmode.active_text().unwrap_or_default().to_string(),
                run_value: fw.runval.value() as i64,
            };
            // 高级配置区(params/sinks/sla)由用户编辑,原样合入——
            // 场景设计的另一半自此可从界面完成
            let extra = buffer_text(&extra_view);
            let mut yaml = scenform::to_yaml(&f);
            if !extra.is_empty() {
                yaml.push('\n');
                yaml.push_str(&extra);
            }
            if let Some(c) = &client {
                match c.scenario_save(&file, &yaml) {
                    Ok(()) => {
                        editor.buffer().set_text(&yaml);
                        editor_label.set_text(&format!("已保存(表单) {file}"));
                    }
                    Err(e) => editor_label.set_text(&format!("保存失败: {e}")),
                }
            }
        });
    }
    // 保存并启动:先保存再 run/start(不然跑的是旧内容)
    {
        let client = state.client.borrow().clone();
        let editor_label = editor_label.clone();
        let scenario = state.scenario.clone();
        let state_script_type = state.script_type.clone();
        let state_raw = state.original_raw.clone();
        let stack_h = state.stack.clone();
        let fw = fw.clone();
        let extra_view = extra_view.clone();
        start_btn.connect_clicked(move |_| {
            let Some(file) = scenario.borrow().clone() else {
                editor_label.set_text(&i18n::tr("先打开一个场景"));
                return;
            };
            if let Some(c) = &client {
                // zip 包没有表单可存,跳过保存直接启动
                if !file.ends_with(".zip") {
                    let f = scenform::ScenarioForm {
                        name: fw.name.text().to_string(),
                        script_type: state_script_type.borrow().clone(),
                        script_path: fw.script.text().to_string(),
                        users: fw.users.value() as i64,
                        compose: fw.compose.value() as i64,
                        send: fw.send.value() as i64,
                        throttle_mode: fw.mode.active_text().unwrap_or_default().to_string(),
                        tps: fw.tps.value() as i64,
                        rampup_mode: fw.rampup.active_text().unwrap_or_default().to_string(),
                        rampup_sec: fw.rampup_sec.value() as i64,
                        every_sec: fw.every_sec.value() as i64,
                        add_users: fw.add_users.value() as i64,
                        run_mode: fw.runmode.active_text().unwrap_or_default().to_string(),
                        run_value: fw.runval.value() as i64,
                    };
                    // 高级配置区(params/sinks/sla)由用户编辑,原样合入——
            // 场景设计的另一半自此可从界面完成
            let extra = buffer_text(&extra_view);
            let mut yaml = scenform::to_yaml(&f);
            if !extra.is_empty() {
                yaml.push('\n');
                yaml.push_str(&extra);
            }
                    if let Err(e) = c.scenario_save(&file, &yaml) {
                        editor_label.set_text(&format!("启动前保存失败: {e}"));
                        return;
                    }
                }
                match c.run_start(&file) {
                    Ok(()) => {
                        // 主线不留断点:启动成功自动切到场景页运行监控
                        if let Some(s) = &*stack_h.borrow() {
                            s.set_visible_child_name("scene");
                        }
                        editor_label.set_text(&format!("已启动 {file}——已切到场景页"));
                    }
                    Err(e) => editor_label.set_text(&format!("启动失败: {e}")),
                }
            }
        });
    }


    // 首次进页面自动刷新
    refresh_list(&state.client.borrow().clone(), &table, &rows, &selected);
    root
}

// ---- 运行页 ----

fn build_run_page_with_refresh(
    state: &Rc<AppState>,
    results_refresh: Button,
) -> gtk4::Box {
    // LR Controller 运行视图布局:**左 Vuser 状态数字墙**(大号数字竖排,
    // 最抢眼的面板)+ 右侧(控制条/2×2 曲线/关键数字/事务表)。
    let root = Box::new(Orientation::Horizontal, 10);
    root.set_margin_top(8);
    root.set_margin_start(8);
    root.set_margin_end(8);

    // ---- Vuser 状态数字墙(左) ----
    struct VuserSlot {
        cap: Label,
        num: Label,
    }
    let mk_slot = |cap: &str, color: &str| -> VuserSlot {
        let c = Label::new(Some(cap));
        c.set_halign(gtk4::Align::Center);
        c.add_css_class("vuser-cap");
        let n = Label::new(Some("0"));
        n.set_halign(gtk4::Align::Center);
        n.add_css_class("vuser-num");
        if !color.is_empty() {
            n.add_css_class(color);
        }
        VuserSlot { cap: c, num: n }
    };
    let vw_box = Box::new(Orientation::Vertical, 2);
    vw_box.set_width_request(150);
    let wall_title = Label::new(Some(&i18n::tr("虚拟用户状态")));
    wall_title.set_halign(gtk4::Align::Center);
    wall_title.add_css_class("vuser-title");
    vw_box.append(&wall_title);
    // 标签文本在 mk_slot 内已设——vec 只留槽本体(避免临时 String 悬垂)
    let slots: Vec<VuserSlot> = vec![
        mk_slot(&i18n::tr("总数"), ""),
        mk_slot(&i18n::tr("运行中"), "vuser-run"),
        mk_slot(&i18n::tr("已结束"), "vuser-done"),
        mk_slot(&i18n::tr("初始化失败"), "vuser-fail"),
    ];
    for slot in &slots {
        vw_box.append(&slot.cap);
        vw_box.append(&slot.num);
    }
    root.append(&vw_box);
    // 槽句柄收进 Rc(2s 快照循环更新)
    let wall = Rc::new((
        slots[0].num.clone(),
        slots[1].num.clone(),
        slots[2].num.clone(),
        slots[3].num.clone(),
    ));

    // ---- 右侧:控制条 + 曲线 + 事务表 ----
    let right = Box::new(Orientation::Vertical, 8);
    right.set_vexpand(true);

    let btn_row = Box::new(Orientation::Horizontal, 6);
    // Start/Stop 成对(LR Run 视图):启动走"当前在脚本页打开的场景"
    let start_run_btn = Button::with_label(&i18n::tr("启动压测"));
    start_run_btn.add_css_class("suggested-action");
    let stop_btn = Button::with_label(&i18n::tr("停止压测"));
    let status = Label::new(Some("实时曲线(SSE,每秒一帧)"));
    status.set_halign(gtk4::Align::Start);
    status.set_margin_start(8);
    btn_row.append(&status);
    btn_row.append(&start_run_btn);
    btn_row.append(&stop_btn);
    right.append(&btn_row);

    // ---- 动态调整面板(LR Controller 的 Run-time 控制):改 TPS/
    // 延长/设定时长——全部走 /api/run/control(CLI 同一契约)。
    // closed 模式下 setTPS 服务端会拒,原样显示原因。
    let adj_row = Box::new(Orientation::Horizontal, 6);
    let mk_small = |s: &str| {
        let l = Label::new(Some(s));
        l.set_halign(gtk4::Align::Start);
        l.add_css_class("vuser-cap");
        l
    };
    let tps_in = gtk4::SpinButton::with_range(1.0, 100000.0, 1.0);
    let tps_btn = Button::with_label("应用 TPS");
    adj_row.append(&mk_small("TPS"));
    adj_row.append(&tps_in);
    adj_row.append(&tps_btn);
    let ext_in = gtk4::SpinButton::with_range(-3600.0, 3600.0, 1.0);
    ext_in.set_value(60.0);
    let ext_btn = Button::with_label("延长(秒)");
    adj_row.append(&mk_small("延长(秒)"));
    adj_row.append(&ext_in);
    adj_row.append(&ext_btn);
    let dur_in = gtk4::SpinButton::with_range(1.0, 86400.0, 1.0);
    let dur_btn = Button::with_label("设为总时长");
    adj_row.append(&mk_small("总时长(秒)"));
    adj_row.append(&dur_in);
    adj_row.append(&dur_btn);
    // 控制动作(共用一个发送闭包形状):action+seconds → /api/run/control
    // (adj_row 的挂载在三个按钮闭包之后——只挂一次,双 append 会触发
    // GTK "gtk_box_append: assertion 失败")
    let send_control = |st: &Rc<AppState>, status: &Label,
                        action: &str, seconds: i64| {
        let Some(c) = &*st.client.borrow() else {
            status.set_text(&i18n::tr("未连接引擎"));
            return;
        };
        let body = serde_json::json!({ "action": action, "seconds": seconds });
        match c.post("/api/run/control", &body.to_string()) {
            Ok(_) => status.set_text(&format!("已生效: {action} {seconds}")),
            Err(e) => status.set_text(&format!("被拒: {e}")),
        }
    };
    {
        let st = state.clone();
        let status = status.clone();
        let tps_in = tps_in.clone();
        tps_btn.connect_clicked(move |_| {
            send_control(&st, &status, "setTPS", tps_in.value() as i64);
        });
    }
    {
        let st = state.clone();
        let status = status.clone();
        let ext_in = ext_in.clone();
        ext_btn.connect_clicked(move |_| {
            send_control(&st, &status, "extendSeconds", ext_in.value() as i64);
        });
    }
    {
        let st = state.clone();
        let status = status.clone();
        let dur_in = dur_in.clone();
        dur_btn.connect_clicked(move |_| {
            send_control(&st, &status, "setDurationSeconds", dur_in.value() as i64);
        });
    }
    right.append(&adj_row);
    {
        let st = state.clone();
        let status = status.clone();
        start_run_btn.connect_clicked(move |_| {
            let Some(file) = st.scenario.borrow().clone() else {
                status.set_text(&i18n::tr("先在脚本页打开一个场景(启动跑的是它)"));
                return;
            };
            if let Some(c) = &*st.client.borrow() {
                match c.run_start(&file) {
                    Ok(()) => status.set_text(&format!("已启动 {file}")),
                    Err(e) => status.set_text(&format!("启动失败: {e}")),
                }
            } else {
                status.set_text(&i18n::tr("未连接引擎"));
            }
        });
    }

    // 2×2 曲线(docs/20 §3.2):TPS(观测)/响应时间 avg/错误率/迭代累计
    let tps_chart = Rc::new(chart::LiveChart::new("TPS(观测)", 60));
    let avg_chart = Rc::new(chart::LiveChart::new("响应avg(ms)", 60));
    let err_chart = Rc::new(chart::LiveChart::new("错误率%", 60));
    let iter_chart = Rc::new(chart::LiveChart::new("迭代(累计)", 60));
    let charts = gtk4::Grid::new();
    charts.set_row_spacing(4);
    charts.set_column_spacing(8);
    charts.attach(&tps_chart.widget(), 0, 0, 1, 1);
    charts.attach(&avg_chart.widget(), 1, 0, 1, 1);
    charts.attach(&err_chart.widget(), 0, 1, 1, 1);
    charts.attach(&iter_chart.widget(), 1, 1, 1, 1);
    let charts_h = Box::new(Orientation::Horizontal, 8);
    charts_h.append(&charts);
    // 关键数字列(右侧):迭代/错误率/当前TPS/avg/p95
    let keynums = TextView::new();
    keynums.set_monospace(true);
    keynums.set_editable(false);
    keynums.set_width_request(220);
    charts_h.append(&keynums);
    right.append(&charts_h);
    root.append(&right);

    // 实时事务表(LR Controller 运行视图底部):名称/次数/avg/P95/失败
    let tx_view = TextView::new();
    tx_view.set_monospace(true);
    tx_view.set_editable(false);
    tx_view.set_height_request(110);
    let tx_scroll = ScrolledWindow::builder()
        .vexpand(false)
        .height_request(110)
        .child(&tx_view)
        .build();
    right.append(&tx_scroll);
    {
        let client = state.client.borrow().clone();
        let tx_view = tx_view.clone();
        gtk4::glib::timeout_add_local(std::time::Duration::from_secs(2), move || {
            let mut text = String::new();
            if let Some(c) = &client {
                if let Ok(v) = c.run_snapshot() {
                    // Vuser 数字墙(左栏大数字):从快照真实状态更新
                    if let Some(vs) = v.get("vuserStates").and_then(|x| x.as_object()) {
                        let g = |k: &str| vs.get(k).and_then(|x| x.as_i64()).unwrap_or(0);
                        wall.0.set_text(&g("total").to_string());
                        wall.1.set_text(&g("run").to_string());
                        wall.2.set_text(&g("done").to_string());
                        wall.3.set_text(&g("initFailed").to_string());
                    }
                    if let Some(arr) = v.get("tx").and_then(|x| x.as_array()) {
                        text.push_str(&format!(
                            "{:<14}{:>8}{:>10}{:>10}{:>8}\n",
                            "事务", "次数", "avg", "P95", "失败"
                        ));
                        for r in arr {
                            let name = r.get("name").and_then(|x| x.as_str()).unwrap_or("");
                            let count = r.get("count").and_then(|x| x.as_i64()).unwrap_or(0);
                            let avg = r.get("avgMs").and_then(|x| x.as_f64()).unwrap_or(0.0);
                            let p95 = r.get("p95Ms").and_then(|x| x.as_f64()).unwrap_or(0.0);
                            let failed = r.get("failed").and_then(|x| x.as_i64()).unwrap_or(0);
                            text.push_str(&format!(
                                "{:<14}{:>8}{:>9.1}ms{:>9.1}ms{:>8}\n",
                                name, count, avg, p95, failed
                            ));
                        }
                    }
                }
            }
            if !text.is_empty() {
                tx_view.buffer().set_text(&text);
            }
            gtk4::glib::ControlFlow::Continue
        });
    }

    // SSE 订阅线程:每帧推图 + 更新数字。GTK 控件只能主线程碰,
    // 所以帧数据走 channel,主线程的 glib timeout 每 500ms 取一次刷新。
    let (tx, rx) = std::sync::mpsc::channel::<live::LiveFrame>();
    // 帧到达时刻与"曾收到帧"标志:用于检测运行结束(帧停了)
    let last_frame_ms: Rc<RefCell<u64>> = Rc::new(RefCell::new(0));
    let run_had_frames: Rc<RefCell<bool>> = Rc::new(RefCell::new(false));
    let rx = Rc::new(RefCell::new(Some(rx)));
    {
        let client = state.client.borrow().clone();
        let tx = tx.clone();
        std::thread::spawn(move || {
            if let Some(c) = &client {
                live::subscribe(
                    &c.base,
                    |frame| {
                        let _ = tx.send(frame);
                    },
                    |e| {
                        eprintln!("SSE 断线: {e},1 秒后重连");
                        true // 自动重连
                    },
                );
            }
        });
    }

    // 主线程每 500ms 取最新帧刷图(合并积压的帧,只画最新)
    {
        let rx = rx.clone();
        let tps_chart = tps_chart.clone();
        let avg_chart = avg_chart.clone();
        let err_chart = err_chart.clone();
        let iter_chart = iter_chart.clone();
        let keynums = keynums.clone();
        let results_refresh = results_refresh.clone();
        gtk4::glib::timeout_add_local(std::time::Duration::from_millis(500), move || {
            let mut latest = None;
            if let Some(rx) = rx.borrow_mut().as_ref() {
                while let Ok(frame) = rx.try_recv() {
                    latest = Some(frame);
                }
            }
            if let Some(f) = latest {
                tps_chart.push(f.tps as f64);
                avg_chart.push(f.avg_ms);
                err_chart.push(f.error_rate * 100.0);
                iter_chart.push(f.iterations as f64);
                keynums.buffer().set_text(&format!(
                    "迭代   {}\n错误率 {:.2}%\nTPS(观测) {}\navg  {:.1} ms\np95  {:.1} ms\n并发 {}",
                    f.iterations,
                    f.error_rate * 100.0,
                    f.tps,
                    f.avg_ms,
                    f.p95_ms,
                    f.vusers
                ));
                *last_frame_ms.borrow_mut() = now_ms();
                *run_had_frames.borrow_mut() = true;
            } else if run_had_frames.borrow().clone()
                    && now_ms() - *last_frame_ms.borrow() > 3000 {
                // 帧停了 3 秒 = 运行结束:拉终局报告刷新结果页,
                // 并把提示切到"已结束"(用户不用手动切页刷新)。
                *run_had_frames.borrow_mut() = false;
                results_refresh.emit_clicked();
                keynums.buffer().set_text(&i18n::tr("运行已结束——切到\"结果\"页看报告"));
            }
            gtk4::glib::ControlFlow::Continue
        });
    }

    // 停止按钮:发 stop(SSE 流会自然因运行结束而静默,订阅保持)
    {
        let client = state.client.borrow().clone();
        let keynums = keynums.clone();
        stop_btn.connect_clicked(move |btn| {
            if let Some(c) = &client {
                match c.run_stop() {
                    Ok(()) => btn.set_label("已发送停止"),
                    Err(e) => keynums.buffer().set_text(&format!("停止失败: {e}")),
                }
            }
        });
    }

    root
}

// ---- 结果页 ----

// ---- 执行机页(LR 的 Load Generators 管理) ----

/// Controller 地址:环境变量缺省,页面可改(运行时生效)。
fn controller_base_default() -> String {
    std::env::var("HERMITIX_CONTROLLER")
        .unwrap_or_else(|_| "http://127.0.0.1:8080".to_string())
}

fn build_agents_page(state: &Rc<AppState>) -> gtk4::Box {
    let root = Box::new(Orientation::Vertical, 8);
    root.set_margin_top(8);
    root.set_margin_start(8);
    root.set_margin_end(8);

    // Controller 地址行
    let addr_row = Box::new(Orientation::Horizontal, 6);
    addr_row.append(&mk_label("Controller 地址"));
    let addr = gtk4::Entry::new();
    addr.set_text(&controller_base_default());
    addr.set_width_request(320);
    addr_row.append(&addr);
    let apply_btn = Button::with_label(&i18n::tr("应用"));
    addr_row.append(&apply_btn);
    let refresh_btn = Button::with_label(&i18n::tr("刷新列表"));
    addr_row.append(&refresh_btn);
    let hint = Label::new(Some(
        "流程:①填 Controller 地址 → ②在负载机跑 agent.ps1(下有复制按钮)\n→ ③下方列表 Ready → ④分发当前场景 → ⑤看汇聚报表",
    ));
    hint.add_css_class("vuser-cap");
    hint.set_halign(gtk4::Align::Start);
    addr_row.append(&hint);
    root.append(&addr_row);

    // 代理表格(与设计页同款:表头+行,可清重建)
    let table = gtk4::Grid::new();
    table.set_row_spacing(2);
    table.set_column_spacing(14);
    let head = |s: &str, col: i32| {
        let l = Label::new(Some(s));
        l.set_halign(gtk4::Align::Start);
        l.add_css_class("table-header");
        l.set_margin_start(6);
        table.attach(&l, col, 0, 1, 1);
    };
    head(&i18n::tr("代理 ID"), 0);
    head(&i18n::tr("CPU 核"), 1);
    head(&i18n::tr("在途用户"), 2);
    head(&i18n::tr("最后心跳"), 3);
    let tscroll = ScrolledWindow::builder().vexpand(true).child(&table).build();
    root.append(&tscroll);

    // 分布式运行(执行机页的下半部):分发当前场景 + 看汇聚报表
    let dist_row = Box::new(Orientation::Horizontal, 6);
    let dist_btn = Button::with_label(&i18n::tr("④分发当前场景"));
    dist_btn.add_css_class("suggested-action");
    let copy_cmd_btn = Button::with_label(&i18n::tr("②复制执行机命令"));
    let report_btn = Button::with_label(&i18n::tr("⑤查看汇聚报表"));
    let dist_status = Label::new(Some("先在脚本页打开场景(users 取场景配置)"));
    dist_status.set_halign(gtk4::Align::Start);
    dist_row.append(&copy_cmd_btn);
    dist_row.append(&dist_btn);
    dist_row.append(&report_btn);
    dist_row.append(&dist_status);
    root.append(&dist_row);

    let report_view = TextView::new();
    report_view.set_monospace(true);
    report_view.set_editable(false);
    let report_scroll = ScrolledWindow::builder()
        .height_request(140)
        .vexpand(false)
        .child(&report_view)
        .build();
    root.append(&report_scroll);
    let do_refresh = {
        let addr = addr.clone();
        let table = table.clone();
        move || {
            // 清行(表头保留)
            let children = table.observe_children();
            let n = children.n_items();
            for i in 0..n {
                if let Some(ch) = children.item(i) {
                    if let Some(w) = ch.downcast::<gtk4::Widget>().ok() {
                        w.unparent();
                    }
                }
            }
            let mk = |s: &str, cls: &str| {
                let l = Label::new(Some(s));
                l.set_halign(gtk4::Align::Start);
                l.add_css_class(cls);
                l.set_margin_start(6);
                l.set_margin_top(3);
                l.set_margin_bottom(3);
                l
            };
            match engine::controller_agents(&addr.text().trim()) {
                Ok(rows) => {
                    for (r, a) in rows.iter().enumerate() {
                        let row = r as i32 + 1;
                        let ago = (now_ms() as i64 - a.last_seen_ms) / 1000;
                        let cells = [
                            mk(&a.id, "table-cell"),
                            mk(&a.cpus.to_string(), "table-cell"),
                            mk(&a.in_flight.to_string(), "table-cell"),
                            mk(&format!("{ago} 秒前"), "table-cell"),
                        ];
                        for (ci, cell) in cells.into_iter().enumerate() {
                            table.attach(&cell, ci as i32, row, 1, 1);
                        }
                    }
                    if rows.is_empty() {
                        let empty = mk(
                            "(没有执行机注册——在负载机上跑 agent.ps1)",
                            "table-cell",
                        );
                        table.attach(&empty, 0, 1, 4, 1);
                    }
                }
                Err(e) => {
                    let err = mk(&format!("读取失败: {e}"), "table-cell");
                    table.attach(&err, 0, 1, 4, 1);
                }
            }
        }
    };

    {
        let do_refresh = do_refresh.clone();
        apply_btn.connect_clicked(move |_| do_refresh());
    }
    {
        let do_refresh = do_refresh.clone();
        refresh_btn.connect_clicked(move |_| do_refresh());
    }
    // ④ 分发:当前场景原文 + 场景里的 users → Controller start
    {
        let st = state.clone();
        let addr = addr.clone();
        let dist_status = dist_status.clone();
        let report_view = report_view.clone();
        dist_btn.connect_clicked(move |_| {
            let raw = st.original_raw.borrow().clone();
            if raw.is_empty() {
                dist_status.set_text("先在脚本页打开一个场景");
                return;
            }
            let users = scenform::parse(&raw).users;
            let base = addr.text().trim().to_string();
            match engine::controller_start(&base, &raw, users) {
                Ok(resp) => {
                    dist_status.set_text(&format!(
                        "已分发(users={users})——汇聚报表将自动刷新"
                    ));
                    let _ = resp;
                    // 分发后自动轮询汇聚报表:跑完(文本含"压测结束")
                    // 渲染并停止;最多 10 分钟防挂。
                    let addr = addr.clone();
                    let report_view = report_view.clone();
                    let ticks = Rc::new(RefCell::new(0));
                    let ticks = ticks.clone();
                    gtk4::glib::timeout_add_local(std::time::Duration::from_secs(5), move || {
                        *ticks.borrow_mut() += 1;
                        if *ticks.borrow() > 120 {
                            return gtk4::glib::ControlFlow::Break;
                        }
                        match engine::controller_report_at(&addr.text().trim()) {
                            Ok(text) => {
                                let done = text.contains("压测结束");
                                report_view.buffer().set_text(&text);
                                if done {
                                    return gtk4::glib::ControlFlow::Break;
                                }
                            }
                            Err(_) => { } // Controller 忙/无数据:下个周期再看
                        }
                        gtk4::glib::ControlFlow::Continue
                    });
                }
                Err(e) => dist_status.set_text(&format!("分发失败: {e}")),
            }
        });
    }
    // ② 复制执行机命令:agent.ps1 -Controller <addr>(粘到负载机执行)
    {
        let addr = addr.clone();
        copy_cmd_btn.connect_clicked(move |_| {
            let cmd = format!(
                "powershell -ExecutionPolicy Bypass -File agent.ps1 -Controller {}",
                addr.text().trim()
            );
            let display = gtk4::gdk::Display::default();
            if let Some(d) = display {
                d.clipboard().set_text(&cmd);
                let _ = cmd;
            }
        });
    }
    // 查看汇聚报表
    {
        let addr = addr.clone();
        let report_view = report_view.clone();
        report_btn.connect_clicked(move |_| {
            match engine::controller_report_at(&addr.text().trim()) {
                Ok(text) => report_view.buffer().set_text(&text),
                Err(e) => report_view.buffer().set_text(&format!("汇总失败: {e}")),
            }
        });
    }

    // 首次 + 5 秒自动刷新(心跳可见性)
    do_refresh();
    {
        let do_refresh = do_refresh.clone();
        gtk4::glib::timeout_add_local(std::time::Duration::from_secs(5), move || {
            do_refresh();
            gtk4::glib::ControlFlow::Continue
        });
    }
    root
}

/// 取 TextView 光标所在的那一行文本。
///
/// **不要在 Rust 字符串上用 iter 的 offset 切片**——`TextIter::offset()`
/// 是字符偏移,当字节索引用会切坏中文(实测 panic:
/// "end byte index 14 is not a char boundary; it is inside 空")。
/// 正确做法是让 GTK 自己按 iter 切 buffer。
fn line_at_cursor(buf: &gtk4::TextBuffer) -> String {
    let mark = buf.get_insert();
    let iter = buf.iter_at_mark(&mark);
    // 行首 = 当前 iter 反向到行首
    let mut line_start = buf.iter_at_mark(&mark);
    line_start.backward_line();
    buf.text(&line_start, &iter, false).to_string()
}

/// 把分析表格填进 Grid(每张表:标题行 + 表头 + 数据行)。
fn fill_analysis_tables(grid: &gtk4::Grid, report: &Value) {
    for (ti, t) in analysis::tables(report).into_iter().enumerate() {
        let base = (ti as i32) * 100;
        let title = Label::new(Some(&t.title));
        title.set_halign(gtk4::Align::Start);
        title.add_css_class("table-header");
        grid.attach(&title, 0, base, t.headers.len() as i32, 1);
        for (ci, h) in t.headers.iter().enumerate() {
            let l = Label::new(Some(h));
            l.set_halign(gtk4::Align::Start);
            l.add_css_class("table-header");
            grid.attach(&l, ci as i32, base + 1, 1, 1);
        }
        for (ri, r) in t.rows.iter().enumerate() {
            for (ci, v) in r.iter().enumerate() {
                let l = Label::new(Some(v));
                l.set_halign(gtk4::Align::Start);
                l.add_css_class("table-cell");
                grid.attach(&l, ci as i32, base + 2 + ri as i32, 1, 1);
            }
        }
    }
}

/// 清空 Grid 的所有子控件(保留网格本身)。
fn clear_grid(grid: &gtk4::Grid) {
    let children = grid.observe_children();
    let n = children.n_items();
    for i in 0..n {
        if let Some(ch) = children.item(i) {
            if let Some(w) = ch.downcast::<gtk4::Widget>().ok() {
                w.unparent();
            }
        }
    }
}

/// epoch 毫秒 → 短时刻标签(历史表用)。
fn time_label(ms: i64) -> String {
    let secs = ms / 1000;
    let days = secs / 86400;
    let rem = secs % 86400;
    format!(
        "d{}-{:02}:{:02}:{:02}",
        days,
        rem / 3600,
        (rem % 3600) / 60,
        rem % 60
    )
}

/// 历史表 + 历次迭代趋势(同场景按时间正序画曲线)。
///
/// 点击某一行 → 回看那次迭代的完整报告(写到 report_pane)。
fn render_history(
    client: &Option<EngineClient>,
    grid: &gtk4::Grid,
    trend_tps: &chart::LiveChart,
    trend_iter: &chart::LiveChart,
    report_pane: Option<&TextView>,
    all_projects: bool,
    baseline: Option<String>,
    baseline_set: Rc<RefCell<Option<String>>>,
) {
    let cell = |s: &str, header: bool| {
        let l = Label::new(Some(s));
        l.set_halign(gtk4::Align::Start);
        l.add_css_class(if header { "table-header" } else { "table-cell" });
        l.set_margin_start(6);
        l
    };
    for (c, h) in [
        (0, "场景"), (1, "时刻"), (2, "迭代"), (3, "TPS"), (4, "耗时(s)"),
        (5, "基线"),
    ] {
        let l = cell(h, true);
        grid.attach(&l, c, 0, 1, 1);
    }
    let Some(c) = client else { return };
    let Ok(rows) = c.history_scoped(all_projects) else { return };
    let mut groups: std::collections::HashMap<String, Vec<&engine::HistoryRow>> =
        std::collections::HashMap::new();
    for r in &rows {
        groups.entry(r.scenario.clone()).or_default().push(r);
    }
    let main_scenario = groups
        .iter()
        .max_by_key(|(_, v)| v.len())
        .map(|(k, _)| k.clone());
    for (i, r) in rows.iter().enumerate() {
        let row = (i + 1) as i32;
        let ts = if r.at_ms > 0 { time_label(r.at_ms) } else { "-".into() };
        // 基线列:标出当前选定的对比基准
        let is_baseline = baseline.as_deref() == Some(r.artifact.as_str());
        let cells = [
            cell(&r.scenario, false),
            cell(&ts, false),
            cell(&r.iterations.to_string(), false),
            cell(&format!("{:.1}", r.tps), false),
            cell(&format!("{:.1}", r.elapsed_sec), false),
            cell(if is_baseline { "●" } else { "" }, false),
        ];
        for (ci, cl) in cells.iter().enumerate() {
            grid.attach(cl, ci as i32, row, 1, 1);
        }
        // **双击该行 → 设为对比基线**(跟三周前那版比,不只是上一次)
        {
            let artifact = r.artifact.clone();
            let baseline_set = baseline_set.clone();
            let gesture = gtk4::GestureClick::new();
            gesture.set_button(1);
            gesture.connect_pressed(move |g, n, x, y| {
                if n == 2 {
                    // 双击:设基线(下一次渲染会带上 ● 标记)
                    *baseline_set.borrow_mut() = Some(artifact.clone());
                }
            });
            cells[0].add_controller(gesture);
        }
        // 点击该行 → 回看那次运行的完整报告
        if let Some(pane) = report_pane {
            let cl = client.clone();
            let artifact = r.artifact.clone();
            let pane = pane.clone();
            let gesture = gtk4::GestureClick::new();
            gesture.connect_pressed(move |_, _, _, _| {
                // client 是 Option——点时再解包(此刻可能刚断开)
                let Some(cl) = cl.clone() else {
                    pane.buffer().set_text("未连接引擎");
                    return;
                };
                match cl.history_detail(&artifact) {
                    Ok(summary) => {
                        let pretty = pretty_summary(&summary);
                        pane.buffer().set_text(&format!(
                            "—— 回看历史运行 ——\n{pretty}"
                        ));
                    }
                    Err(e) => pane.buffer().set_text(&format!("回看失败: {e}")),
                }
            });
            cells[0].add_controller(gesture);
        }
    }
    if let Some(name) = main_scenario {
        if let Some(list) = groups.get(&name) {
            for r in list.iter().rev() {
                trend_tps.push(r.tps);
                trend_iter.push(r.iterations as f64);
            }
        }
    }
}

/// 历史快照 → 可读摘要(回看用)。
fn pretty_summary(json: &str) -> String {
    let Ok(v) = serde_json::from_str::<serde_json::Value>(json) else {
        return json.to_string();
    };
    let mut s = String::new();
    let scen = v.get("scenario").and_then(|x| x.as_str()).unwrap_or("");
    let tps = v.get("tps").and_then(|x| x.as_f64()).unwrap_or(0.0);
    let el = v.get("elapsedSec").and_then(|x| x.as_f64()).unwrap_or(0.0);
    s.push_str(&format!("场景 {scen}  TPS {tps:.1}  时长 {el:.1}s\n"));
    if let Some(total) = v.get("total") {
        let it = total.get("iterations").and_then(|x| x.as_i64()).unwrap_or(0);
        s.push_str(&format!("迭代 {it}\n"));
        if let Some(errs) = total.get("errors").and_then(|x| x.as_object()) {
            let mut parts: Vec<String> = Vec::new();
            for (k, val) in errs {
                let n = val.as_i64().unwrap_or(0);
                if n > 0 && k != "ok" {
                    parts.push(format!("{k}={n}"));
                }
            }
            if !parts.is_empty() {
                s.push_str(&format!("错误 {}\n", parts.join(" ")));
            }
        }
        if let Some(txs) = total.get("tx").and_then(|x| x.as_object()) {
            s.push_str("\n事务:\n");
            for (name, st) in txs {
                let cnt = st
                    .get("latencyStat")
                    .and_then(|l| l.get("count"))
                    .and_then(|x| x.as_i64())
                    .unwrap_or(0);
                let p95 = st
                    .get("latencyStat")
                    .and_then(|l| l.get("p95Ms"))
                    .and_then(|x| x.as_f64())
                    .unwrap_or(0.0);
                s.push_str(&format!("  {name}: {cnt} 次  P95 {p95:.1}ms\n"));
            }
        }
    }
    if let Some(sla) = v.get("sla") {
        let sla_txt = match sla {
            serde_json::Value::String(x) => x.clone(),
            other => other.to_string(),
        };
        if !sla_txt.is_empty() && sla_txt != "null" {
            s.push_str(&format!("\nSLA: {sla_txt}\n"));
        }
    }
    s
}

/// Analysis 曲线:从本轮产物的 jsonl 读逐秒桶(本地模式;
/// 远程时产物在引擎机器上,跳过——文字摘要仍可用)。
fn render_analysis(
    client: &Option<EngineClient>,
    artifact_dir: &Rc<RefCell<Option<String>>>,
    a_tps: &chart::LiveChart,
    a_avg: &chart::LiveChart,
) {
    let Some(c) = client else { return };
    if c.remote {
        return;
    }
    let Some(dir) = artifact_dir.borrow().clone() else { return };
    let Ok(entries) = std::fs::read_dir(&dir) else { return };
    for e in entries.flatten() {
        let p = e.path();
        if !p.to_string_lossy().ends_with(".jsonl") {
            continue;
        }
        let Ok(text) = std::fs::read_to_string(&p) else { continue };
        for line in text.lines() {
            let Ok(b) = serde_json::from_str::<serde_json::Value>(line) else { continue };
            let iters = b.get("iterations").and_then(|x| x.as_f64()).unwrap_or(0.0);
            let (count, sum) = (
                b.get("netMs").and_then(|n| n.get("count")).and_then(|x| x.as_f64()).unwrap_or(0.0),
                b.get("netMs").and_then(|n| n.get("sumMs")).and_then(|x| x.as_f64()).unwrap_or(0.0),
            );
            a_tps.push(iters);
            a_avg.push(if count > 0.0 { sum / count } else { 0.0 });
        }
    }
}

fn build_results_page(state: &Rc<AppState>) -> (gtk4::Box, Button) {
    // 对比基线(用户双击历史行指定;None = 默认用上一次)
    let baseline: Rc<RefCell<Option<String>>> = state.baseline.clone();
    let root = Box::new(Orientation::Vertical, 8);
    root.set_margin_top(8);
    root.set_margin_start(8);
    root.set_margin_end(8);

    let btn_row = Box::new(Orientation::Horizontal, 6);
    let refresh_btn = Button::with_label(&i18n::tr("刷新结果"));
    // 打开产物目录(docs/20 §3.3):路径在渲染 report 时记录
    let open_dir_btn = Button::with_label(&i18n::tr("打开产物目录"));
    open_dir_btn.set_sensitive(false);
    let artifact_dir: Rc<RefCell<Option<String>>> = Rc::new(RefCell::new(None));
    let open_dir_btn_c = open_dir_btn.clone();

    // ---- 迭代历史(多项目多次迭代的核心:回看历次迭代 + 趋势对比) ----
    let hist_row = Box::new(Orientation::Horizontal, 6);
    let hist_label = Label::new(Some("迭代历史"));
    hist_label.set_halign(gtk4::Align::Start);
    hist_label.set_margin_start(8);
    // 范围:当前项目 / 全部项目(切了项目也能看别的项目的迭代)
    let hist_scope = gtk4::CheckButton::with_label("全部项目");
    hist_row.append(&hist_label);
    hist_row.append(&hist_scope);
    root.append(&hist_row);
    let hist_table = gtk4::Grid::new();
    hist_table.set_row_spacing(2);
    hist_table.set_column_spacing(12);
    let hist_scroll = ScrolledWindow::builder()
        .height_request(130)
        .vexpand(false)
        .child(&hist_table)
        .build();
    root.append(&hist_scroll);
    // **Analysis 曲线**(逐秒):TPS 与响应时间 avg——读 jsonl 逐秒桶
    let a_tps = Rc::new(chart::LiveChart::new("TPS(逐秒)", 3600));
    let a_avg = Rc::new(chart::LiveChart::new("响应avg(ms,逐秒)", 3600));
    let analysis_grid = gtk4::Grid::new();
    analysis_grid.set_row_spacing(4);
    analysis_grid.set_column_spacing(8);
    analysis_grid.attach(&a_tps.widget(), 0, 0, 1, 1);
    analysis_grid.attach(&a_avg.widget(), 1, 0, 1, 1);
    root.append(&analysis_grid);

    let view = TextView::new();
    view.set_monospace(true);
    view.set_editable(false);
    view.set_vexpand(true);



    // 趋势曲线:同一场景历次迭代的 TPS(左)与迭代数(右)
    let trend_tps = Rc::new(chart::LiveChart::new("历次迭代 TPS", 200));
    let trend_iter = Rc::new(chart::LiveChart::new("历次迭代 迭代数", 200));
    let trend_grid = gtk4::Grid::new();
    trend_grid.set_row_spacing(4);
    trend_grid.set_column_spacing(8);
    trend_grid.attach(&trend_tps.widget(), 0, 0, 1, 1);
    trend_grid.attach(&trend_iter.widget(), 1, 0, 1, 1);
    root.append(&trend_grid);

    // 结果分析表格(事务 P95/错误分类/SLA 判定)——文字摘要看不出量级
    let ana_grid = gtk4::Grid::new();
    ana_grid.set_row_spacing(6);
    ana_grid.set_column_spacing(10);
    ana_grid.set_margin_top(6);
    ana_grid.set_margin_start(8);
    let ana_scroll = ScrolledWindow::builder()
        .height_request(190)
        .vexpand(false)
        .child(&ana_grid)
        .build();
    root.append(&ana_scroll);

    // 勾"全部项目" → 立即重渲染历史(切了项目也能看别的项目的迭代)
    {
        let client = state.client.borrow().clone();
        let hist_scope_c = hist_scope.clone();
        let view = view.clone();
        let artifact_dir = artifact_dir.clone();
        let a_tps = a_tps.clone();
        let a_avg = a_avg.clone();
        let hist_table = hist_table.clone();
        let trend_tps = trend_tps.clone();
        let trend_iter = trend_iter.clone();
        let ana_grid = ana_grid.clone();
        let baseline = baseline.clone();
        let hist_scope_d = hist_scope_c.clone();
        hist_scope_c.connect_toggled(move |_| {
            let all = hist_scope_d.is_active();
            render(&client, &view, &artifact_dir, &a_tps, &a_avg,
                &hist_table, &trend_tps, &trend_iter, all, &ana_grid,
                baseline.clone());
        });
    }

    // ---- 与上次迭代的对比(多项目多次迭代的最终问题:改好了没有) ----
    let cmp_grid = gtk4::Grid::new();
    let cmp_status = Label::new(Some(""));
    cmp_status.set_halign(gtk4::Align::Start);
    cmp_status.set_margin_start(8);
    cmp_grid.set_row_spacing(6);
    cmp_grid.set_column_spacing(10);
    cmp_grid.set_margin_top(6);
    cmp_grid.set_margin_start(8);
    let cmp_scroll = ScrolledWindow::builder()
        .height_request(150)
        .vexpand(false)
        .child(&cmp_grid)
        .build();
    root.append(&cmp_scroll);
    let cmp_btn = Button::with_label("与上次迭代对比");
    root.append(&cmp_btn);
    root.append(&cmp_status);

    // 对比:本轮报告 vs 历史里上一轮
    {
        let client = state.client.borrow().clone();
        let cmp_grid = cmp_grid.clone();
        let cmp_status = cmp_status.clone();
        let baseline = baseline.clone();
        cmp_btn.connect_clicked(move |_| {
            let Some(c) = client.clone() else {
                cmp_status.set_text("未连接引擎");
                return;
            };
            clear_grid(&cmp_grid);
            let Ok(Some(cur)) = c.run_report() else {
                cmp_status.set_text("还没有本轮结果——先跑一轮压测");
                return;
            };
            // 优先用用户指定的基线(双击历史行);没设就用上一轮
            let base = baseline.borrow().clone();
            let fetched = match &base {
                Some(art) => c.report_at(art),
                None => c.previous_report(None),
            };
            match fetched {
                Ok(Some(prev)) => {
                    let r = compare::compare(&prev, &cur);
                    let base_note = match &base {
                        Some(_) => "对比基线(指定轮次)",
                        None => "对比上一轮",
                    };
                    cmp_status.set_text(&format!(
                        "{} —— 结论: {}", base_note, r.verdict
                    ));
                    // 对比表自带标题,直接填
                    for (ti, t) in r.tables.iter().enumerate() {
                        let base = (ti as i32) * 100;
                        let title = Label::new(Some(&t.title));
                        title.set_halign(gtk4::Align::Start);
                        title.add_css_class("table-header");
                        cmp_grid.attach(&title, 0, base, t.headers.len() as i32, 1);
                        for (ci, h) in t.headers.iter().enumerate() {
                            let l = Label::new(Some(h));
                            l.set_halign(gtk4::Align::Start);
                            l.add_css_class("table-header");
                            cmp_grid.attach(&l, ci as i32, base + 1, 1, 1);
                        }
                        for (ri, row) in t.rows.iter().enumerate() {
                            for (ci, v) in row.iter().enumerate() {
                                let l = Label::new(Some(v));
                                l.set_halign(gtk4::Align::Start);
                                l.add_css_class("table-cell");
                                cmp_grid.attach(&l, ci as i32, base + 2 + ri as i32, 1, 1);
                            }
                        }
                    }
                }
                Ok(None) => cmp_status.set_text("没有上一轮可对比(这是第一次运行)"),
                Err(e) => cmp_status.set_text(&format!("读取上一轮失败: {e}")),
            }
        });
    }

    btn_row.append(&refresh_btn);
    btn_row.append(&open_dir_btn);
    root.append(&btn_row);

    let scroll = ScrolledWindow::builder().vexpand(true).child(&view).build();
    root.append(&scroll);

    fn render(
        client: &Option<EngineClient>,
        view: &TextView,
        artifact_dir: &Rc<RefCell<Option<String>>>,
        a_tps: &chart::LiveChart,
        a_avg: &chart::LiveChart,
        hist_table: &gtk4::Grid,
        trend_tps: &chart::LiveChart,
        trend_iter: &chart::LiveChart,
        all_projects: bool,
        ana_grid: &gtk4::Grid,
        baseline: Rc<RefCell<Option<String>>>,
    ) {
        // 历史表 + 趋势 + Analysis 曲线(每次渲染前清空旧数据)
        clear_grid(hist_table);
        trend_tps.reset();
        trend_iter.reset();
        a_tps.reset();
        a_avg.reset();
        render_history(client, hist_table, trend_tps, trend_iter, Some(view),
            all_projects, baseline.borrow().clone(), baseline.clone());
        render_analysis(client, artifact_dir, a_tps, a_avg);
        // 结果分析表格:从本轮报告解析(概览/事务/错误/SLA)
        clear_grid(ana_grid);
        if let Some(c) = client {
            if let Ok(Some(report)) = c.run_report() {
                fill_analysis_tables(ana_grid, &report);
            }
        }
        let text = match client {
            Some(c) => match c.run_report() {
                Ok(None) => "还没有结果——先在\"设计\"页启动一轮压测。".to_string(),
                Ok(Some(report)) => {
                    // 摘要形状(JsonSink.Summary):scenario/total{iterations,
                    // errors{...},tx{...}}/tps/elapsedSec/sla
                    let mut s = String::new();
                    if let Some(scen) = report.get("scenario").and_then(|x| x.as_str()) {
                        s.push_str(&format!("场景: {scen}\n"));
                    }
                    if let Some(tps) = report.get("tps").and_then(|x| x.as_f64()) {
                        s.push_str(&format!("平均 TPS: {tps:.1}\n"));
                    }
                    if let Some(el) = report.get("elapsedSec").and_then(|x| x.as_f64()) {
                        s.push_str(&format!("时长: {el:.1}s\n"));
                    }
                    if let Some(total) = report.get("total") {
                        if let Some(it) = total.get("iterations").and_then(|x| x.as_i64()) {
                            s.push_str(&format!("总迭代: {it}\n"));
                        }
                        if let Some(errs) = total.get("errors").and_then(|x| x.as_object()) {
                            s.push_str("\n错误分类:\n");
                            for (k, v) in errs {
                                let n = v.as_i64().unwrap_or(0);
                                if n > 0 && k != "ok" {
                                    s.push_str(&format!("  {k}: {n}\n"));
                                }
                            }
                        }
                        if let Some(tx) = total.get("tx").and_then(|x| x.as_object()) {
                            s.push_str("\n事务:\n");
                            for (name, st) in tx {
                                let count = st.get("latencyStat")
                                    .and_then(|l| l.get("count"))
                                    .and_then(|x| x.as_i64())
                                    .unwrap_or(0);
                                let avg = st.get("latencyStat")
                                    .and_then(|l| l.get("sumMs"))
                                    .and_then(|x| x.as_f64())
                                    .unwrap_or(0.0);
                                let avg = if count > 0 { avg / count as f64 } else { 0.0 };
                                s.push_str(&format!("  {name}: {count} 次, 平均 {avg:.1}ms\n"));
                            }
                        }
                    }
                    // 产物路径(docs/20 §3.3):report.json/html/jsonl 落点
                    if let Some(arr) = report.get("artifacts").and_then(|x| x.as_array()) {
                        if !arr.is_empty() {
                            s.push_str("\n产物:\n");
                            for a in arr {
                                if let Some(p) = a.as_str() {
                                    s.push_str(&format!("  {p}\n"));
                                }
                            }
                            if let Some(first) = arr[0].as_str() {
                                if let Some(parent) = std::path::Path::new(first).parent() {
                                    *artifact_dir.borrow_mut() =
                                        Some(parent.to_string_lossy().to_string());
                                }
                            }
                        }
                    }
                    if let Some(sla) = report.get("sla") {
                        // sla 是 JSON 字符串(数组)——再解一层
                        let sla_val: Option<Value> = match sla {
                            Value::String(s) => serde_json::from_str(s).ok(),
                            other => Some(other.clone()),
                        };
                        if let Some(list) = sla_val.and_then(|x| x.as_array().cloned()) {
                            s.push_str("\nSLA 判定:\n");
                            for r in list {
                                let name = r.get("name").and_then(|x| x.as_str()).unwrap_or("");
                                let expected = r.get("expected").and_then(|x| x.as_str()).unwrap_or("");
                                let actual = r.get("actual").and_then(|x| x.as_str()).unwrap_or("");
                                let passed = r.get("passed").and_then(|x| x.as_bool()).unwrap_or(false);
                                let insuff = r.get("insufficient").and_then(|x| x.as_bool()).unwrap_or(false);
                                let verdict = if insuff { "数据不足" } else if passed { "达成" } else { "未达成" };
                                s.push_str(&format!("  [{verdict}] {name}: 期望 {expected}，实际 {actual}\n"));
                            }
                        }
                    }
                    // 分布式汇聚(尽力而为):设了 HERMITIX_CONTROLLER 就
                    // 附上 Controller 的聚合报表——分布式跑完的结果
                    // 在桌面也能看,不再只有 CLI
                    if let Some(cr) = engine::controller_report() {
                        match cr {
                            Ok(text) => {
                                s.push_str("\n──── 分布式汇聚(Controller) ────\n");
                                s.push_str(&text);
                            }
                            Err(e) => {
                                s.push_str(&format!("\n分布式汇聚不可用: {e}\n"));
                            }
                        }
                    }
                    s
                }
                Err(e) => format!("读取结果失败: {e}"),
            },
            None => "未连接引擎".to_string(),
        };
        view.buffer().set_text(&text);
    }

    {
        let client = state.client.borrow().clone();
        let view = view.clone();
        let artifact_dir = artifact_dir.clone();
        let a_tps = a_tps.clone();
        let a_avg = a_avg.clone();
        let hist_table = hist_table.clone();
        let trend_tps = trend_tps.clone();
        let trend_iter = trend_iter.clone();
        let hist_all = hist_scope.clone();
        let ana_grid = ana_grid.clone();
        let baseline = baseline.clone();
        // render 后同步按钮可用性(fn render 内部改不了外面的按钮——
        // 用目录是否已记录来判定)
        let open_dir_btn = open_dir_btn_c.clone();
        refresh_btn.connect_clicked(move |_| {
            render(&client, &view, &artifact_dir, &a_tps, &a_avg,
                &hist_table, &trend_tps, &trend_iter, hist_all.is_active(),
                &ana_grid, baseline.clone());
            open_dir_btn.set_sensitive(artifact_dir.borrow().is_some());
        });
    }
    {
        let artifact_dir = artifact_dir.clone();
        let state = state.clone();
        open_dir_btn.connect_clicked(move |_| {
            // 远程时产物路径是引擎机器上的绝对路径——本地开不了
            if let Some(c) = &*state.client.borrow() {
                if c.remote {
                    if let Some(l) = state.status.borrow().as_ref() {
                        l.set_text(&i18n::tr("远程连接:产物在引擎机器的 out/ 目录"));
                    }
                    return;
                }
            }
            if let Some(dir) = artifact_dir.borrow().clone() {
                let _ = std::process::Command::new("explorer").arg(&dir).spawn();
            }
        });
    }
    // 进页面先刷一次
    let hist_all = hist_scope.clone();
    render(&state.client.borrow().clone(), &view, &artifact_dir,
        &a_tps, &a_avg, &hist_table, &trend_tps, &trend_iter,
        hist_all.is_active(), &ana_grid, state.baseline.clone());
    open_dir_btn.set_sensitive(artifact_dir.borrow().is_some());
    (root, refresh_btn)
}

// ---- utils ----



fn buffer_text(v: &TextView) -> String {
    let buf = v.buffer();
    buf.text(&buf.start_iter(), &buf.end_iter(), false)
        .to_string()
}

/// 从场景原文抓 script.path(与引擎的读法一致:按行找 script: 段)。
fn find_script_path(raw: &str) -> Option<String> {
    for line in raw.lines() {
        let t = line.trim();
        if t.starts_with("script:") && t.contains("path:") {
            let after = t.split("path:").nth(1)?;
            let v = after.trim().trim_end_matches('}').trim().trim_matches('"');
            if !v.is_empty() {
                return Some(v.to_string());
            }
        }
    }
    None
}

/// 当前毫秒(帧间隔检测用)。
fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// 简单时间戳(新建场景默认名的后缀)。
fn stamp() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

/// 连接引擎对话框(C/S):地址 + 令牌 → EngineClient::connect。
/// 成功即替换运行时客户端并更新状态栏;失败把原因写进状态栏。
fn show_connect_dialog(win: &ApplicationWindow, st: &Rc<AppState>) {
    let dialog = gtk4::Dialog::builder()
        .title("连接引擎")
        .transient_for(win)
        .modal(true)
        .default_width(460)
        .build();
    // DialogBuilder 没有 add_button——构造后添加(gtk4 0.9 签名)
    dialog.add_button("取消", gtk4::ResponseType::Cancel);
    dialog.add_button("连接", gtk4::ResponseType::Ok);

    let grid = gtk4::Grid::new();
    grid.set_row_spacing(8);
    grid.set_column_spacing(8);
    grid.set_margin_top(12);
    grid.set_margin_start(12);
    grid.set_margin_end(12);
    grid.set_margin_bottom(8);

    let mk_label = |s: &str| {
        let l = Label::new(Some(s));
        l.set_halign(gtk4::Align::Start);
        l
    };
    let addr = gtk4::Entry::new();
    addr.set_placeholder_text(Some("http://192.168.1.10:50498(或 IP:端口)"));
    let token = gtk4::Entry::new();
    token.set_placeholder_text(Some("远程引擎的令牌(本机留空)"));
    grid.attach(&mk_label("引擎地址"), 0, 0, 1, 1);
    grid.attach(&addr, 1, 0, 1, 1);
    grid.attach(&mk_label("令牌"), 0, 1, 1, 1);
    grid.attach(&token, 1, 1, 1, 1);
    let hint = Label::new(Some(
        "本机引擎走发现文件,无需此对话框。\n远程连接需要 serve 以 --token 启动。",
    ));
    hint.set_halign(gtk4::Align::Start);
    hint.set_margin_start(12);
    hint.set_wrap(true);
    grid.attach(&hint, 0, 2, 2, 1);
    // 失败反馈就地显示(模态框开着时用户看不到底部状态栏)
    let hint = Rc::new(hint);
    dialog.content_area().append(&grid);

    let st = st.clone();
    let addr = addr.clone();
    let token = token.clone();
    let hint = hint.clone();
    dialog.connect_response(move |d, resp| {
        if resp == gtk4::ResponseType::Ok {
            let mut a = addr.text().trim().to_string();
            let tk = token.text().trim().to_string();
            if !a.is_empty() && !a.starts_with("http") {
                a = format!("http://{a}");
            }
            match EngineClient::connect(&a, &tk) {
                Some(c) => {
                    // 快速探测:ping(豁免鉴权)确认可达
                    match c.get("/api/ping") {
                        Ok(_) => {
                            *st.client.borrow_mut() = Some(c.clone());
                            let mode = if c.remote { "远程" } else { "本机" };
                            if let Some(l) = st.status.borrow().as_ref() {
                                l.set_text(&format!(
                                    "已连接引擎 {} ({})",
                                    c.base, mode
                                ));
                            }
                            if let Some(cl) = st.conn_label.borrow().as_ref() {
                                cl.set_label(&conn_text(&Some(c.clone())));
                            }
                            d.close();
                        }
                        Err(e) => {
                            // 失败就地显示:模态框开着时看不到状态栏
                            hint.set_text(&format!("✗ 连接失败: {e}"));
                            hint.add_css_class("vuser-fail");
                        }
                    }
                }
                None => {
                    hint.set_text("✗ 地址无效——需要 http://host:port 形式");
                    hint.add_css_class("vuser-fail");
                }
            }
        } else {
            d.close();
        }
    });
    dialog.present();
}
