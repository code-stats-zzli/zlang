/* =============================================================
 * Zlite 全局样式配置（对齐 CodeStats 样式配置面板）
 * 只写 CSS 变量，不派生混色；localStorage + BroadcastChannel 跨页同步
 * ============================================================= */
(function () {
    'use strict';
    var Z = window.Zlite;
    if (!Z || !Z.applyTheme) return;
    var KEY = 'zlite.style.v1';
    var PRESETS = Z.THEME_PRESETS || [];
    var FONTS = Z.THEME_FONTS || [];
    var COLOR_KEYS = [
        { k: 'bg', label: '页面底色', desc: '--ui-bg' },
        { k: 'surface', label: '卡片 / 面板', desc: '--ui-surface' },
        { k: 'topbar', label: '顶栏', desc: '--ui-topbar' },
        { k: 'side', label: '侧边栏', desc: '--ui-side' },
        { k: 'border', label: '描边', desc: '--ui-border' },
        { k: 'accent', label: '高亮色', desc: '--ui-highlight' },
        { k: 'ink', label: '正文', desc: '--ui-ink' },
        { k: 'muted', label: '辅助文字', desc: '--ui-muted' }
    ];

    function hex(v, fb) {
        v = String(v || '').trim().replace(/^#/, '');
        if (/^[0-9a-f]{6}$/i.test(v)) return '#' + v.toLowerCase();
        if (/^[0-9a-f]{3}$/i.test(v)) return '#' + v.split('').map(function (c) { return c + c; }).join('').toLowerCase();
        return fb;
    }

    function read() {
        var raw = null;
        try { raw = localStorage.getItem(KEY); } catch (e) {}
        var o = {};
        try { o = raw ? JSON.parse(raw) : {}; } catch (e) { o = {}; }
        return Z.normalizeTheme(o);
    }

    var cfg = read();
    try {
        var m = /[?&]theme=([a-z0-9_-]+)/.exec(window.location.search || '');
        if (m) {
            var p = PRESETS.filter(function (x) { return x.id === m[1]; })[0];
            if (p) cfg = Z.applyTheme(Object.assign({}, cfg, { theme: p.id }, p.c), false);
        }
    } catch (e) {}
    Z.applyTheme(cfg, false);

    /* ---------- 注入面板 DOM ---------- */
    var style = document.createElement('link');
    style.rel = 'stylesheet';
    style.href = (document.currentScript && document.currentScript.src || '').replace(/theme-panel\.js.*$/, '../css/theme-panel.css');
    document.head.appendChild(style);

    var fab = document.createElement('button');
    fab.className = 'zl-style-fab';
    fab.type = 'button';
    fab.title = '主题设置';
    fab.setAttribute('aria-label', '主题设置');
    fab.innerHTML = '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.6 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.6a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"/></svg>';
    var mask = document.createElement('div');
    mask.className = 'zl-style-mask';
    var panel = document.createElement('aside');
    panel.className = 'zl-style-panel';
    panel.innerHTML = '<div class="zl-style-head"><div><h3>主题设置</h3><small>全局演示 · 组件与页面同步生效</small></div><button type="button" class="zl-style-close" title="关闭">×</button></div><div class="zl-style-body"></div><div class="zl-style-foot"><button type="button" class="zl-style-btn-ghost">恢复默认</button><button type="button" class="zl-style-btn-main">完成</button></div>';
    document.body.appendChild(mask);
    document.body.appendChild(panel);
    document.body.appendChild(fab);

    var body = panel.querySelector('.zl-style-body');
    function section(title) {
        var s = document.createElement('div');
        s.className = 'zl-sec';
        var h = document.createElement('div');
        h.className = 'zl-sec-title';
        h.textContent = title;
        s.appendChild(h);
        body.appendChild(s);
        return s;
    }

    /* 预设主题 */
    var secTheme = section('预设主题');
    var chips = document.createElement('div');
    chips.className = 'zl-chips';
    PRESETS.forEach(function (p) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'zl-chip' + (cfg.theme === p.id ? ' on' : '');
        b.dataset.theme = p.id;
        b.title = p.name;
        var dot = document.createElement('i');
        dot.style.background = p.c.accent;
        b.appendChild(dot);
        b.appendChild(document.createTextNode(p.name.replace(/（.*?）/, '')));
        b.addEventListener('click', function () {
            apply(Object.assign({}, cfg, { theme: p.id }, p.c));
        });
        chips.appendChild(b);
    });
    secTheme.appendChild(chips);
    var hint = document.createElement('div');
    hint.className = 'zl-hint';
    hint.textContent = '五层结构色互不派生，唯一高亮色负责描边、图标与选中态；正文始终近黑。';
    secTheme.appendChild(hint);

    /* 结构色与高亮色 */
    var secColor = section('结构色与高亮色');
    var inputs = {};
    COLOR_KEYS.forEach(function (item) {
        var row = document.createElement('div');
        row.className = 'zl-color-row';
        var label = document.createElement('div');
        label.className = 'zl-color-label';
        label.innerHTML = item.label + '<small>' + item.desc + '</small>';
        var box = document.createElement('div');
        box.className = 'zl-color-input';
        var picker = document.createElement('input');
        picker.type = 'color';
        picker.value = cfg[item.k];
        var text = document.createElement('input');
        text.type = 'text';
        text.value = cfg[item.k];
        picker.addEventListener('input', function () { text.value = picker.value; applyField(item.k, picker.value); });
        text.addEventListener('change', function () {
            var v = hex(text.value, cfg[item.k]);
            text.value = v; picker.value = v; applyField(item.k, v);
        });
        box.appendChild(picker); box.appendChild(text);
        row.appendChild(label); row.appendChild(box);
        secColor.appendChild(row);
        inputs[item.k] = { picker: picker, text: text };
    });

    /* 字体 / 字号 / 圆角 */
    var secType = section('排版与圆角');
    var rowFont = document.createElement('div');
    rowFont.className = 'zl-row';
    rowFont.innerHTML = '<label>字体</label>';
    var sel = document.createElement('select');
    sel.className = 'zl-select';
    FONTS.forEach(function (f) {
        var o = document.createElement('option');
        o.value = f.v; o.textContent = f.t;
        sel.appendChild(o);
    });
    sel.value = cfg.font;
    sel.addEventListener('change', function () { apply(Object.assign({}, cfg, { font: sel.value, theme: 'custom' })); });
    rowFont.appendChild(sel);
    secType.appendChild(rowFont);

    function rangeRow(labelText, key, min, max, unit) {
        var row = document.createElement('div');
        row.className = 'zl-row';
        var l = document.createElement('label');
        l.textContent = labelText;
        var wrap = document.createElement('div');
        wrap.className = 'zl-range';
        var r = document.createElement('input');
        r.type = 'range'; r.min = min; r.max = max; r.value = cfg[key];
        var val = document.createElement('span');
        val.className = 'val';
        val.textContent = cfg[key] + unit;
        r.addEventListener('input', function () {
            val.textContent = r.value + unit;
            var next = Object.assign({}, cfg, { theme: 'custom' });
            next[key] = Number(r.value);
            apply(next, false);
        });
        r.addEventListener('change', function () { apply(Object.assign({}, cfg, { theme: 'custom' })); });
        wrap.appendChild(r); wrap.appendChild(val);
        row.appendChild(l); row.appendChild(wrap);
        secType.appendChild(row);
        return r;
    }
    var sizeInput = rangeRow('正文字号', 'size', 12, 18, 'px');
    var radiusInput = rangeRow('圆角', 'radius', 0, 20, 'px');

    /* ---------- 应用与同步 ---------- */
    var bc = null;
    try { if ('BroadcastChannel' in window) bc = new BroadcastChannel('zlite-style'); } catch (e) {}
    var syncing = false;

    function apply(next, save) {
        if (syncing) return;
        cfg = Z.applyTheme(next, save !== false);
        syncUI();
        if (save !== false && bc) { try { bc.postMessage(cfg); } catch (e) {} }
        try { window.dispatchEvent(new CustomEvent('zlite:themechange', { detail: cfg })); } catch (e) {}
    }
    function applyField(key, val) {
        var next = Object.assign({}, cfg, { theme: 'custom' });
        next[key] = val;
        apply(next);
    }
    function syncUI() {
        chips.querySelectorAll('.zl-chip').forEach(function (c) {
            c.classList.toggle('on', c.dataset.theme === cfg.theme);
        });
        COLOR_KEYS.forEach(function (item) {
            if (inputs[item.k].text.value.toLowerCase() !== cfg[item.k]) {
                inputs[item.k].text.value = cfg[item.k];
                inputs[item.k].picker.value = cfg[item.k];
            }
        });
        if (sel.value !== cfg.font) sel.value = cfg.font;
        if (Number(sizeInput.value) !== Number(cfg.size)) sizeInput.value = cfg.size;
        if (Number(radiusInput.value) !== Number(cfg.radius)) radiusInput.value = cfg.radius;
    }

    function open() { mask.classList.add('open'); panel.classList.add('open'); }
    function close() { mask.classList.remove('open'); panel.classList.remove('open'); }
    fab.addEventListener('click', open);
    mask.addEventListener('click', close);
    panel.querySelector('.zl-style-close').addEventListener('click', close);
    panel.querySelector('.zl-style-btn-main').addEventListener('click', close);
    panel.querySelector('.zl-style-btn-ghost').addEventListener('click', function () {
        var p = PRESETS[0];
        apply(Object.assign({}, Z.THEME_DEFAULTS, { theme: p.id }, p.c));
    });
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape') close(); });

    if (bc) {
        bc.onmessage = function (e) {
            if (!e.data) return;
            syncing = true;
            cfg = Z.applyTheme(e.data, false);
            syncUI();
            syncing = false;
        };
    }
    window.addEventListener('storage', function (e) {
        if (e.key !== KEY || !e.newValue) return;
        try { apply(Z.normalizeTheme(JSON.parse(e.newValue)), false); } catch (err) {}
    });

    window.ZliteThemePanel = { open: open, close: close, apply: apply, get: function () { return cfg; } };
})();
