//! hermitix-seed 桌面端（Rust + GTK4）——配置管理客户端。
#![windows_subsystem = "windows"]
//!
//!
//! **C/S 架构**（docs/26 §40）：本窗口是**客户端**，造数引擎是**服务端**。
//! 这里不做任何造数逻辑：脚本解析、生成、校验、落盘全在 Java 引擎侧
//! （`hx-run serve` 的 REST 接口），桌面端只负责
//! 「把配置摆清楚、把按钮按下去、把结果看明白」。
//!
//! **排版约束（修 JavaFX 版「字体溢出窗口」缺陷）**：
//! - 所有单行文本控件 `ellipsize`（超长省略号，不撑窗口）；
//! - 表格列可拉伸、预览区文字可 wrap 且容器可滚动；
//! - 对话框内容全部装进 `ScrolledWindow`，参数再多也不顶破屏幕；
//! - 窗口有默认尺寸与最小尺寸，用户可自由缩放。

mod engine;
mod launch;
mod model;

use adw::prelude::*;
use gtk::glib;
use std::cell::RefCell;
use std::path::PathBuf;
use std::rc::Rc;

fn main() -> glib::ExitCode {
    // 引擎地址在第一个位置参数上；Application::run 会把 argv 透传给 GApplication，
    // 未知位置参数会被 GTK 当成「要打开的文件」而报
    // “This application can not open files”——所以这里先剥掉，只给 GTK 一个干净 argv。
    let base = std::env::args().nth(1).unwrap_or_else(|| engine::DEFAULT_BASE.to_string());
    BASE.with(|cell| *cell.borrow_mut() = Some(base));

    let app = adw::Application::builder()
        .application_id("com.bb_docs.hermitix.seed.desktop")
        .build();
    // **一个实例只出一个窗口**：默认（不带 NON_UNIQUE）时 application_id 让 GTK
    // 走单实例语义——第二次启动只是把已有窗口提到前台，不会再开一个。
    // 早先带 NON_UNIQUE，每次 activate 都新建窗口，用户看到两个。
    app.connect_activate(build_ui);
    app.run_with_args::<String>(&[])
}

thread_local! {
    /// 已建的主窗口：activate 可能来多次（单实例二次启动、文件打开请求），
    /// 有窗口就提到前台，**不新建**——否则用户看到两个窗口。
    static MAIN_WINDOW: RefCell<Option<gtk::Window>> = const { RefCell::new(None) };
}

thread_local! {
    static BASE: RefCell<Option<String>> = const { RefCell::new(None) };
}

fn engine_base() -> String {
    BASE.with(|cell| cell.borrow().clone().unwrap_or_else(|| engine::DEFAULT_BASE.to_string()))
}

/// 连接参数：命令行第一个参数可覆盖引擎地址（默认本机 8080）。（保留给 CLI 覆盖用）
#[allow(dead_code)]
fn base_url() -> String {
    std::env::args().nth(1).unwrap_or_else(|| engine::DEFAULT_BASE.to_string())
}

/// 一个字段行：表格里的一行（字段名/类型/参数摘要）。
#[derive(Clone, Debug)]
struct FieldRow {
    name: String,
    ftype: String,
    params: String,
}

fn build_ui(app: &adw::Application) {
    // 已有窗口就提到前台后返回——单实例守卫（见 MAIN_WINDOW 注释）
    MAIN_WINDOW.with(|cell| {
        if let Some(existing) = cell.borrow().as_ref() {
            existing.present();
        }
    });
    if MAIN_WINDOW.with(|cell| cell.borrow().is_some()) {
        return;
    }

    let eng = Rc::new(engine::Engine::new(&engine_base()));

    // 连不上引擎就只显示提示，不崩——引擎可能还没起（DKT-02）
    let health = eng.health();

    let window = adw::Window::builder()
        .application(app)
        .title("hermitix-seed 造数工具")
        .default_width(1100)
        .default_height(640)
        .build();

    let status = gtk::Label::new(Some("就绪"));
    status.set_ellipsize(gtk::pango::EllipsizeMode::End);
    status.set_halign(gtk::Align::Start);
    status.set_margin_top(4);
    status.set_margin_bottom(6);
    status.set_margin_start(8);

    let header = adw::HeaderBar::new();
    // 系统 / 项目 / 迭代（docs/33）：旧工作区 multi=false，只有隐式 default
    let proj_view = eng.projects().ok();
    let subtitle = match &health {
        Ok(h) => format!("引擎 {} · 工作区 {} · 项目 {}", engine_base(),
            h.workspace.clone().unwrap_or_default(),
            proj_view.as_ref().map(|p| p.current.clone()).unwrap_or_else(|| "?".into())),
        Err(e) => format!("引擎不可达（{e}）——请先 tools/bin/hx-run serve -w . -p 8080"),
    };
    let title = gtk::Label::new(Some(&format!("hermitix-seed 桌面端 · {subtitle}")));
    title.set_ellipsize(gtk::pango::EllipsizeMode::End);
    header.set_title_widget(Some(&title));

    // ---- 项目条：下拉选项目 + 新建/切换（旧工作区不显示）----
    // 引擎不可达时，同一条上还放「启动引擎」——DKT-02：代启是显式动作，
    // 且**启动前把完整命令显示给用户**，不让 GUI 在背后敲命令行。
    let proj_box = gtk::Box::new(gtk::Orientation::Horizontal, 6);
    proj_box.set_margin_start(8);
    proj_box.set_margin_end(8);
    proj_box.set_margin_top(6);
    let multi = proj_view.as_ref().map(|p| p.multi).unwrap_or(false);
    let project_combo = gtk::ComboBoxText::new();
    let new_proj = gtk::Button::with_label("新建项目");
    let switch = gtk::Button::with_label("切换");
    let start_engine = gtk::Button::with_label("启动引擎");
    // 迭代选择器（多项目形态才挂上去；声明提前，和上面的控件同一套路）
    let iter_combo = gtk::ComboBoxText::new();
    let new_iter = gtk::Button::with_label("新建迭代");
    if health.is_err() {
        start_engine.add_css_class("suggested-action");
        proj_box.append(&start_engine);
    }
    if multi {
        let proj_lbl = gtk::Label::new(Some("项目"));
        proj_box.append(&proj_lbl);
        if let Some(p) = &proj_view {
            for name in &p.projects {
                project_combo.append_text(name);
            }
            project_combo.set_active_id(Some(&p.current));
        }
        project_combo.set_hexpand(false);
        proj_box.append(&project_combo);
        proj_box.append(&new_proj);
        proj_box.append(&switch);

        // 迭代条：下拉 + 新建（docs/33 §4）。迭代切换 = 改项目注册表指针，
        // 与项目切换同样「落盘后需重启 serve 才生效」——状态栏说清，不假装。
        let iter_lbl = gtk::Label::new(Some("迭代"));
        proj_box.append(&iter_lbl);
        let cur_proj = proj_view.as_ref().map(|p| p.current.clone())
            .unwrap_or_default();
        if let Ok(iv) = eng.iterations(&cur_proj) {
            for it in &iv.iterations {
                iter_combo.append_text(it);
            }
            iter_combo.set_active_id(Some(&iv.current));
        }
        iter_combo.set_hexpand(false);
        proj_box.append(&iter_combo);
        let new_iter = gtk::Button::with_label("新建迭代");
        proj_box.append(&new_iter);
    }

    // ---- 左：脚本清单（点一个 → 中间表格载入该脚本第一个实体的字段）----
    let script_list = gtk::ListBox::new();
    let script_scroll = gtk::ScrolledWindow::builder()
        .hscrollbar_policy(gtk::PolicyType::Never)
        .vscrollbar_policy(gtk::PolicyType::Automatic)
        .child(&script_list)
        .build();
    script_scroll.set_vexpand(true);
    script_scroll.set_width_request(230);

    // ---- 中：字段表格（ColumnView，列可拉伸，单元格 ellipsize）----
    let field_store = gtk::gio::ListStore::new::<FieldObject>();
    let field_sel = gtk::SingleSelection::new(Some(field_store.clone()));
    let columns = gtk::ColumnView::new(Some(field_sel.clone()));
    columns.set_hexpand(true);
    columns.set_vexpand(true);
    add_text_column(&columns, "字段", 1);
    add_text_column(&columns, "类型", 2);
    add_text_column(&columns, "参数", 3);
    let field_scroll = gtk::ScrolledWindow::builder()
        .child(&columns)
        .hscrollbar_policy(gtk::PolicyType::Automatic)
        .vscrollbar_policy(gtk::PolicyType::Automatic)
        .build();
    field_scroll.set_vexpand(true);
    field_scroll.set_hexpand(true);

    // ---- 右：预览区（wrap + 滚动）----
    let preview = gtk::TextView::new();
    preview.set_editable(false);
    preview.set_monospace(true);
    preview.set_wrap_mode(gtk::WrapMode::WordChar);
    let preview_scroll = gtk::ScrolledWindow::builder()
        .child(&preview)
        .hscrollbar_policy(gtk::PolicyType::Automatic)
        .vscrollbar_policy(gtk::PolicyType::Automatic)
        .build();
    preview_scroll.set_vexpand(true);
    preview_scroll.set_hexpand(true);
    preview_scroll.set_width_request(360);
    preview.buffer().set_text("尚未预览");

    // ---- 工具条 ----
    let refresh = gtk::Button::with_label("刷新");
    let preview_btn = gtk::Button::with_label("预览");
    let run_btn = gtk::Button::with_label("运行");
    let params_btn = gtk::Button::with_label("编辑参数");
    let rows_entry = gtk::Entry::new();
    rows_entry.set_text("10");
    rows_entry.set_width_chars(5);
    let seed_entry = gtk::Entry::new();
    seed_entry.set_text("1");
    seed_entry.set_width_chars(7);

    let bar = gtk::Box::new(gtk::Orientation::Horizontal, 8);
    bar.set_margin_top(6);
    bar.set_margin_bottom(6);
    bar.set_margin_start(8);
    bar.set_margin_end(8);
    for w in [&refresh, &params_btn, &preview_btn, &run_btn] {
        bar.append(w);
    }
    for (l, w) in [("行数", &rows_entry), ("种子", &seed_entry.clone())] {
        let lbl = gtk::Label::new(Some(l));
        bar.append(&lbl);
        bar.append(w);
    }

    let grid = gtk::Grid::new();
    grid.set_column_spacing(8);
    grid.attach(&proj_box, 0, 0, 3, 1);
    grid.attach(&bar, 0, 1, 3, 1);
    grid.attach(&script_scroll, 0, 2, 1, 1);
    grid.attach(&field_scroll, 1, 2, 1, 1);
    grid.attach(&preview_scroll, 2, 2, 1, 1);
    grid.attach(&status, 0, 3, 3, 1);

    let root = gtk::Box::new(gtk::Orientation::Vertical, 0);
    root.append(&header);
    root.append(&grid);
    window.set_content(Some(&root));

    // ---- 共享状态 ----
    let scripts: Rc<RefCell<Vec<String>>> = Rc::new(RefCell::new(vec![]));
    let entities: Rc<RefCell<Vec<model::Entity>>> = Rc::new(RefCell::new(vec![]));
    let current_script: Rc<RefCell<Option<String>>> = Rc::new(RefCell::new(None));
    // 代启起来的引擎子进程（Some = 桌面端起的，退出时随之停止）。
    let spawned_engine: Rc<RefCell<Option<std::process::Child>>> = Rc::new(RefCell::new(None));

    let set_status = {
        let status = status.clone();
        move |msg: &str| status.set_text(msg)
    };

    let clear_list = {
        let script_list = script_list.clone();
        move || {
            let mut children = Vec::new();
            let mut child = script_list.first_child();
            while let Some(w) = child {
                child = w.next_sibling();
                children.push(w);
            }
            for c in children {
                script_list.remove(&c);
            }
        }
    };

    let load_fields = {
        let field_store = field_store.clone();
        let entities = entities.clone();
        move || {
            field_store.remove_all();
            let entities = entities.borrow();
            let Some(entity) = entities.first() else {
                return;
            };
            for f in &entity.fields {
                field_store.append(&FieldObject::new(&f.name, &f.field_type,
                    f.params.as_deref().unwrap_or("")));
            }
        }
    };

    // 预填脚本清单
    if let Ok(list) = eng.scripts() {
        for s in &list.scripts {
            script_list.append(&gtk::Label::new(Some(s)));
        }
        *scripts.borrow_mut() = list.scripts;
    }

    // ---- 启动引擎（DKT-02 代启）----
    // 找仓库根 → 拼 serve 命令 → **先给用户看命令再起** → 起子进程 → 轮询健康。
    // 起成功后刷新标题栏——点一下就看到连上了，不用手动重启桌面端。
    {
        let eng = eng.clone();
        let set_status = set_status.clone();
        let window = window.clone();
        let start_engine_btn = start_engine.clone();
        let spawned = spawned_engine.clone();
        start_engine.connect_clicked(move |_| {
            let cwd = std::env::current_dir().unwrap_or_else(|_| PathBuf::from("."));
            let Some(root) = launch::repo_root(&cwd) else {
                set_status(&format!(
                    "找不到仓库根（向上 6 层没有 pom.xml）：{}——请手动 tools/bin/hg-run serve -w <数据目录> -p 8080",
                    cwd.display()));
                return;
            };
            let base = engine_base();
            let port = base
                .rsplit(":")
                .next()
                .and_then(|p| p.parse::<u16>().ok())
                .unwrap_or(8080);
            // 数据目录：优先第二个命令行参数；否则用仓库根的 demo 工作区
            let data_dir = std::env::args().nth(2).map(PathBuf::from)
                .unwrap_or_else(|| root.join("target").join("demo").join("ws"));
            let (args, shown) = launch::build_command(&root, &data_dir, port);

            let confirm = gtk::MessageDialog::builder()
                .text("启动造数引擎？")
                .secondary_text(format!(
                    "将执行：\n{shown}\n\n引擎作为子进程随桌面端退出而停止；要长期运行请在命令行起。"))
                .buttons(gtk::ButtonsType::OkCancel)
                .transient_for(&window)
                .modal(true)
                .build();
            // Enter = 确定：不设默认响应时 GTK 不绑定回车，
            // 用户只能挪鼠标点——多一下的成本，能省就省。
            confirm.set_default_response(gtk::ResponseType::Ok);
            let eng2 = eng.clone();
            let set_status2 = set_status.clone();
            let spawned2 = spawned.clone();
            let start_engine2 = start_engine_btn.clone();
            confirm.connect_response(move |d, resp| {
                d.destroy();
                if resp != gtk::ResponseType::Ok {
                    return;
                }
                set_status2("正在启动引擎…");
                match launch::launch(&args) {
                    Ok(launched) => {
                        let cmd_text = launched.command.clone();
                        let log_path = launched.log_file.clone();
                        *spawned2.borrow_mut() = Some(launched.child);
                        set_status2(&format!("引擎已启动（{cmd_text}），等待就绪…"));
                        let eng3 = eng2.clone();
                        let set_status3 = set_status2.clone();
                        let start_engine3 = start_engine2.clone();
                        glib::timeout_add_local_once(
                            std::time::Duration::from_millis(2500),
                            move || poll_until_ready(&eng3, &set_status3, &start_engine3, 8,
                                    Some(&log_path)),
                        );
                    }
                    Err(e) => set_status2(&format!("启动引擎失败：{e}")),
                }
            });
            confirm.present();
        });
    }

    // ---- 项目按钮回调（docs/33）----
    // 切换=指针落盘后重启引擎 → 重启后工作区/脚本清单全变。
    // 这里不偷偷重启别人的进程：状态栏说清「已切换，请重启 serve」——
    // 桌面端拉起引擎（DKT-02）是下一步，没做之前必须说清而不是装没事。
    {
        let eng = eng.clone();
        let set_status = set_status.clone();
        let window = window.clone();
        new_proj.connect_clicked(move |_| {
            let name = prompt_text(&window.clone().upcast::<gtk::Window>(), Some("新建项目"));
            let Some(name) = name.filter(|n| !n.trim().is_empty()) else {
                return;
            };
            match eng.create_project(name.trim()) {
                Ok(()) => set_status(&format!(
                    "项目 {} 已创建。请重启 serve 后刷新——工作区根随之切到新项目的当前迭代",
                    name.trim())),
                Err(e) => set_status(&format!("新建项目失败：{e}")),
            }
        });
    }
    {
        let eng = eng.clone();
        let set_status = set_status.clone();
        let project_combo = project_combo.clone();
        switch.connect_clicked(move |_| {
            let Some(name) = project_combo.active_text() else {
                return;
            };
            match eng.switch_project(&name) {
                Ok(()) => set_status(&format!(
                    "已切换到项目 {}。请重启 serve 后刷新——注册表指针已落盘，新进程按新指针走",
                    name)),
                Err(e) => set_status(&format!("切换失败：{e}")),
            }
        });
    }

    // 新建迭代：建在**下拉选中的项目**下（与「切换」同一口径——用户意图），
    // 建成即切入（引擎侧 create_iteration 的语义）。桌面端把新迭代补进下拉
    // 并选中，让用户看见「它进去了」；然后同样提示重启。
    {
        let eng = eng.clone();
        let set_status = set_status.clone();
        let window = window.clone();
        let project_combo = project_combo.clone();
        let iter_combo = iter_combo.clone();
        new_iter.connect_clicked(move |_| {
            let project = project_combo.active_text()
                .unwrap_or_else(|| gtk::glib::GString::from(""));
            if project.trim().is_empty() {
                set_status("请先选一个项目（项目下拉为空说明引擎未连上）");
                return;
            }
            let name = prompt_text(&window.clone().upcast::<gtk::Window>(), Some("新建迭代"));
            let Some(name) = name.filter(|n| !n.trim().is_empty()) else {
                return;
            };
            match eng.create_iteration(project.trim(), name.trim()) {
                Ok(()) => {
                    // 补进下拉并选中——成功要可见，不能只报一行文字
                    iter_combo.append_text(name.trim());
                    iter_combo.set_active_id(Some(name.trim()));
                    set_status(&format!(
                        "迭代 {} 已创建并切入。请重启 serve 后刷新——工作区根随迭代指针走",
                        name.trim()));
                }
                Err(e) => set_status(&format!("新建迭代失败：{e}")),
            }
        });
    }

    // 点脚本行 → 载详情 → 表格刷新
    {
        let eng = eng.clone();
        let scripts = scripts.clone();
        let entities = entities.clone();
        let current_script = current_script.clone();
        let load_fields = load_fields.clone();
        let set_status = set_status.clone();
        script_list.connect_row_activated(move |_, row| {
            let idx = row.index().max(0) as usize;
            let name = scripts.borrow().get(idx).cloned();
            let Some(name) = name else {
                return;
            };
            match eng.script_detail(&name) {
                Ok(detail) => {
                    *entities.borrow_mut() = detail.entities;
                    *current_script.borrow_mut() = Some(name.clone());
                    load_fields();
                    set_status(&format!("已载入：{name}"));
                }
                Err(e) => set_status(&format!("读取脚本失败：{e}")),
            }
        });
    }

    // 刷新
    {
        let eng = eng.clone();
        let scripts = scripts.clone();
        let clear_list = clear_list.clone();
        let set_status = set_status.clone();
        refresh.connect_clicked(move |_| {
            match eng.scripts() {
                Ok(list) => {
                    clear_list();
                    for s in &list.scripts {
                        script_list_placeholder_append(&script_list, s);
                    }
                    *scripts.borrow_mut() = list.scripts;
                    set_status(&format!("已刷新：{} 个脚本", scripts.borrow().len()));
                }
                Err(e) => set_status(&format!("刷新失败：{e}")),
            }
        });
    }

    // 预览
    {
        let eng = eng.clone();
        let preview = preview.clone();
        let set_status = set_status.clone();
        let current_script = current_script.clone();
        let seed_entry = seed_entry.clone();
        let rows_entry = rows_entry.clone();
        let entities = entities.clone();
        preview_btn.connect_clicked(move |_| {
            let Some(script) = current_script.borrow().clone() else {
                set_status("请先在左侧点选一个脚本");
                return;
            };
            let entity = entities.borrow().first().map(|e| e.name.clone())
                .unwrap_or_default();
            let rows: i64 = rows_entry.text().parse().unwrap_or(10);
            let seed: i64 = seed_entry.text().parse().unwrap_or(1);
            match eng.preview(&script, &entity, rows, seed) {
                Ok(p) => {
                    let mut text = format!("实体：{}（共 {} 行）\n", p.entity, p.total_rows);
                    for (i, line) in p.lines.iter().enumerate() {
                        text.push_str(&format!("#{0}  {1}\n", i + 1, line));
                    }
                    preview.buffer().set_text(&text);
                    set_status("预览完成");
                }
                Err(e) => set_status(&format!("预览失败：{e}")),
            }
        });
    }

    // 运行
    {
        let eng = eng.clone();
        let preview = preview.clone();
        let set_status = set_status.clone();
        let current_script = current_script.clone();
        let seed_entry = seed_entry.clone();
        run_btn.connect_clicked(move |_| {
            let Some(script) = current_script.borrow().clone() else {
                set_status("请先在左侧点选一个脚本");
                return;
            };
            let seed: i64 = seed_entry.text().parse().unwrap_or(1);
            match eng.run(&script, seed) {
                Ok(r) => {
                    preview.buffer().set_text(&format!(
                        "已产出 {} 个文件\n批次：{}\n", r.files.len(), r.batch_dir));
                    set_status("运行完成");
                }
                Err(e) => set_status(&format!("运行失败：{e}")),
            }
        });
    }

    // 参数编辑：选中字段 → 读当前值 + 生成器自描述 → 表单 → 写回
    {
        let eng = eng.clone();
        let window = window.clone();
        let set_status = set_status.clone();
        let current_script = current_script.clone();
        let entities = entities.clone();
        let field_sel = field_sel.clone();
        params_btn.connect_clicked(move |_| {
            let Some(script) = current_script.borrow().clone() else {
                set_status("请先在左侧点选一个脚本");
                return;
            };
            let entity = entities.borrow().first().cloned();
            let Some(entity) = entity else {
                set_status("请先点选脚本");
                return;
            };
            let selected = field_sel.selected();
            let Some(field) = entity.fields.get(selected as usize) else {
                set_status("表格为空——先点左侧脚本载入字段");
                return;
            };
            open_param_dialog(&window, &eng, &script, &entity.name, field,
                set_status.clone());
        });
    }

    // 窗口关闭时停掉**代启的引擎**（子进程生命周期绑定，见 launch.rs 的设计约束）。
    // 用户在命令行起的引擎不受影响——那时 spawned_engine 是 None。
    {
        let spawned = spawned_engine.clone();
        window.connect_close_request(move |_| {
            if let Some(mut child) = spawned.borrow_mut().take() {
                let _ = child.kill();
                let _ = child.wait();
            }
            glib::Propagation::Proceed
        });
    }

    // 登记主窗口（单实例守卫用），再展示
    MAIN_WINDOW.with(|cell| *cell.borrow_mut() = Some(window.clone().upcast::<gtk::Window>()));
    window.present();
}

/// 参数编辑对话框：读当前值 → 每个参数一行输入框 → OK 写回引擎。
///
/// 内容装在 ScrolledWindow 里（排版约束 4）：参数再多也不顶破屏幕。
fn open_param_dialog(window: &adw::Window, eng: &Rc<engine::Engine>,
                     script: &str, entity: &str, field: &model::Field,
                     set_status: impl Fn(&str) + Clone + 'static) {
    let params = eng.params(script, entity, &field.name).ok();
    let generators = eng.generators().ok();

    let dialog = gtk::Dialog::builder()
        .title(format!("字段参数 —— {}（{}）", field.name, field.field_type))
        .transient_for(window)
        .modal(true)
        .default_width(560)
        .default_height(420)
        .build();
    dialog.add_button("保存", gtk::ResponseType::Ok);
    dialog.add_button("取消", gtk::ResponseType::Cancel);

    let scroll = gtk::ScrolledWindow::builder()
        .vscrollbar_policy(gtk::PolicyType::Automatic)
        .hscrollbar_policy(gtk::PolicyType::Never)
        .build();
    let grid = gtk::Grid::new();
    grid.set_row_spacing(8);
    grid.set_column_spacing(10);
    grid.set_margin_top(12);
    grid.set_margin_bottom(12);
    grid.set_margin_start(14);
    grid.set_margin_end(14);

    // 该字段类型的参数自描述（无则提示）；输入框预填当前值
    let specs: Vec<model::ParamSpec> = generators
        .unwrap_or_default()
        .iter()
        .find(|g| g.gen_type == field.field_type)
        .map(|g| g.params.clone())
        .unwrap_or_default();
    let mut entries: Vec<(String, gtk::Entry)> = Vec::new();
    for (i, spec) in specs.iter().enumerate() {
        let lbl = gtk::Label::new(Some(&format!("{}（{}）", spec.label, spec.key)));
        lbl.set_halign(gtk::Align::Start);
        lbl.set_ellipsize(gtk::pango::EllipsizeMode::End);
        let input = gtk::Entry::new();
        input.set_width_chars(24);
        if let Some(p) = &params {
            if let Some(v) = p.params.get(&spec.key) {
                input.set_text(&json_to_text(v));
            }
        }
        grid.attach(&lbl, 0, i as i32, 1, 1);
        grid.attach(&input, 1, i as i32, 1, 1);
        entries.push((spec.key.clone(), input));
    }
    if specs.is_empty() {
        let note = gtk::Label::new(Some("该字段类型暂无可配置参数。"));
        note.set_halign(gtk::Align::Start);
        grid.attach(&note, 0, 0, 2, 1);
    }
    scroll.set_child(Some(&grid));
    dialog.content_area().append(&scroll);

    let eng = eng.clone();
    let script = script.to_string();
    let entity = entity.to_string();
    let field_name = field.name.clone();
    let set_status = set_status.clone();
    dialog.connect_response(move |d, resp| {
        if resp == gtk::ResponseType::Ok {
            let mut saved = 0;
            for (key, input) in &entries {
                let text = input.text().to_string();
                if text.is_empty() {
                    continue;   // 空输入不写——清空参数暂不支持（写 null 语义未定）
                }
                if eng.set_param(&script, &entity, &field_name, key, &text).is_ok() {
                    saved += 1;
                }
            }
            set_status(&format!("已写回 {saved} 个参数：{field_name}"));
        }
        d.destroy();
    });
    dialog.present();
}

/// 单行输入对话框（新建项目用）。返回用户输入；取消返回 None。
///
/// 用 Dialog + Entry 而不是 Gtk 的「快问快答」API：GTK4 里 deprecated 的多，
/// 自己搭 4 行代码，且样式可控（对话框内容装在滚动容器里是排版约束）。
///
/// **必须挂 transient_for(parent)**：不挂的 Dialog 是独立顶级窗口——
/// 任务栏上多一个图标、用户眼里就是「两个窗口」（2026-11-15 实测反馈）。
fn prompt_text(parent: &gtk::Window, title: Option<&str>) -> Option<String> {
    let dialog = gtk::Dialog::builder()
        .title(title.unwrap_or("输入"))
        .modal(true)
        .default_width(380)
        .transient_for(parent)
        .build();
    dialog.add_button("确定", gtk::ResponseType::Ok);
    dialog.add_button("取消", gtk::ResponseType::Cancel);
    let entry = gtk::Entry::new();
    entry.set_margin_top(12);
    entry.set_margin_bottom(12);
    entry.set_margin_start(14);
    entry.set_margin_end(14);
    dialog.content_area().append(&entry);

    // result 提升到函数级并**持有到返回**：connect_response 的闭包捕获它的一份
    // Rc，若 result 提前 drop，闭包里就成悬垂引用（E0597）。
    let result = Rc::new(RefCell::new(None::<String>));
    let sink = result.clone();
    let entry_ref = entry.clone();
    dialog.connect_response(move |d, resp| {
        if resp == gtk::ResponseType::Ok {
            *sink.borrow_mut() = Some(entry_ref.text().to_string());
        }
        d.destroy();
    });
    dialog.present();

    // **阻塞直到对话框关闭**：GTK4 移除了 Dialog.run()，手动迭代主上下文
    // 实现等效语义。只用于「问一个项目名」这种轻交互——长任务里这么干会卡 UI。
    let ctx = glib::MainContext::default();
    while dialog.is_visible() {
        ctx.iteration(false);
    }

    let out = result.borrow().clone();
    out
}

/// 轮询引擎健康直到就绪（最多 attempts 次，每次间隔 1s）。
///
/// 引擎监听要一两秒；一次不成就重试，别让用户连点。
/// 就绪后把标题栏刷成「引擎 + 工作区 + 项目」——与冷启动一致。
fn poll_until_ready(
    eng: &Rc<engine::Engine>,
    set_status: &(impl Fn(&str) + Clone + 'static),
    start_btn: &gtk::Button,
    attempts: u32,
    log_path: Option<&PathBuf>,
) {
    if eng.health().is_ok() {
        let project = eng.projects().ok().map(|p| p.current)
            .unwrap_or_else(|| "?".into());
        let ws = eng.health().ok()
            .and_then(|h| h.workspace)
            .unwrap_or_default();
        set_status(&format!("引擎就绪：{ws} · 项目 {project}"));
        start_btn.set_sensitive(false);   // 已连上，别再起一个
        return;
    }
    if attempts == 0 {
        // **读引擎日志给用户看**：起不来时最可能是端口占用或 java 不在 PATH，
        // 原文比「仍未就绪」有用一百倍（2026-11-15 实测：bind 失败秒退，
        // 不读日志就白等 10 秒还不知道为什么）。
        let tail_msg = match log_path {
            Some(p) => {
                let t = launch::tail_log(p, 5);
                if t.is_empty() {
                    format!("（引擎无日志输出，完整日志：{}）", p.display())
                } else {
                    format!("引擎日志末尾：{t}（完整日志：{}）", p.display())
                }
            }
            None => "（无引擎日志）".to_string(),
        };
        set_status(&format!("引擎未就绪。{tail_msg}"));
        return;
    }
    set_status(&format!("等待引擎就绪…（还剩 {attempts} 次）"));
    let eng = eng.clone();
    let set_status = set_status.clone();
    let start_btn = start_btn.clone();
    let log_path = log_path.cloned();
    glib::timeout_add_local_once(std::time::Duration::from_secs(1), move || {
        poll_until_ready(&eng, &set_status, &start_btn, attempts - 1, log_path.as_ref());
    });
}

/// JSON 值 → 输入框文本（字符串去掉引号；其余用 JSON 原文）。
fn json_to_text(v: &serde_json::Value) -> String {
    match v {
        serde_json::Value::String(s) => s.clone(),
        other => other.to_string(),
    }
}

/// 给 ColumnView 加一个「读 FieldObject 第 n 个属性」的文本列。
/// 单元格 Label 一律 ellipsize（排版约束 1），列可拉伸（约束 2）。
fn add_text_column(view: &gtk::ColumnView, title: &str, prop_index: u32) {
    let factory = gtk::SignalListItemFactory::new();
    factory.connect_setup(move |_, item| {
        let Ok(item) = item.clone().downcast::<gtk::ListItem>() else { return };
        let label = gtk::Label::new(None);
        label.set_halign(gtk::Align::Start);
        label.set_ellipsize(gtk::pango::EllipsizeMode::End);
        label.set_margin_start(6);
        label.set_margin_end(6);
        item.set_child(Some(&label));
        // item 就是 FieldObject（ListStore 的元素）——直接链到目标属性。
        // 早先多链了一层不存在的 "field"，运行时 Gtk-CRITICAL 后 panic
        // （第一次往表里填行才触发，窗口空着时看不出来——又是一条
        // 「空转时绿、真用才炸」的路径，只有实际点击才能暴露）。
        let prop = match prop_index {
            1 => item.property_expression("item")
                .chain_property::<FieldObject>("name"),
            2 => item.property_expression("item")
                .chain_property::<FieldObject>("ftype"),
            _ => item.property_expression("item")
                .chain_property::<FieldObject>("params"),
        };
        prop.bind(&label, "label", None::<&gtk::glib::Object>);
    });
    let col = gtk::ColumnViewColumn::builder()
        .title(title)
        .resizable(true)
        .expand(true)
        .factory(&factory)
        .build();
    view.append_column(&col);
}

/// 往脚本清单里补一行（刷新时用）。
fn script_list_placeholder_append(list: &gtk::ListBox, name: &str) {
    let lbl = gtk::Label::new(Some(name));
    lbl.set_halign(gtk::Align::Start);
    lbl.set_ellipsize(gtk::pango::EllipsizeMode::End);
    lbl.set_margin_start(8);
    lbl.set_margin_top(3);
    lbl.set_margin_bottom(3);
    list.append(&lbl);
}

// ---- FieldObject：表格的数据行（glib 对象，ColumnView 需要）----

mod imp {
    use super::*;
    use gtk::subclass::prelude::*;

    #[derive(gtk::glib::Properties, Default)]
    #[properties(wrapper_type = super::FieldObject)]
    pub struct FieldObject {
        #[property(get, set)]
        pub name: RefCell<String>,
        #[property(get, set)]
        pub ftype: RefCell<String>,
        #[property(get, set)]
        pub params: RefCell<String>,
    }

    #[glib::object_subclass]
    impl ObjectSubclass for FieldObject {
        const NAME: &str = "HermitixSeedFieldObject";
        type Type = super::FieldObject;
    }

    #[glib::derived_properties]
    impl ObjectImpl for FieldObject {}
}

glib::wrapper! {
    pub struct FieldObject(ObjectSubclass<imp::FieldObject>);
}

impl FieldObject {
    pub fn new(name: &str, ftype: &str, params: &str) -> Self {
        let obj: Self = glib::Object::new();
        obj.set_name(name);
        obj.set_ftype(ftype);
        obj.set_params(params);
        obj
    }
}
