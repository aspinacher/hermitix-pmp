//! 运行页的实时折线图（GTK DrawingArea 手绘）。
//!
//! <b>自包含</b>（docs/23 §3 的同一条决策）：不引图表库——压测环境常在
//! 内网，引外链/重依赖的报表在那里就是白纸。折线图只需要
//! "把点连起来"，DrawingArea + draw 信号 60 行搞定。
use gtk4::prelude::*;
use gtk4::{Box, DrawingArea, Orientation};
use std::cell::RefCell;
use std::rc::Rc;

/// 一个实时图表:最近 N 秒的折线(迭代数或错误率)。
pub struct LiveChart {
    pub area: DrawingArea,
    data: Rc<RefCell<Vec<f64>>>,
    max_points: usize,
    label_text: Rc<RefCell<String>>,
}

impl LiveChart {
    /// 建图。max_points 是横轴保留的秒数(超出滚动丢弃)。
    pub fn new(label: &'static str, max_points: usize) -> LiveChart {
        let data = Rc::new(RefCell::new(Vec::new()));
        let label_text = Rc::new(RefCell::new(label.to_string()));
        let area = DrawingArea::new();
        area.set_height_request(120);
        area.set_hexpand(true);
        let d = data.clone();
        let lt = label_text.clone();
        area.set_draw_func(move |_, cr, w, h| {
            draw_line(&cr, w as f64, h as f64, &d.borrow(), &lt.borrow());
        });
        LiveChart {
            area,
            data,
            max_points,
            label_text,
        }
    }

    /// 清空数据(重新渲染时用)。
    pub fn reset(&self) {
        self.data.borrow_mut().clear();
        self.area.queue_draw();
    }

    /// 推一个新值(每秒一次)。超出横轴宽度滚动丢弃。
    pub fn push(&self, v: f64) {
        let mut d = self.data.borrow_mut();
        d.push(v);
        if d.len() > self.max_points {
            d.remove(0);
        }
        drop(d);
        self.area.queue_draw(); // 触发重绘
    }

    /// 垂直排列的一组图(调用方拼进页面)。
    pub fn widget(&self) -> gtk4::Box {
        let box_ = Box::new(Orientation::Vertical, 0);
        let label = gtk4::Label::new(Some(&*self.label_text.borrow()));
        label.set_halign(gtk4::Align::Start);
        label.set_margin_start(8);
        box_.append(&label);
        box_.append(&self.area);
        box_
    }
}

/// 折线绘制:白底、网格、蓝色折线、末端当前值。
fn draw_line(
    cr: &gtk4::cairo::Context,
    w: f64,
    h: f64,
    data: &[f64],
    label: &str,
) {
    // 背景
    cr.set_source_rgb(1.0, 1.0, 1.0);
    cr.rectangle(0.0, 0.0, w, h);
    let _ = cr.fill();

    // 网格(4 条横线)
    cr.set_source_rgb(0.88, 0.88, 0.88);
    cr.set_line_width(1.0);
    for i in 1..4 {
        let y = h * i as f64 / 4.0;
        let _ = cr.move_to(0.0, y);
        let _ = cr.line_to(w, y);
        let _ = cr.stroke();
    }

    if data.is_empty() {
        return;
    }

    // 归一化:0..max(数据最大值,至少 1 避免除零)
    let max = data.iter().cloned().fold(1.0f64, f64::max);
    let n = data.len() as f64;
    let step_x = w / (n.max(2.0) - 1.0);

    // 折线
    cr.set_source_rgb(0.04, 0.41, 0.85); // #0969da,与 Go 版 HTML 报表同色
    cr.set_line_width(2.0);
    for (i, v) in data.iter().enumerate() {
        let x = i as f64 * step_x;
        let y = h - (v / max) * (h - 20.0) - 10.0; // 上下留 10px
        if i == 0 {
            let _ = cr.move_to(x, y);
        } else {
            let _ = cr.line_to(x, y);
        }
    }
    let _ = cr.stroke();

    // 当前值标注(末端)
    if let Some(last) = data.last() {
        cr.set_source_rgb(0.12, 0.14, 0.17);
        cr.set_font_size(12.0);
        let _ = cr.move_to(w - 90.0, 16.0);
        let _ = cr.show_text(&format!("{label}: {last:.0}"));
    }
}
