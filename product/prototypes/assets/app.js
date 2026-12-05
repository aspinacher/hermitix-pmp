/* app.js —— 壳行为＋演示器（静态原型，无后端）。索引来自 assets/pages-index.js（build.py 生成） */
(function () {
  "use strict";
  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };

  /* ---------- A-A-A 页面状态演示器 ---------- */
  var sw = $("#state-sw");
  if (sw) {
    var saved = null;
    try { saved = sessionStorage.getItem("demo-state"); } catch (e) {}
    if (saved) { document.body.setAttribute("data-demo-state", saved); sw.value = saved; }
    sw.addEventListener("change", function () {
      document.body.setAttribute("data-demo-state", sw.value);
      try { sessionStorage.setItem("demo-state", sw.value); } catch (e) {}
    });
  }

  /* ---------- 角色切换（演示注记） ---------- */
  var roleSw = $(".role-switch");
  if (roleSw) {
    roleSw.addEventListener("change", function () {
      var note = $("#role-note");
      if (!note) {
        note = document.createElement("div");
        note.id = "role-note";
        note.className = "banner";
        var head = $(".page-head");
        if (head) { head.parentNode.insertBefore(note, head.nextSibling); }
      }
      note.textContent = "演示角色已切换为「" + roleSw.value + "」（仅影响演示注记，无真实权限计算）。";
    });
  }

  /* ---------- 阶段/模块渐进披露（2026-12-05 晚定稿：默认只展开当前阶段/模块） ---------- */
  function linksOf(group) { return $(".nav-links", group); }
  /* 1) 标题点击＝手风琴展开/收起（阶段组与平台模块组通用） */
  $$(".side-nav .nav-title").forEach(function (title) {
    title.addEventListener("click", function () {
      var group = title.closest(".nav-group");
      var links = linksOf(group);
      if (!links) { return; }
      links.hidden = !links.hidden;
      /* 空间阶段组：标题联动同步切换器（展开的阶段＝选中阶段） */
      var sw = $("#phase-sw");
      if (sw && group.hasAttribute("data-phase")) {
        var gp = group.getAttribute("data-phase");
        if (gp !== "always" && !links.hidden) { sw.value = gp; firePhase(sw); }
      }
    });
  });
  /* 2) 阶段切换器：只展开选中阶段（其余折叠），当前页所在组强制可见 */
  function firePhase(sw) {
    var ph = sw.value;
    var nav = sw.closest(".side-space");
    $$(".nav-group[data-phase] .nav-links", nav).forEach(function (links) {
      var gp = links.closest(".nav-group").getAttribute("data-phase");
      links.hidden = !(ph === "all" || gp === ph || gp === "always");
    });
    var act = $(".nav-link.active", nav);
    if (act) {
      var grp = act.closest(".nav-group");
      var glinks = linksOf(grp);
      if (glinks && grp.hasAttribute("data-phase") && glinks.hidden) {
        glinks.hidden = false;
        grp.classList.add("nav-offphase");
      }
    }
    var note = $("#phase-note");
    if (!note) {
      note = document.createElement("div");
      note.id = "phase-note";
      note.className = "banner";
      var head = $(".page-head");
      if (head) { head.parentNode.insertBefore(note, head.nextSibling); }
    }
    var label = sw.options[sw.selectedIndex].text;
    note.textContent = ph === "all"
      ? "阶段视图：全部阶段（全量能力展开；默认）。"
      : "阶段视图：" + label + "——已聚焦该阶段关注面；其他阶段点左侧标题即可展开，或切回「全部阶段」；无权限面板不渲染。";
  }
  var phaseSw = $("#phase-sw");
  if (phaseSw) {
    phaseSw.addEventListener("change", function () { firePhase(this); });
  }
  /* ---------- 侧边栏收叠 ---------- */
  var toggle = $("#side-toggle");
  if (toggle) {
    toggle.addEventListener("click", function () {
      document.body.classList.toggle("side-folded");
      toggle.textContent = document.body.classList.contains("side-folded") ? "›" : "‹";
    });
  }

  /* ---------- tab 详情壳 ---------- */
  $$(".tab").forEach(function (tab) {
    tab.addEventListener("click", function () {
      var shell = tab.closest(".detail-shell");
      if (!shell) { return; }
      $$(".tab", shell).forEach(function (t) { t.classList.remove("active"); });
      tab.classList.add("active");
      $$(".tab-pane", shell).forEach(function (p) {
        p.hidden = p.getAttribute("data-pane") !== tab.getAttribute("data-tab");
      });
    });
  });

  /* ---------- 流程条（状态机演示） ---------- */
  $$(".flow-step").forEach(function (step) {
    step.addEventListener("click", function () {
      var flow = step.closest(".flow");
      var steps = $$(".flow-step", flow);
      var idx = steps.indexOf(step);
      steps.forEach(function (s, i) {
        s.classList.toggle("done", i < idx);
        s.classList.toggle("active", i === idx);
        s.classList.toggle("todo", i > idx);
      });
    });
  });

  /* ---------- 抽屉 ---------- */
  function closeOverlay(sel) {
    $$(sel).forEach(function (n) { n.remove(); });
  }
  $$("[data-drawer-open]").forEach(function (btn) {
    btn.addEventListener("click", function () {
      var id = btn.getAttribute("data-drawer-open");
      var d = document.getElementById(id);
      if (!d) { return; }
      d.removeAttribute("hidden");
      var mask = document.createElement("div");
      mask.className = "drawer-mask";
      mask.addEventListener("click", function () { closeOverlay(".drawer-mask"); d.setAttribute("hidden", ""); });
      document.body.appendChild(mask);
    });
  });
  /* ---------- 对话框（fail-closed 型无关闭叉） ---------- */
  $$("[data-modal-open]").forEach(function (btn) {
    btn.addEventListener("click", function () {
      var id = btn.getAttribute("data-modal-open");
      var m = document.getElementById(id);
      if (!m) { return; }
      m.removeAttribute("hidden");
      var mask = document.createElement("div");
      mask.className = "modal-mask";
      if (!m.classList.contains("fail-closed")) {
        mask.addEventListener("click", function () { closeOverlay(".modal-mask"); m.setAttribute("hidden", ""); });
      }
      document.body.appendChild(mask);
    });
  });
  $$("[data-close]").forEach(function (b) {
    b.addEventListener("click", function () {
      closeOverlay(".drawer-mask"); closeOverlay(".modal-mask");
      $$(".drawer,.modal").forEach(function (n) { n.setAttribute("hidden", ""); });
    });
  });
  document.addEventListener("keydown", function (e) {
    if (e.key === "Escape") {
      closeOverlay(".drawer-mask"); closeOverlay(".modal-mask");
      $$(".drawer,.modal").forEach(function (n) { n.setAttribute("hidden", ""); });
      closeSearch();
    }
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); openSearch(); }
  });

  /* ---------- lease 倒计时（数据集取值池） ---------- */
  $$(".lease-timer[data-sec]").forEach(function (el) {
    var left = parseInt(el.getAttribute("data-sec"), 10) || 30;
    var max = left;
    var num = el.querySelector(".lease-num");
    var ring = el.querySelector(".lease-ring");
    var t = setInterval(function () {
      left -= 1;
      if (num) { num.textContent = left + "s"; }
      if (ring) { ring.style.setProperty("--p", Math.max(0, Math.round(left / max * 100))); }
      if (left <= 0) {
        clearInterval(t);
        if (num) { num.textContent = "已回收"; }
        if (el.classList) { el.classList.add("lease-expired"); }
      }
    }, 1000);
  });

  /* ---------- 空间切换器（演示） ---------- */
  var sp = $(".space-switch");
  if (sp) {
    sp.addEventListener("change", function () {
      var crumb = $(".crumb span");
      if (crumb) { crumb.textContent = sp.value; }
    });
  }

  /* ---------- 全局检索 ---------- */
  var overlay = null, sel = 0, hits = [];
  function closeSearch() { if (overlay) { overlay.remove(); overlay = null; } }
  function openSearch() {
    if (overlay) { return; }
    overlay = document.createElement("div");
    overlay.className = "search-overlay";
    overlay.innerHTML = '<div class="search-panel"><input id="g-q" placeholder="检索页面/路由/域（需求、用例、缺陷、计划…）">' +
      '<div class="search-results" id="g-res"></div><div class="search-hint">↑↓ 选择 · Enter 打开 · Esc 关闭</div></div>';
    document.body.appendChild(overlay);
    var q = $("#g-q"), res = $("#g-res");
    overlay.addEventListener("click", function (e) { if (e.target === overlay) { closeSearch(); } });
    q.addEventListener("input", function () { render(q.value.trim(), res); });
    q.addEventListener("keydown", function (e) {
      if (e.key === "ArrowDown") { sel = Math.min(sel + 1, hits.length - 1); paint(res); e.preventDefault(); }
      else if (e.key === "ArrowUp") { sel = Math.max(sel - 1, 0); paint(res); e.preventDefault(); }
      else if (e.key === "Enter" && hits[sel]) { location.href = hits[sel].f + ".html"; }
    });
    render("", res);
    q.focus();
  }
  function render(kw, res) {
    var idx = window.PAGE_INDEX || [];
    kw = (kw || "").toLowerCase();
    hits = !kw ? idx.slice(0, 12) : idx.filter(function (p) {
      return (p.t + p.r + p.d + p.f + p.fp).toLowerCase().indexOf(kw) >= 0;
    }).slice(0, 20);
    sel = 0;
    res.innerHTML = hits.length ? hits.map(function (p, i) {
      return '<a class="' + (i === 0 ? "sel" : "") + '" href="' + p.f + '.html"><b>' + esc(p.t) +
        '</b><span>' + esc(p.r) + '</span><span class="r-dom">' + esc(p.d) + '</span></a>';
    }).join("") : '<div class="search-hint">无匹配页面</div>';
  }
  function paint(res) {
    $$("a", res).forEach(function (a, i) { a.classList.toggle("sel", i === sel); });
  }
  function esc(s) {
    return String(s).replace(/[&<>"]/g, function (c) {
      return {"&": "\u0026amp;", "<": "\u0026lt;", ">": "\u0026gt;", '"': "\u0026quot;"}[c];
    });
  }
  window.openSearch = openSearch;
})();